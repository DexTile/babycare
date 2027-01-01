package com.imerologiomorou.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

object AppUpdateManager {

    data class VersionInfo(val versionCode: Long, val versionName: String, val defaultRepo: String)

    fun getCurrentVersionInfo(context: Context): VersionInfo {
        return try {
            val pInfo = context.packageManager.getPackageInfo(context.packageName, 0)
            val code = PackageInfoCompat.getLongVersionCode(pInfo)
            val name = pInfo.versionName ?: "1.$code"
            val repo = try {
                val resId = context.resources.getIdentifier("github_repo", "string", context.packageName)
                if (resId != 0) context.getString(resId).trim() else ""
            } catch (_: Exception) {
                ""
            }
            VersionInfo(code, name, repo)
        } catch (_: Exception) {
            VersionInfo(34L, "1.34", "")
        }
    }

    fun normalizeRepoSlug(raw: String): String {
        var s = raw.trim()
        if (s.isEmpty()) return ""
        s = s.removePrefix("https://github.com/")
            .removePrefix("http://github.com/")
            .removePrefix("github.com/")
            .trim('/')
        if (s.endsWith(".git")) s = s.removeSuffix(".git")
        val parts = s.split("/").filter { it.isNotBlank() }
        if (parts.size < 2) return ""
        return "${parts[0]}/${parts[1]}"
    }

    fun parseVersionCode(tagName: String, releaseBody: String): Long {
        val bodyMatch = Regex("versionCode\\s+(\\d+)", RegexOption.IGNORE_CASE).find(releaseBody)
        if (bodyMatch != null) {
            bodyMatch.groupValues[1].toLongOrNull()?.let { if (it > 0L) return it }
        }
        val cleanTag = tagName.trim()
        val m1 = Regex("^v?1\\.(\\d+)", RegexOption.IGNORE_CASE).find(cleanTag)
        if (m1 != null) {
            m1.groupValues[1].toLongOrNull()?.let { if (it > 0L) return it }
        }
        val m2 = Regex("^v?(\\d+)\$", RegexOption.IGNORE_CASE).find(cleanTag)
        if (m2 != null) {
            m2.groupValues[1].toLongOrNull()?.let { if (it > 0L) return it }
        }
        val nums = Regex("(\\d+)").findAll(cleanTag).mapNotNull { it.groupValues[1].toLongOrNull() }.toList()
        if (nums.isNotEmpty()) {
            return nums.last()
        }
        return 0L
    }

    fun checkForUpdate(
        context: Context,
        repoOverride: String,
        manual: Boolean,
        callback: (JSONObject) -> Unit
    ) {
        Thread {
            val info = getCurrentVersionInfo(context)
            val effectiveRepo = normalizeRepoSlug(
                if (repoOverride.isNotBlank()) repoOverride else info.defaultRepo
            )
            val out = JSONObject().apply {
                put("manual", manual)
                put("currentVersion", info.versionName)
                put("currentCode", info.versionCode)
                put("repo", effectiveRepo)
            }
            if (effectiveRepo.isEmpty()) {
                out.put("ok", false)
                out.put("error", "no_repo")
                callback(out)
                return@Thread
            }

            var conn: HttpURLConnection? = null
            try {
                val apiUrl = URL("https://api.github.com/repos/$effectiveRepo/releases/latest")
                conn = (apiUrl.openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 12000
                    readTimeout = 12000
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("User-Agent", "ImerologioMorou-Android/${info.versionName}")
                }
                val code = conn.responseCode
                if (code == 404) {
                    out.put("ok", false)
                    out.put("error", "not_found")
                    callback(out)
                    return@Thread
                }
                if (code !in 200..299) {
                    out.put("ok", false)
                    out.put("error", "http_$code")
                    callback(out)
                    return@Thread
                }

                val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val json = JSONObject(text)
                val tagName = json.optString("tag_name", "").trim()
                val releaseName = json.optString("name", tagName).trim()
                val releaseBody = json.optString("body", "").trim()
                val htmlUrl = json.optString("html_url", "")
                val assets = json.optJSONArray("assets")

                var apkUrl = ""
                var apkName = ""
                var apkSize = 0L
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val asset = assets.optJSONObject(i) ?: continue
                        val name = asset.optString("name", "")
                        if (name.endsWith(".apk", ignoreCase = true)) {
                            apkUrl = asset.optString("browser_download_url", "")
                            apkName = name
                            apkSize = asset.optLong("size", 0L)
                            break
                        }
                    }
                }

                if (apkUrl.isEmpty()) {
                    out.put("ok", false)
                    out.put("error", "no_apk")
                    out.put("releaseUrl", htmlUrl)
                    callback(out)
                    return@Thread
                }

                val latestCode = parseVersionCode(tagName, releaseBody)
                val hasUpdate = if (latestCode > 0L) {
                    latestCode > info.versionCode
                } else {
                    tagName.isNotEmpty() && tagName != "v${info.versionName}" && tagName != info.versionName
                }

                out.put("ok", true)
                out.put("hasUpdate", hasUpdate)
                out.put("latestVersion", if (tagName.isNotEmpty()) tagName else releaseName)
                out.put("latestCode", latestCode)
                out.put("downloadUrl", apkUrl)
                out.put("apkName", apkName)
                out.put("apkSize", apkSize)
                out.put("releaseUrl", htmlUrl)
                callback(out)
            } catch (_: Exception) {
                out.put("ok", false)
                out.put("error", "network")
                callback(out)
            } finally {
                try {
                    conn?.disconnect()
                } catch (_: Exception) {
                }
            }
        }.start()
    }

    fun downloadApk(
        context: Context,
        downloadUrl: String,
        onProgress: (Int) -> Unit,
        onSuccess: (File) -> Unit,
        onError: (String) -> Unit
    ) {
        Thread {
            val dir = File(context.cacheDir, "updates")
            if (!dir.exists()) dir.mkdirs()
            val tempFile = File(dir, "app-update.apk.tmp")
            val finalFile = File(dir, "app-update.apk")

            try {
                var currentUrl = downloadUrl
                var conn: HttpURLConnection? = null
                var redirects = 0
                while (redirects < 6) {
                    conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                        requestMethod = "GET"
                        connectTimeout = 15000
                        readTimeout = 30000
                        instanceFollowRedirects = false
                        setRequestProperty("User-Agent", "ImerologioMorou-Android")
                    }
                    val status = conn.responseCode
                    if (status in 300..399) {
                        val loc = conn.getHeaderField("Location")
                        conn.disconnect()
                        if (loc.isNullOrBlank()) {
                            onError("download_failed")
                            return@Thread
                        }
                        currentUrl = URL(URL(currentUrl), loc).toString()
                        redirects++
                        continue
                    }
                    if (status !in 200..299) {
                        conn.disconnect()
                        onError("http_$status")
                        return@Thread
                    }
                    break
                }

                if (conn == null) {
                    onError("download_failed")
                    return@Thread
                }

                val totalBytes = conn.contentLengthLong
                var downloaded = 0L
                var lastPct = -1

                conn.inputStream.use { input ->
                    FileOutputStream(tempFile).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            val n = input.read(buffer)
                            if (n == -1) break
                            output.write(buffer, 0, n)
                            downloaded += n
                            if (totalBytes > 0L) {
                                val pct = ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100)
                                if (pct != lastPct) {
                                    lastPct = pct
                                    onProgress(pct)
                                }
                            }
                        }
                        output.flush()
                    }
                }
                conn.disconnect()

                if (downloaded < 50_000L) {
                    tempFile.delete()
                    onError("download_failed")
                    return@Thread
                }

                if (finalFile.exists()) finalFile.delete()
                if (!tempFile.renameTo(finalFile)) {
                    tempFile.copyTo(finalFile, overwrite = true)
                    tempFile.delete()
                }
                onProgress(100)
                onSuccess(finalFile)
            } catch (_: Exception) {
                try {
                    if (tempFile.exists()) tempFile.delete()
                } catch (_: Exception) {
                }
                onError("download_failed")
            }
        }.start()
    }

    fun launchApkInstaller(context: Context, apkFile: File) {
        val uri: Uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    fun canInstallPackages(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }
}
