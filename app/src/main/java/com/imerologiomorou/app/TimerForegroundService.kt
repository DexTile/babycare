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
        const val CHANNEL_ID = "feed_timer_lockscreen_v2"
        const val NOTIFICATION_ID = 1001

        const val ACTION_SYNC = "com.imerologiomorou.app.ACTION_SYNC"
        const val ACTION_START = "com.imerologiomorou.app.ACTION_START"
        const val ACTION_PAUSE = "com.imerologiomorou.app.ACTION_PAUSE"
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
                    // Reset back to ready 00:00 on lock screen while app stays open
                    isServiceActive = true
                    promoteToForeground()
                    notifyWebSync()
                } else {
                    // Second Stop tap while already at 00:00 hides the notification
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
                    description = "Προβολή χρονομέτρου με Έναρξη, Παύση και Διακοπή στην οθόνη κλειδώματος"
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

        val startPending = serviceActionPendingIntent(ACTION_START, 1)
        val pausePending = serviceActionPendingIntent(ACTION_PAUSE, 2)
        val stopPending = serviceActionPendingIntent(ACTION_STOP, 3)

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_timer_notif)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_STOPWATCH)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openPending)
            .addAction(0, "Έναρξη", startPending)
            .addAction(0, "Παύση", pausePending)
            .addAction(0, "Διακοπή", stopPending)

        if (isRunning) {
            val baseWhen = System.currentTimeMillis() - getCurrentElapsedMs()
            builder
                .setContentTitle("Χρονόμετρο Γεύματος")
                .setContentText("Σε εξέλιξη — Έναρξη / Παύση / Διακοπή")
                .setUsesChronometer(true)
                .setShowWhen(true)
                .setWhen(baseWhen)
        } else if (accumulatedMs > 0L) {
            val formatted = formatMMSS(accumulatedMs)
            builder
                .setContentTitle("Χρονόμετρο Γεύματος • $formatted")
                .setContentText("Σε παύση — πατήστε «Έναρξη» για συνέχεια ή «Διακοπή»")
                .setUsesChronometer(false)
                .setShowWhen(false)
        } else {
            builder
                .setContentTitle("Χρονόμετρο Γεύματος • 00:00")
                .setContentText("Έτοιμο — πατήστε «Έναρξη» από την οθόνη κλειδώματος")
                .setUsesChronometer(false)
                .setShowWhen(false)
        }

        val notification = builder.build()

        // Request Android 16+ Live Update promotion while timer is active
        if (Build.VERSION.SDK_INT >= 36 && (isRunning || accumulatedMs > 0L)) {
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
