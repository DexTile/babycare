package com.imerologiomorou.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.CalendarContract
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream

class MainActivity : AppCompatActivity() {

    private lateinit var rootContainer: FrameLayout
    private lateinit var webView: WebView
    private var fileChooserCallback: ValueCallback<Array<Uri>>? = null
    private var pendingBackupJson: String? = null
    private var pendingDoctorPdfBytes: ByteArray? = null
    @Volatile
    private var pendingRestoreJson: String? = null
    private var pendingTimerSync: Pair<Boolean, Long>? = null
    private var askedNotifPermissionThisSession = false
    private var webPageLoaded = false
    private var pendingOpenSaveTimer = false
    private var pendingOpenTab: String? = null
    private var pendingRemindersJson: String? = null
    private lateinit var localSyncManager: LocalSyncManager
    @Volatile
    private var wifiSyncEnabled = false

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val pendingTimer = pendingTimerSync
        pendingTimerSync = null
        val pendingRem = pendingRemindersJson
        pendingRemindersJson = null
        if (granted) {
            if (pendingTimer != null) {
                sendSyncToService(pendingTimer.first, pendingTimer.second)
            }
            if (pendingRem != null) {
                VisitReminderReceiver.syncAllReminders(this, pendingRem)
            }
        }
    }

    private val fileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val callback = fileChooserCallback
        fileChooserCallback = null
        if (callback == null) return@registerForActivityResult
        val uri = result.data?.data
        if (result.resultCode == RESULT_OK && uri != null) {
            callback.onReceiveValue(arrayOf(uri))
        } else {
            callback.onReceiveValue(null)
        }
    }

    private val createBackupLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        val json = pendingBackupJson
        pendingBackupJson = null
        if (uri != null && json != null) {
            try {
                val stream: OutputStream? = try {
                    contentResolver.openOutputStream(uri, "wt")
                } catch (_: Exception) {
                    contentResolver.openOutputStream(uri, "w")
                }
                if (stream == null) {
                    throw IllegalStateException("Cannot open output stream")
                }
                stream.use { out ->
                    out.write(json.toByteArray(Charsets.UTF_8))
                    out.flush()
                }
                val msg = if (TimerForegroundService.currentLang == "en") "Backup saved" else "Το αντίγραφο αποθηκεύτηκε"
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                val msg = if (TimerForegroundService.currentLang == "en") "Error saving backup" else "Σφάλμα αποθήκευσης αντιγράφου"
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private val createDoctorPdfLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        val pdfBytes = pendingDoctorPdfBytes
        pendingDoctorPdfBytes = null
        if (uri != null && pdfBytes != null) {
            try {
                val stream: OutputStream? = try {
                    contentResolver.openOutputStream(uri, "wt")
                } catch (_: Exception) {
                    contentResolver.openOutputStream(uri, "w")
                }
                if (stream == null) {
                    throw IllegalStateException("Cannot open output stream")
                }
                stream.use { out ->
                    out.write(pdfBytes)
                    out.flush()
                }
                val msg = if (TimerForegroundService.currentLang == "en") "Doctor report PDF saved" else "Η αναφορά για τον γιατρό αποθηκεύτηκε (PDF)"
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                val msg = if (TimerForegroundService.currentLang == "en") "Error saving PDF report" else "Σφάλμα αποθήκευσης PDF"
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private val openBackupLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        try {
            val text = contentResolver.openInputStream(uri)?.use { input ->
                input.bufferedReader(Charsets.UTF_8).readText()
            }
            if (text.isNullOrBlank()) {
                val msg = if (TimerForegroundService.currentLang == "en") "Backup file is empty" else "Το αρχείο αντιγράφου είναι κενό"
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                return@registerForActivityResult
            }
            pendingRestoreJson = text
            webView.evaluateJavascript(
                "if(window.onNativeBackupReady){window.onNativeBackupReady();}",
                null
            )
        } catch (e: Exception) {
            val msg = if (TimerForegroundService.currentLang == "en") "Error reading backup file" else "Σφάλμα ανάγνωσης αρχείου αντιγράφου"
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        rootContainer = FrameLayout(this)
        webView = WebView(this)
        rootContainer.addView(
            webView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        setContentView(rootContainer)

        ViewCompat.setOnApplyWindowInsetsListener(rootContainer) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        with(webView.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            allowFileAccess = true
            allowContentAccess = true
            cacheMode = WebSettings.LOAD_DEFAULT
        }

        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                webPageLoaded = true
                if (pendingOpenSaveTimer) {
                    pendingOpenSaveTimer = false
                    triggerSaveTimerFromNotification()
                }
                val tabToOpen = pendingOpenTab
                if (tabToOpen != null) {
                    pendingOpenTab = null
                    openWebTab(tabToOpen)
                }
                if (wifiSyncEnabled && ::localSyncManager.isInitialized) {
                    val literal = JSONObject.quote(localSyncManager.getStatusJson().toString())
                    webView.evaluateJavascript(
                        "if(window.onNativeWifiStatus){window.onNativeWifiStatus(JSON.parse($literal));}",
                        null
                    )
                }
            }
        }
        webView.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                fileChooserCallback?.onReceiveValue(null)
                fileChooserCallback = filePathCallback
                return try {
                    val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "*/*"
                    }
                    fileChooserLauncher.launch(intent)
                    true
                } catch (e: Exception) {
                    fileChooserCallback = null
                    false
                }
            }
        }

        localSyncManager = LocalSyncManager(
            context = this,
            onStateChanged = { statusObj ->
                val literal = JSONObject.quote(statusObj.toString())
                runOnUiThread {
                    if (webPageLoaded) {
                        webView.evaluateJavascript(
                            "if(window.onNativeWifiStatus){window.onNativeWifiStatus(JSON.parse($literal));}",
                            null
                        )
                    }
                }
            },
            onRemoteSnapshotReceived = { remoteJson, peerLabel, initiatedByUs ->
                val payload = JSONObject().apply {
                    put("snapshot", remoteJson)
                    put("peer", peerLabel)
                    put("initiatedByUs", initiatedByUs)
                }
                val literal = JSONObject.quote(payload.toString())
                runOnUiThread {
                    if (webPageLoaded) {
                        webView.evaluateJavascript(
                            "if(window.onNativeWifiData){window.onNativeWifiData(JSON.parse($literal));}",
                            null
                        )
                    }
                }
            },
            onSyncFinished = { ok, errorCode, syncedCount, manual ->
                val payload = JSONObject().apply {
                    put("ok", ok)
                    put("error", errorCode)
                    put("count", syncedCount)
                    put("manual", manual)
                }
                val literal = JSONObject.quote(payload.toString())
                runOnUiThread {
                    if (webPageLoaded) {
                        webView.evaluateJavascript(
                            "if(window.onNativeWifiSyncResult){window.onNativeWifiSyncResult(JSON.parse($literal));}",
                            null
                        )
                    }
                }
            }
        )

        webView.addJavascriptInterface(AndroidBridge(), "AndroidBridge")
        webView.loadUrl("file:///android_asset/index.html")
        handleLaunchIntent(intent)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (webView.canGoBack()) {
                    webView.goBack()
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleLaunchIntent(intent)
    }

    private fun handleLaunchIntent(intent: Intent?) {
        if (intent == null) return
        if (intent.getBooleanExtra(TimerForegroundService.EXTRA_OPEN_SAVE_TIMER, false)) {
            intent.removeExtra(TimerForegroundService.EXTRA_OPEN_SAVE_TIMER)
            TimerForegroundService.pauseForSave()
            refreshNotificationUi()
            if (webPageLoaded) {
                triggerSaveTimerFromNotification()
            } else {
                pendingOpenSaveTimer = true
            }
        }
        val tab = intent.getStringExtra(VisitReminderReceiver.EXTRA_OPEN_TAB)
        if (!tab.isNullOrBlank()) {
            intent.removeExtra(VisitReminderReceiver.EXTRA_OPEN_TAB)
            if (webPageLoaded) {
                openWebTab(tab)
            } else {
                pendingOpenTab = tab
            }
        }
    }

    private fun openWebTab(tab: String) {
        val safeTab = JSONObject.quote(tab)
        runOnUiThread {
            webView.evaluateJavascript(
                "if(window.switchTab){window.switchTab($safeTab);}",
                null
            )
        }
    }

    private fun triggerSaveTimerFromNotification() {
        val elapsedMs = TimerForegroundService.getCurrentElapsedMs()
        runOnUiThread {
            if (elapsedMs > 0L) {
                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            webView.evaluateJavascript(
                "if(window.onNativeTimerSync){window.onNativeTimerSync(false, $elapsedMs);}if(window.saveTimerToFeed){window.saveTimerToFeed();}",
                null
            )
        }
    }

    private fun refreshNotificationUi() {
        if (TimerForegroundService.isServiceActive) {
            runOnUiThread {
                try {
                    val intent = Intent(this, TimerForegroundService::class.java).apply {
                        action = TimerForegroundService.ACTION_REFRESH_UI
                    }
                    startService(intent)
                } catch (_: Exception) {
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        TimerForegroundService.onTimerStateChanged = { running, elapsedMs ->
            pushTimerStateToWeb(running, elapsedMs)
        }
        if (TimerForegroundService.isServiceActive || TimerForegroundService.pendingWebSync) {
            TimerForegroundService.pendingWebSync = false
            pushTimerStateToWeb(
                TimerForegroundService.isRunning,
                TimerForegroundService.getCurrentElapsedMs()
            )
        }
    }

    override fun onStart() {
        super.onStart()
        if (wifiSyncEnabled && ::localSyncManager.isInitialized) {
            localSyncManager.start()
        }
    }

    override fun onStop() {
        if (::localSyncManager.isInitialized) {
            localSyncManager.stop()
        }
        super.onStop()
    }

    override fun onDestroy() {
        if (::localSyncManager.isInitialized) {
            localSyncManager.stop()
        }
        TimerForegroundService.onTimerStateChanged = null
        super.onDestroy()
    }

    private fun pushTimerStateToWeb(running: Boolean, elapsedMs: Long) {
        runOnUiThread {
            val keepAwake = running || elapsedMs > 0L
            if (keepAwake) {
                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            } else {
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            webView.evaluateJavascript(
                "if(window.onNativeTimerSync){window.onNativeTimerSync($running, $elapsedMs);}",
                null
            )
        }
    }

    private fun sendSyncToService(running: Boolean, elapsedMs: Long) {
        val intent = Intent(this, TimerForegroundService::class.java).apply {
            action = TimerForegroundService.ACTION_SYNC
            putExtra(TimerForegroundService.EXTRA_RUNNING, running)
            putExtra(TimerForegroundService.EXTRA_ELAPSED_MS, elapsedMs)
        }
        try {
            ContextCompat.startForegroundService(this, intent)
        } catch (_: Exception) {
            // Ignore if system temporarily restricts background FGS start
        }
    }

    inner class AndroidBridge {

        @JavascriptInterface
        fun setThemeAppearance(bgHex: String, isNight: Boolean) {
            runOnUiThread {
                try {
                    val color = Color.parseColor(bgHex)
                    rootContainer.setBackgroundColor(color)
                    webView.setBackgroundColor(color)
                    val controller = WindowCompat.getInsetsController(window, window.decorView)
                    controller.isAppearanceLightStatusBars = !isNight
                    controller.isAppearanceLightNavigationBars = !isNight
                } catch (_: Exception) {
                }
            }
        }

        @JavascriptInterface
        fun setKeepScreenOn(keepOn: Boolean) {
            runOnUiThread {
                if (keepOn) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }
        }

        @JavascriptInterface
        fun hideTimerNotification() {
            runOnUiThread {
                pendingTimerSync = null
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                try {
                    if (TimerForegroundService.isServiceActive) {
                        val intent = Intent(this@MainActivity, TimerForegroundService::class.java).apply {
                            action = TimerForegroundService.ACTION_HIDE
                        }
                        startService(intent)
                    } else {
                        stopService(Intent(this@MainActivity, TimerForegroundService::class.java))
                    }
                } catch (_: Exception) {
                }
            }
        }

        @JavascriptInterface
        fun syncTimer(running: Boolean, elapsedMs: Long) {
            runOnUiThread {
                val keepAwake = running || elapsedMs > 0L
                if (keepAwake) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    val granted = ContextCompat.checkSelfPermission(
                        this@MainActivity,
                        Manifest.permission.POST_NOTIFICATIONS
                    ) == PackageManager.PERMISSION_GRANTED

                    if (!granted) {
                        if (!askedNotifPermissionThisSession) {
                            askedNotifPermissionThisSession = true
                            pendingTimerSync = Pair(running, elapsedMs)
                            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                        return@runOnUiThread
                    }
                }

                sendSyncToService(running, elapsedMs)
            }
        }

        @JavascriptInterface
        fun saveDoctorReportPdf(fileName: String, reportJson: String) {
            Thread {
                try {
                    val bytes = DoctorReportPdfGenerator.generatePdfBytes(reportJson)
                    runOnUiThread {
                        pendingDoctorPdfBytes = bytes
                        try {
                            createDoctorPdfLauncher.launch(fileName)
                        } catch (e: Exception) {
                            pendingDoctorPdfBytes = null
                            val msg = if (TimerForegroundService.currentLang == "en") "Could not save PDF" else "Δεν ήταν δυνατή η αποθήκευση PDF"
                            Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
                        }
                    }
                } catch (e: Exception) {
                    runOnUiThread {
                        val msg = if (TimerForegroundService.currentLang == "en") "Error creating PDF report" else "Σφάλμα δημιουργίας αναφοράς PDF"
                        Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
                    }
                }
            }.start()
        }

        @JavascriptInterface
        fun shareDoctorReportPdf(fileName: String, reportJson: String) {
            Thread {
                try {
                    val bytes = DoctorReportPdfGenerator.generatePdfBytes(reportJson)
                    val safeName = fileName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
                    val dir = File(cacheDir, "reports")
                    if (!dir.exists()) dir.mkdirs()
                    val pdfFile = File(dir, if (safeName.endsWith(".pdf")) safeName else "$safeName.pdf")
                    FileOutputStream(pdfFile).use { out ->
                        out.write(bytes)
                        out.flush()
                    }
                    val uri = FileProvider.getUriForFile(
                        this@MainActivity,
                        "${packageName}.fileprovider",
                        pdfFile
                    )
                    runOnUiThread {
                        try {
                            val isEn = (TimerForegroundService.currentLang == "en")
                            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "application/pdf"
                                putExtra(Intent.EXTRA_STREAM, uri)
                                putExtra(
                                    Intent.EXTRA_SUBJECT,
                                    if (isEn) "Baby Diary — Doctor Report" else "Ημερολόγιο Μωρού — Αναφορά για Παιδίατρο"
                                )
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            val chooserTitle = if (isEn) "Share Doctor Report" else "Αποστολή Αναφοράς στον Γιατρό"
                            startActivity(Intent.createChooser(shareIntent, chooserTitle))
                        } catch (e: Exception) {
                            val msg = if (TimerForegroundService.currentLang == "en") "Could not share PDF" else "Δεν ήταν δυνατή η αποστολή PDF"
                            Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
                        }
                    }
                } catch (e: Exception) {
                    runOnUiThread {
                        val msg = if (TimerForegroundService.currentLang == "en") "Error creating PDF report" else "Σφάλμα δημιουργίας αναφοράς PDF"
                        Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
                    }
                }
            }.start()
        }

        @JavascriptInterface
        fun saveBackupFile(fileName: String, jsonContent: String) {
            runOnUiThread {
                pendingBackupJson = jsonContent
                try {
                    createBackupLauncher.launch(fileName)
                } catch (e: Exception) {
                    pendingBackupJson = null
                    Toast.makeText(this@MainActivity, "Δεν ήταν δυνατή η αποθήκευση αρχείου", Toast.LENGTH_SHORT).show()
                }
            }
        }

        @JavascriptInterface
        fun openBackupFile() {
            runOnUiThread {
                try {
                    openBackupLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                } catch (e: Exception) {
                    Toast.makeText(this@MainActivity, "Δεν ήταν δυνατό το άνοιγμα αρχείου", Toast.LENGTH_SHORT).show()
                }
            }
        }

        @JavascriptInterface
        fun consumePendingRestoreJson(): String {
            val text = pendingRestoreJson ?: ""
            pendingRestoreJson = null
            return text
        }

        @JavascriptInterface
        fun setLanguage(lang: String) {
            val normalized = if (lang == "en") "en" else "el"
            TimerForegroundService.currentLang = normalized
            refreshNotificationUi()
        }

        @JavascriptInterface
        fun setBabyTheme(theme: String) {
            val normalized = when (theme) {
                "girl" -> "girl"
                "boy" -> "boy"
                else -> ""
            }
            TimerForegroundService.currentTheme = normalized
            refreshNotificationUi()
        }

        @JavascriptInterface
        fun setWifiSyncEnabled(enabled: Boolean, snapshotJson: String) {
            wifiSyncEnabled = enabled
            if (::localSyncManager.isInitialized) {
                localSyncManager.updateLocalSnapshot(snapshotJson)
                if (enabled) {
                    localSyncManager.start()
                } else {
                    localSyncManager.stop()
                }
            }
        }

        @JavascriptInterface
        fun updateWifiSnapshot(snapshotJson: String) {
            if (::localSyncManager.isInitialized) {
                localSyncManager.updateLocalSnapshot(snapshotJson)
            }
        }

        @JavascriptInterface
        fun syncOverWifi(snapshotJson: String, manualAddress: String, manualTrigger: Boolean) {
            if (::localSyncManager.isInitialized) {
                if (!localSyncManager.isRunning()) {
                    wifiSyncEnabled = true
                    localSyncManager.start()
                }
                localSyncManager.syncNow(snapshotJson, manualAddress, manualTrigger)
            }
        }

        @JavascriptInterface
        fun refreshWifiPeers() {
            if (::localSyncManager.isInitialized && localSyncManager.isRunning()) {
                localSyncManager.triggerDiscoveryPing()
            }
        }

        @JavascriptInterface
        fun getWifiSyncStatus(): String {
            return if (::localSyncManager.isInitialized) {
                localSyncManager.getStatusJson().toString()
            } else {
                "{}"
            }
        }

        @JavascriptInterface
        fun addCalendarEvent(
            title: String,
            description: String,
            location: String,
            startMs: Long,
            endMs: Long
        ) {
            runOnUiThread {
                try {
                    val safeEnd = if (endMs > startMs) endMs else (startMs + 30L * 60L * 1000L)
                    val calIntent = Intent(Intent.ACTION_INSERT).apply {
                        data = CalendarContract.Events.CONTENT_URI
                        putExtra(CalendarContract.Events.TITLE, title)
                        if (description.isNotBlank()) {
                            putExtra(CalendarContract.Events.DESCRIPTION, description)
                        }
                        if (location.isNotBlank()) {
                            putExtra(CalendarContract.Events.EVENT_LOCATION, location)
                        }
                        putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, startMs)
                        putExtra(CalendarContract.EXTRA_EVENT_END_TIME, safeEnd)
                    }
                    startActivity(calIntent)
                } catch (e: Exception) {
                    val msg = if (TimerForegroundService.currentLang == "en") {
                        "No calendar app found on this device"
                    } else {
                        "Δεν βρέθηκε εφαρμογή ημερολογίου στη συσκευή"
                    }
                    Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
                }
            }
        }

        @JavascriptInterface
        fun syncVisitReminders(remindersJson: String, requestPermissionIfNeeded: Boolean) {
            runOnUiThread {
                val hasItems = remindersJson.trim().length > 2
                if (hasItems && requestPermissionIfNeeded && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    val granted = ContextCompat.checkSelfPermission(
                        this@MainActivity,
                        Manifest.permission.POST_NOTIFICATIONS
                    ) == PackageManager.PERMISSION_GRANTED
                    if (!granted) {
                        pendingRemindersJson = remindersJson
                        notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        return@runOnUiThread
                    }
                }
                VisitReminderReceiver.syncAllReminders(this@MainActivity, remindersJson)
            }
        }

        @JavascriptInterface
        fun copyToClipboard(text: String) {
            runOnUiThread {
                try {
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("ImerologioMorouBackup", text))
                    val msg = if (TimerForegroundService.currentLang == "en") "Copied to clipboard" else "Αντιγράφηκε στο πρόχειρο"
                    Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
                } catch (e: Exception) {
                    val msg = if (TimerForegroundService.currentLang == "en") "Copy failed" else "Σφάλμα αντιγραφής"
                    Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
}
