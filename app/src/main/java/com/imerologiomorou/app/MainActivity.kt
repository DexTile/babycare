package com.imerologiomorou.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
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
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private var fileChooserCallback: ValueCallback<Array<Uri>>? = null
    private var pendingBackupJson: String? = null
    private var pendingTimerSync: Pair<Boolean, Long>? = null
    private var askedNotifPermissionThisSession = false

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val pending = pendingTimerSync
        pendingTimerSync = null
        if (granted && pending != null) {
            sendSyncToService(pending.first, pending.second)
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
                contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(json.toByteArray(Charsets.UTF_8))
                }
                Toast.makeText(this, "Το αντίγραφο αποθηκεύτηκε", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(this, "Σφάλμα αποθήκευσης αντιγράφου", Toast.LENGTH_SHORT).show()
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val root = FrameLayout(this)
        webView = WebView(this)
        root.addView(
            webView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        setContentView(root)

        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        with(webView.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            allowFileAccess = true
            cacheMode = WebSettings.LOAD_DEFAULT
        }

        webView.webViewClient = WebViewClient()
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

        webView.addJavascriptInterface(AndroidBridge(), "AndroidBridge")
        webView.loadUrl("file:///android_asset/index.html")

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

    override fun onResume() {
        super.onResume()
        TimerForegroundService.onTimerStateChanged = { running, elapsedMs ->
            pushTimerStateToWeb(running, elapsedMs)
        }
        if (TimerForegroundService.isServiceActive) {
            pushTimerStateToWeb(
                TimerForegroundService.isRunning,
                TimerForegroundService.getCurrentElapsedMs()
            )
        }
    }

    override fun onDestroy() {
        TimerForegroundService.onTimerStateChanged = null
        super.onDestroy()
    }

    private fun pushTimerStateToWeb(running: Boolean, elapsedMs: Long) {
        runOnUiThread {
            if (running) {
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
            if (!running && elapsedMs == 0L) {
                if (TimerForegroundService.isServiceActive) {
                    startService(intent)
                }
            } else {
                ContextCompat.startForegroundService(this, intent)
            }
        } catch (_: Exception) {
            // Ignore if system temporarily restricts background FGS start
        }
    }

    inner class AndroidBridge {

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
        fun syncTimer(running: Boolean, elapsedMs: Long) {
            runOnUiThread {
                if (running) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }

                val shouldShow = running || elapsedMs > 0L
                if (!shouldShow) {
                    sendSyncToService(false, 0L)
                    return@runOnUiThread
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
    }
}
