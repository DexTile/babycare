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
import android.provider.Settings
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
    private var pendingUpdateDownloadUrl: String? = null
    @Volatile
    private var updateDownloading = false

    private val installPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        val pendingUrl = pendingUpdateDownloadUrl
        pendingUpdateDownloadUrl = null
        if (!pendingUrl.isNullOrBlank() && AppUpdateManager.canInstallPackages(this)) {
            startApkDownloadAndInstall(pendingUrl)
        }
    }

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
                val msg = tr("backup_saved")
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                val msg = tr("backup_err")
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun tr(key: String): String {
        val lang = TimerForegroundService.currentLang
        return when (key) {
            "backup_saved" -> when (lang) {
                "el" -> "Το αντίγραφο αποθηκεύτηκε"
                "de" -> "Backup gespeichert"
                "fr" -> "Sauvegarde enregistrée"
                "it" -> "Backup salvato"
                "ru" -> "Копия сохранена"
                "sr" -> "Kopija je sačuvana"
                "es" -> "Copia guardada"
                "pl" -> "Kopia zapisana"
                "pt" -> "Backup salvo"
                "sv" -> "Kopia sparad"
                "no" -> "Sikkerhetskopi lagret"
                else -> "Backup saved"
            }
            "backup_err" -> when (lang) {
                "el" -> "Σφάλμα αποθήκευσης αντιγράφου"
                "de" -> "Fehler beim Speichern des Backups"
                "fr" -> "Erreur d'enregistrement"
                "it" -> "Errore nel salvataggio del backup"
                "ru" -> "Ошибка сохранения копии"
                "sr" -> "Greška pri čuvanju kopije"
                "es" -> "Error al guardar la copia"
                "pl" -> "Błąd zapisywania kopii"
                "pt" -> "Erro ao salvar backup"
                "sv" -> "Fel vid sparande av kopia"
                "no" -> "Feil ved lagring av kopi"
                else -> "Error saving backup"
            }
            "pdf_saved" -> when (lang) {
                "el" -> "Η αναφορά για τον γιατρό αποθηκεύτηκε (PDF)"
                "de" -> "Arztbericht (PDF) gespeichert"
                "fr" -> "Rapport PDF enregistré"
                "it" -> "Report PDF salvato"
                "ru" -> "PDF-отчёт для врача сохранён"
                "sr" -> "PDF izveštaj za lekara sačuvan"
                "es" -> "Informe PDF guardado"
                "pl" -> "Raport PDF zapisany"
                "pt" -> "Relatório PDF salvo"
                "sv" -> "Läkar-PDF sparad"
                "no" -> "Lege-PDF lagret"
                else -> "Doctor report PDF saved"
            }
            "pdf_err" -> when (lang) {
                "el" -> "Σφάλμα αποθήκευσης PDF"
                "de" -> "Fehler beim Speichern des PDF"
                "fr" -> "Erreur d'enregistrement PDF"
                "it" -> "Errore nel salvataggio PDF"
                "ru" -> "Ошибка сохранения PDF"
                "sr" -> "Greška pri čuvanju PDF-a"
                "es" -> "Error al guardar el PDF"
                "pl" -> "Błąd zapisywania PDF"
                "pt" -> "Erro ao salvar PDF"
                "sv" -> "Fel vid sparande av PDF"
                "no" -> "Feil ved lagring av PDF"
                else -> "Error saving PDF report"
            }
            "backup_empty" -> when (lang) {
                "el" -> "Το αρχείο αντιγράφου είναι κενό"
                "de" -> "Backup-Datei ist leer"
                "fr" -> "Le fichier est vide"
                "it" -> "Il file di backup è vuoto"
                "ru" -> "Файл копии пуст"
                "sr" -> "Fajl kopije je prazan"
                "es" -> "El archivo está vacío"
                "pl" -> "Plik kopii jest pusty"
                "pt" -> "Arquivo de backup vazio"
                "sv" -> "Filen är tom"
                "no" -> "Filen er tom"
                else -> "Backup file is empty"
            }
            "backup_read_err" -> when (lang) {
                "el" -> "Σφάλμα ανάγνωσης αρχείου αντιγράφου"
                "de" -> "Fehler beim Lesen der Backup-Datei"
                "fr" -> "Erreur de lecture du fichier"
                "it" -> "Errore di lettura del file"
                "ru" -> "Ошибка чтения файла копии"
                "sr" -> "Greška pri čitanju fajla"
                "es" -> "Error al leer el archivo"
                "pl" -> "Błąd odczytu pliku"
                "pt" -> "Erro ao ler o arquivo"
                "sv" -> "Fel vid läsning av filen"
                "no" -> "Feil ved lesing av filen"
                else -> "Error reading backup file"
            }
            "pdf_subject" -> when (lang) {
                "el" -> "Ημερολόγιο Μωρού — Αναφορά για Παιδίατρο"
                "de" -> "Babytagebuch — Arztbericht"
                "fr" -> "Journal de Bébé — Rapport Pédiatre"
                "it" -> "Diario del Bebè — Report Pediatra"
                "ru" -> "Дневник Малыша — Отчёт для педиатра"
                "sr" -> "Dnevnik Bebe — Izveštaj za pedijatra"
                "es" -> "Diario del Bebé — Informe para Pediatra"
                "pl" -> "Dziennik Malucha — Raport dla pediatry"
                "pt" -> "Diário do Bebê — Relatório Pediátrico"
                "sv" -> "Babydagbok — Läkar- & BVC-rapport"
                "no" -> "Babydagbok — Legerapport"
                else -> "Baby Diary — Doctor Report"
            }
            "pdf_share_title" -> when (lang) {
                "el" -> "Αποστολή Αναφοράς στον Γιατρό"
                "de" -> "Arztbericht teilen"
                "fr" -> "Partager le rapport"
                "it" -> "Condividi report"
                "ru" -> "Поделиться отчётом"
                "sr" -> "Podeli izveštaj"
                "es" -> "Compartir informe"
                "pl" -> "Udostępnij raport"
                "pt" -> "Compartilhar relatório"
                "sv" -> "Dela rapport"
                "no" -> "Del rapport"
                else -> "Share Doctor Report"
            }
            "no_calendar" -> when (lang) {
                "el" -> "Δεν βρέθηκε εφαρμογή ημερολογίου στη συσκευή"
                "de" -> "Keine Kalender-App gefunden"
                "fr" -> "Aucune application calendrier trouvée"
                "it" -> "Nessuna app calendario trovata"
                "ru" -> "Приложение календаря не найдено"
                "sr" -> "Aplikacija kalendara nije pronađena"
                "es" -> "No se encontró aplicación de calendario"
                "pl" -> "Nie znaleziono aplikacji kalendarza"
                "pt" -> "Nenhum app de calendário encontrado"
                "sv" -> "Ingen kalenderapp hittades"
                "no" -> "Ingen kalenderapp funnet"
                else -> "No calendar app found on this device"
            }
            "copied" -> when (lang) {
                "el" -> "Αντιγράφηκε στο πρόχειρο"
                "de" -> "In Zwischenablage kopiert"
                "fr" -> "Copié dans le presse-papiers"
                "it" -> "Copiato negli appunti"
                "ru" -> "Скопировано в буфер"
                "sr" -> "Kopirano u privremenu memoriju"
                "es" -> "Copiado al portapapeles"
                "pl" -> "Skopiowano do schowka"
                "pt" -> "Copiado para a área de transferência"
                "sv" -> "Kopierat till urklipp"
                "no" -> "Kopiert til utklippstavlen"
                else -> "Copied to clipboard"
            }
            else -> when (lang) {
                "el" -> "Σφάλμα ενέργειας"
                else -> "Action failed"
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
                val msg = tr("pdf_saved")
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                val msg = tr("pdf_err")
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
                val msg = tr("backup_empty")
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                return@registerForActivityResult
            }
            pendingRestoreJson = text
            webView.evaluateJavascript(
                "if(window.onNativeBackupReady){window.onNativeBackupReady();}",
                null
            )
        } catch (e: Exception) {
            val msg = tr("backup_read_err")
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

    private fun startApkDownloadAndInstall(downloadUrl: String) {
        if (updateDownloading) return
        if (!AppUpdateManager.canInstallPackages(this)) {
            pendingUpdateDownloadUrl = downloadUrl
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    val permIntent = Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:$packageName")
                    )
                    installPermissionLauncher.launch(permIntent)
                }
            } catch (_: Exception) {
                pendingUpdateDownloadUrl = null
            }
            val payload = JSONObject().apply {
                put("status", "need_permission")
            }
            webView.evaluateJavascript(
                "if(window.onNativeUpdateDownload){window.onNativeUpdateDownload($payload);}",
                null
            )
            return
        }

        updateDownloading = true
        val startPayload = JSONObject().apply {
            put("status", "downloading")
            put("progress", 0)
        }
        webView.evaluateJavascript(
            "if(window.onNativeUpdateDownload){window.onNativeUpdateDownload($startPayload);}",
            null
        )

        AppUpdateManager.downloadApk(
            context = this,
            downloadUrl = downloadUrl,
            onProgress = { pct ->
                runOnUiThread {
                    val p = JSONObject().apply {
                        put("status", "downloading")
                        put("progress", pct)
                    }
                    webView.evaluateJavascript(
                        "if(window.onNativeUpdateDownload){window.onNativeUpdateDownload($p);}",
                        null
                    )
                }
            },
            onSuccess = { apkFile ->
                runOnUiThread {
                    updateDownloading = false
                    val done = JSONObject().apply {
                        put("status", "installing")
                        put("progress", 100)
                    }
                    webView.evaluateJavascript(
                        "if(window.onNativeUpdateDownload){window.onNativeUpdateDownload($done);}",
                        null
                    )
                    try {
                        AppUpdateManager.launchApkInstaller(this, apkFile)
                    } catch (_: Exception) {
                        val err = JSONObject().apply {
                            put("status", "error")
                            put("error", "install_failed")
                        }
                        webView.evaluateJavascript(
                            "if(window.onNativeUpdateDownload){window.onNativeUpdateDownload($err);}",
                            null
                        )
                    }
                }
            },
            onError = { errCode ->
                runOnUiThread {
                    updateDownloading = false
                    val err = JSONObject().apply {
                        put("status", "error")
                        put("error", errCode)
                    }
                    webView.evaluateJavascript(
                        "if(window.onNativeUpdateDownload){window.onNativeUpdateDownload($err);}",
                        null
                    )
                }
            }
        )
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
                            val msg = tr("pdf_err")
                            Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
                        }
                    }
                } catch (e: Exception) {
                    runOnUiThread {
                        val msg = tr("pdf_err")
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
                            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "application/pdf"
                                putExtra(Intent.EXTRA_STREAM, uri)
                                putExtra(Intent.EXTRA_SUBJECT, tr("pdf_subject"))
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            val chooserTitle = tr("pdf_share_title")
                            startActivity(Intent.createChooser(shareIntent, chooserTitle))
                        } catch (e: Exception) {
                            val msg = tr("pdf_err")
                            Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
                        }
                    }
                } catch (e: Exception) {
                    runOnUiThread {
                        val msg = tr("pdf_err")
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
            val supported = setOf("el", "en", "de", "fr", "it", "ru", "sr", "es", "pl", "pt", "sv", "no")
            val normalized = if (lang in supported) lang else "el"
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
                    val msg = tr("no_calendar")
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
                    val msg = tr("copied")
                    Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
                } catch (e: Exception) {
                    val msg = tr("copy_err")
                    Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
                }
            }
        }

        @JavascriptInterface
        fun getAppVersionInfo(): String {
            val info = AppUpdateManager.getCurrentVersionInfo(this@MainActivity)
            return JSONObject().apply {
                put("versionCode", info.versionCode)
                put("versionName", info.versionName)
                put("githubRepo", info.defaultRepo)
            }.toString()
        }

        @JavascriptInterface
        fun checkForUpdate(repoOverride: String, manual: Boolean) {
            AppUpdateManager.checkForUpdate(this@MainActivity, repoOverride, manual) { resultJson ->
                runOnUiThread {
                    webView.evaluateJavascript(
                        "if(window.onNativeUpdateCheck){window.onNativeUpdateCheck($resultJson);}",
                        null
                    )
                }
            }
        }

        @JavascriptInterface
        fun downloadAndInstallUpdate(downloadUrl: String) {
            runOnUiThread {
                if (downloadUrl.isNotBlank()) {
                    startApkDownloadAndInstall(downloadUrl)
                }
            }
        }

        @JavascriptInterface
        fun openUrlExternal(url: String) {
            runOnUiThread {
                try {
                    if (url.startsWith("https://") || url.startsWith("http://")) {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                    }
                } catch (_: Exception) {
                }
            }
        }
    }
}
