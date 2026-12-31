package com.imerologiomorou.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat

class TimerForegroundService : Service() {

    companion object {
        const val CHANNEL_ID = "feed_timer_lockscreen_channel"
        const val NOTIFICATION_ID = 1001

        const val ACTION_SYNC = "com.imerologiomorou.app.ACTION_SYNC"
        const val ACTION_TOGGLE = "com.imerologiomorou.app.ACTION_TOGGLE"
        const val ACTION_STOP = "com.imerologiomorou.app.ACTION_STOP"

        const val EXTRA_RUNNING = "extra_running"
        const val EXTRA_ELAPSED_MS = "extra_elapsed_ms"

        @Volatile
        var isServiceActive: Boolean = false

        @Volatile
        var isRunning: Boolean = false

        @Volatile
        var accumulatedMs: Long = 0L

        @Volatile
        var startedAtEpochMs: Long = 0L

        @Volatile
        var onTimerStateChanged: ((running: Boolean, elapsedMs: Long) -> Unit)? = null

        fun getCurrentElapsedMs(): Long {
            return if (isRunning && startedAtEpochMs > 0L) {
                accumulatedMs + (System.currentTimeMillis() - startedAtEpochMs).coerceAtLeast(0L)
            } else {
                accumulatedMs.coerceAtLeast(0L)
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_SYNC -> {
                val running = intent.getBooleanExtra(EXTRA_RUNNING, false)
                val elapsed = intent.getLongExtra(EXTRA_ELAPSED_MS, 0L).coerceAtLeast(0L)
                if (!running && elapsed == 0L) {
                    stopAndClear()
                    return START_NOT_STICKY
                }
                isServiceActive = true
                isRunning = running
                accumulatedMs = elapsed
                startedAtEpochMs = if (running) System.currentTimeMillis() else 0L
                promoteToForeground()
            }

            ACTION_TOGGLE -> {
                if (isRunning) {
                    accumulatedMs = getCurrentElapsedMs()
                    isRunning = false
                    startedAtEpochMs = 0L
                } else {
                    isRunning = true
                    startedAtEpochMs = System.currentTimeMillis()
                }
                isServiceActive = true
                promoteToForeground()
                onTimerStateChanged?.invoke(isRunning, getCurrentElapsedMs())
            }

            ACTION_STOP -> {
                stopAndClear()
                onTimerStateChanged?.invoke(false, 0L)
                return START_NOT_STICKY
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
                    "Χρονόμετρο Γεύματος",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Προβολή ενεργού χρονομέτρου θηλασμού στην οθόνη κλειδώματος και στη γραμμή κατάστασης"
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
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

    private fun buildNotification(): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val toggleIntent = Intent(this, TimerForegroundService::class.java).apply {
            action = ACTION_TOGGLE
        }
        val togglePending = PendingIntent.getService(
            this,
            1,
            toggleIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, TimerForegroundService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            2,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val toggleLabel = if (isRunning) "Παύση" else "Συνέχεια"

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_timer_notif)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_STOPWATCH)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openPending)
            .addAction(0, toggleLabel, togglePending)
            .addAction(0, "Μηδενισμός", stopPending)

        if (isRunning) {
            val baseWhen = System.currentTimeMillis() - getCurrentElapsedMs()
            builder
                .setContentTitle("Χρονόμετρο Γεύματος")
                .setContentText("Σε εξέλιξη — πατήστε για επιστροφή στην εφαρμογή")
                .setUsesChronometer(true)
                .setShowWhen(true)
                .setWhen(baseWhen)
        } else {
            val formatted = formatMMSS(accumulatedMs)
            builder
                .setContentTitle("Χρονόμετρο Γεύματος • $formatted")
                .setContentText("Σε παύση — πατήστε «Συνέχεια» ή ανοίξτε την εφαρμογή")
                .setUsesChronometer(false)
                .setShowWhen(false)
        }

        return builder.build()
    }

    private fun formatMMSS(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val mins = totalSec / 60L
        val secs = totalSec % 60L
        return String.format("%02d:%02d", mins, secs)
    }
}
