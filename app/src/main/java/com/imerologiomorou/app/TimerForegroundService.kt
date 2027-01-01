package com.imerologiomorou.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat

class TimerForegroundService : Service() {

    companion object {
        const val CHANNEL_ID = "feed_timer_lockscreen_v2"
        const val NOTIFICATION_ID = 1001

        const val ACTION_SYNC = "com.imerologiomorou.app.ACTION_SYNC"
        const val ACTION_START = "com.imerologiomorou.app.ACTION_START"
        const val ACTION_PAUSE = "com.imerologiomorou.app.ACTION_PAUSE"
        const val ACTION_TOGGLE = "com.imerologiomorou.app.ACTION_TOGGLE"
        const val ACTION_STOP = "com.imerologiomorou.app.ACTION_STOP"
        const val ACTION_HIDE = "com.imerologiomorou.app.ACTION_HIDE"
        const val ACTION_REFRESH_UI = "com.imerologiomorou.app.ACTION_REFRESH_UI"

        const val EXTRA_RUNNING = "extra_running"
        const val EXTRA_ELAPSED_MS = "extra_elapsed_ms"
        const val EXTRA_OPEN_SAVE_TIMER = "extra_open_save_timer"

        @Volatile
        var currentLang: String = "el"

        @Volatile
        var currentTheme: String = ""

        @Volatile
        var isServiceActive: Boolean = false

        @Volatile
        var isRunning: Boolean = false

        @Volatile
        var accumulatedMs: Long = 0L

        @Volatile
        var startedAtEpochMs: Long = 0L

        @Volatile
        var pendingWebSync: Boolean = false

        @Volatile
        var onTimerStateChanged: ((running: Boolean, elapsedMs: Long) -> Unit)? = null

        fun getCurrentElapsedMs(): Long {
            return if (isRunning && startedAtEpochMs > 0L) {
                accumulatedMs + (System.currentTimeMillis() - startedAtEpochMs).coerceAtLeast(0L)
            } else {
                accumulatedMs.coerceAtLeast(0L)
            }
        }

        fun pauseForSave(): Long {
            if (isRunning) {
                accumulatedMs = getCurrentElapsedMs().coerceAtLeast(1L)
                isRunning = false
                startedAtEpochMs = 0L
            }
            return accumulatedMs.coerceAtLeast(0L)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_SYNC -> {
                val running = intent.getBooleanExtra(EXTRA_RUNNING, false)
                val elapsed = intent.getLongExtra(EXTRA_ELAPSED_MS, 0L).coerceAtLeast(0L)
                isServiceActive = true
                isRunning = running
                accumulatedMs = elapsed
                startedAtEpochMs = if (running) System.currentTimeMillis() else 0L
                promoteToForeground()
            }

            ACTION_HIDE -> {
                stopAndClear()
                return START_NOT_STICKY
            }

            ACTION_REFRESH_UI -> {
                if (isServiceActive) {
                    promoteToForeground()
                }
            }

            ACTION_TOGGLE -> {
                if (isRunning) {
                    accumulatedMs = getCurrentElapsedMs().coerceAtLeast(1L)
                    isRunning = false
                    startedAtEpochMs = 0L
                } else {
                    isRunning = true
                    startedAtEpochMs = System.currentTimeMillis()
                }
                isServiceActive = true
                promoteToForeground()
                notifyWebSync()
            }

            ACTION_START -> {
                if (!isRunning) {
                    isRunning = true
                    startedAtEpochMs = System.currentTimeMillis()
                }
                isServiceActive = true
                promoteToForeground()
                notifyWebSync()
            }

            ACTION_PAUSE -> {
                if (isRunning) {
                    accumulatedMs = getCurrentElapsedMs().coerceAtLeast(1L)
                    isRunning = false
                    startedAtEpochMs = 0L
                    isServiceActive = true
                    promoteToForeground()
                    notifyWebSync()
                }
            }

            ACTION_STOP -> {
                val wasActive = isRunning || accumulatedMs > 0L
                isRunning = false
                accumulatedMs = 0L
                startedAtEpochMs = 0L
                if (wasActive) {
                    isServiceActive = true
                    promoteToForeground()
                    notifyWebSync()
                } else {
                    stopAndClear()
                    notifyWebSync()
                    return START_NOT_STICKY
                }
            }

            else -> {
                if (isServiceActive) {
                    promoteToForeground()
                } else {
                    stopAndClear()
                    return START_NOT_STICKY
                }
            }
        }
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        stopAndClear()
        super.onTaskRemoved(rootIntent)
    }

    private fun notifyWebSync() {
        val elapsed = getCurrentElapsedMs()
        val cb = onTimerStateChanged
        if (cb != null) {
            pendingWebSync = false
            cb.invoke(isRunning, elapsed)
        } else {
            pendingWebSync = true
        }
    }

    private fun stopAndClear() {
        isServiceActive = false
        isRunning = false
        accumulatedMs = 0L
        startedAtEpochMs = 0L
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val existing = manager.getNotificationChannel(CHANNEL_ID)
            if (existing == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Χρονόμετρο Γεύματος (Οθόνη Κλειδώματος)",
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = "Γραφική προβολή χρονομέτρου στην οθόνη κλειδώματος και στη γραμμή κατάστασης"
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                    setSound(null, null)
                    enableVibration(false)
                    setShowBadge(false)
                }
                manager.createNotificationChannel(channel)
            }
        }
    }

    private fun promoteToForeground() {
        ensureChannel()
        val notification = buildNotification()
        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType)
    }

    private fun serviceActionPendingIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(this, TimerForegroundService::class.java).apply {
            this.action = action
        }
        return PendingIntent.getService(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun primaryBtnDrawable(): Int = when (currentTheme) {
        "girl" -> R.drawable.bg_notif_btn_primary_girl
        "boy" -> R.drawable.bg_notif_btn_primary_boy
        else -> R.drawable.bg_notif_btn_primary_neutral
    }

    private fun iconBgDrawable(): Int = when (currentTheme) {
        "girl" -> R.drawable.bg_notif_icon_girl
        "boy" -> R.drawable.bg_notif_icon_boy
        else -> R.drawable.bg_notif_icon_neutral
    }

    private fun accentColorInt(): Int = when (currentTheme) {
        "girl" -> Color.parseColor("#D96B8A")
        "boy" -> Color.parseColor("#4E86C6")
        else -> Color.parseColor("#C48B5C")
    }

    private fun buildNotification(): Notification {
        val lang = currentLang
        val elapsedMs = getCurrentElapsedMs()
        val hasTime = isRunning || elapsedMs > 0L
        val formattedTime = formatMMSS(elapsedMs)
        val chronoBase = SystemClock.elapsedRealtime() - elapsedMs

        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val saveIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_SAVE_TIMER, true)
        }
        val savePending = PendingIntent.getActivity(
            this,
            4,
            saveIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val togglePending = serviceActionPendingIntent(ACTION_TOGGLE, 1)
        val stopPending = serviceActionPendingIntent(ACTION_STOP, 3)

        val headerTitle = when (lang) {
            "el" -> "ΧΡΟΝΟΜΕΤΡΟ ΓΕΥΜΑΤΟΣ"
            "de" -> "STILL-TIMER"
            "fr" -> "CHRONO REPAS"
            "it" -> "TIMER POPPATA"
            "ru" -> "ТАЙМЕР КОРМЛЕНИЯ"
            "sr" -> "TAJMER OBROKA"
            "es" -> "CRONÓMETRO DE TOMA"
            "pl" -> "STOPER KARMIENIA"
            "pt" -> "CRONÔMETRO DE MAMADA"
            "sv" -> "MATNINGSTIMER"
            "no" -> "AMMETIMER"
            else -> "FEED TIMER"
        }
        val compactPrefix = when (lang) {
            "el" -> "Χρονόμετρο"
            "de" -> "Timer"
            "fr" -> "Chrono"
            "it" -> "Timer"
            "ru" -> "Таймер"
            "sr" -> "Tajmer"
            "es" -> "Cronómetro"
            "pl" -> "Stoper"
            "pt" -> "Cronômetro"
            "sv" -> "Timer"
            "no" -> "Timer"
            else -> "Feed Timer"
        }
        val statusText = when {
            isRunning -> when (lang) {
                "el" -> "● Σε εξέλιξη"
                "de" -> "● Läuft"
                "fr" -> "● En cours"
                "it" -> "● In corso"
                "ru" -> "● Идёт"
                "sr" -> "● U toku"
                "es" -> "● En curso"
                "pl" -> "● Trwa"
                "pt" -> "● Ativo"
                "sv" -> "● Pågår"
                "no" -> "● Pågår"
                else -> "● Running"
            }
            hasTime -> when (lang) {
                "el" -> "❚❚ Σε παύση"
                "de" -> "❚❚ Pausiert"
                "fr" -> "❚❚ En pause"
                "it" -> "❚❚ In pausa"
                "ru" -> "❚❚ Пауза"
                "sr" -> "❚❚ Pauza"
                "es" -> "❚❚ En pausa"
                "pl" -> "❚❚ Pauza"
                "pt" -> "❚❚ Pausado"
                "sv" -> "❚❚ Pausad"
                "no" -> "❚❚ Satt på pause"
                else -> "❚❚ Paused"
            }
            else -> when (lang) {
                "el" -> "Έτοιμο"
                "de" -> "Bereit"
                "fr" -> "Prêt"
                "it" -> "Pronto"
                "ru" -> "Готово"
                "sr" -> "Spremno"
                "es" -> "Listo"
                "pl" -> "Gotowe"
                "pt" -> "Pronto"
                "sv" -> "Redo"
                "no" -> "Klar"
                else -> "Ready"
            }
        }
        val toggleLabel = when {
            isRunning -> when (lang) {
                "el" -> "❚❚ Παύση"
                "de" -> "❚❚ Pause"
                "fr" -> "❚❚ Pause"
                "it" -> "❚❚ Pausa"
                "ru" -> "❚❚ Пауза"
                "sr" -> "❚❚ Pauza"
                "es" -> "❚❚ Pausa"
                "pl" -> "❚❚ Pauza"
                "pt" -> "❚❚ Pausar"
                "sv" -> "❚❚ Pausa"
                "no" -> "❚❚ Pause"
                else -> "❚❚ Pause"
            }
            hasTime -> when (lang) {
                "el" -> "▶ Συνέχεια"
                "de" -> "▶ Weiter"
                "fr" -> "▶ Reprendre"
                "it" -> "▶ Riprendi"
                "ru" -> "▶ Продолжить"
                "sr" -> "▶ Nastavi"
                "es" -> "▶ Continuar"
                "pl" -> "▶ Wznów"
                "pt" -> "▶ Continuar"
                "sv" -> "▶ Fortsätt"
                "no" -> "▶ Fortsett"
                else -> "▶ Resume"
            }
            else -> when (lang) {
                "el" -> "▶ Έναρξη"
                "de" -> "▶ Start"
                "fr" -> "▶ Démarrer"
                "it" -> "▶ Avvia"
                "ru" -> "▶ Старт"
                "sr" -> "▶ Start"
                "es" -> "▶ Iniciar"
                "pl" -> "▶ Start"
                "pt" -> "▶ Iniciar"
                "sv" -> "▶ Starta"
                "no" -> "▶ Start"
                else -> "▶ Start"
            }
        }
        val saveLabel = when (lang) {
            "el" -> "Αποθήκευση"
            "de" -> "Speichern"
            "fr" -> "Enregistrer"
            "it" -> "Salva"
            "ru" -> "Сохранить"
            "sr" -> "Sačuvaj"
            "es" -> "Guardar"
            "pl" -> "Zapisz"
            "pt" -> "Salvar"
            "sv" -> "Spara"
            "no" -> "Lagre"
            else -> "Save"
        }
        val stopLabel = when (lang) {
            "el" -> "■ Καθαρισμός / Διακοπή"
            "de" -> "■ Löschen / Stopp"
            "fr" -> "■ Effacer / Arrêter"
            "it" -> "■ Azzera / Stop"
            "ru" -> "■ Сброс / Стоп"
            "sr" -> "■ Obriši / Stop"
            "es" -> "■ Limpiar / Parar"
            "pl" -> "■ Wyczyść / Stop"
            "pt" -> "■ Limpar / Parar"
            "sv" -> "■ Rensa / Stopp"
            "no" -> "■ Nullstill / Stopp"
            else -> "■ Clear / Stop"
        }

        val primaryBg = primaryBtnDrawable()
        val iconBg = iconBgDrawable()
        val pillBg = when {
            isRunning -> R.drawable.bg_notif_pill_running
            hasTime -> R.drawable.bg_notif_pill_paused
            else -> R.drawable.bg_notif_pill_ready
        }
        val pillTextColor = ContextCompat.getColor(
            this,
            when {
                isRunning -> R.color.notif_pill_running_text
                hasTime -> R.color.notif_pill_paused_text
                else -> R.color.notif_pill_ready_text
            }
        )

        // --- Compact (Collapsed Status Bar / Lock Screen) RemoteViews ---
        val compactViews = RemoteViews(packageName, R.layout.notification_timer_compact).apply {
            setInt(R.id.notif_compact_icon, "setBackgroundResource", iconBg)
            setTextViewText(R.id.notif_compact_label, "$compactPrefix • $statusText")
            setInt(R.id.notif_compact_toggle, "setBackgroundResource", primaryBg)
            setTextViewText(R.id.notif_compact_toggle, toggleLabel)
            setOnClickPendingIntent(R.id.notif_compact_toggle, togglePending)

            if (isRunning) {
                setViewVisibility(R.id.notif_compact_chronometer, View.VISIBLE)
                setViewVisibility(R.id.notif_compact_paused_time, View.GONE)
                setChronometer(R.id.notif_compact_chronometer, chronoBase, "%s", true)
            } else {
                setChronometer(R.id.notif_compact_chronometer, chronoBase, "%s", false)
                setViewVisibility(R.id.notif_compact_chronometer, View.GONE)
                setViewVisibility(R.id.notif_compact_paused_time, View.VISIBLE)
                setTextViewText(R.id.notif_compact_paused_time, formattedTime)
            }
        }

        // --- Expanded (Graphic In-App Timer Card Mirror) RemoteViews ---
        val expandedViews = RemoteViews(packageName, R.layout.notification_timer_expanded).apply {
            setTextViewText(R.id.notif_title, headerTitle)
            setTextViewText(R.id.notif_status_pill, statusText)
            setInt(R.id.notif_status_pill, "setBackgroundResource", pillBg)
            setTextColor(R.id.notif_status_pill, pillTextColor)

            if (isRunning) {
                setViewVisibility(R.id.notif_chronometer, View.VISIBLE)
                setViewVisibility(R.id.notif_paused_time, View.GONE)
                setChronometer(R.id.notif_chronometer, chronoBase, "%s", true)
            } else {
                setChronometer(R.id.notif_chronometer, chronoBase, "%s", false)
                setViewVisibility(R.id.notif_chronometer, View.GONE)
                setViewVisibility(R.id.notif_paused_time, View.VISIBLE)
                setTextViewText(R.id.notif_paused_time, formattedTime)
            }

            setInt(R.id.notif_btn_toggle, "setBackgroundResource", primaryBg)
            setTextViewText(R.id.notif_btn_toggle, toggleLabel)
            setOnClickPendingIntent(R.id.notif_btn_toggle, togglePending)

            setTextViewText(R.id.notif_btn_save, saveLabel)
            setOnClickPendingIntent(R.id.notif_btn_save, savePending)

            setTextViewText(R.id.notif_btn_stop, stopLabel)
            setOnClickPendingIntent(R.id.notif_btn_stop, stopPending)

            if (hasTime) {
                setViewVisibility(R.id.notif_btn_save, View.VISIBLE)
                setViewVisibility(R.id.notif_btn_stop, View.VISIBLE)
            } else {
                setViewVisibility(R.id.notif_btn_save, View.GONE)
                setViewVisibility(R.id.notif_btn_stop, View.GONE)
            }
        }

        val fallbackTitle = if (isEn) "Feed Timer • $formattedTime" else "Χρονόμετρο Γεύματος • $formattedTime"

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_timer_notif)
            .setColor(accentColorInt())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_STOPWATCH)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentTitle(fallbackTitle)
            .setContentText(statusText)
            .setContentIntent(openPending)
            .setStyle(NotificationCompat.DecoratedCustomViewStyle())
            .setCustomContentView(compactViews)
            .setCustomBigContentView(expandedViews)
            .setCustomHeadsUpContentView(compactViews)

        val notification = builder.build()

        if (Build.VERSION.SDK_INT >= 36 && hasTime) {
            notification.extras.putBoolean("android.requestPromotedOngoing", true)
        }

        return notification
    }

    private fun formatMMSS(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val mins = totalSec / 60L
        val secs = totalSec % 60L
        return String.format("%02d:%02d", mins, secs)
    }
}
