package com.imerologiomorou.app

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject

class VisitReminderReceiver : BroadcastReceiver() {

    companion object {
        const val CHANNEL_ID = "doctor_visit_reminders_v1"
        const val ACTION_FIRE_REMINDER = "com.imerologiomorou.app.ACTION_FIRE_VISIT_REMINDER"
        const val EXTRA_REMINDER_ID = "extra_reminder_id"
        const val EXTRA_TITLE = "extra_reminder_title"
        const val EXTRA_BODY = "extra_reminder_body"
        const val EXTRA_OPEN_TAB = "extra_open_tab"

        private const val PREFS_NAME = "imerologio_visit_reminders_prefs"
        private const val KEY_MAP = "scheduled_reminders_json"

        private fun requestCodeFor(id: String): Int {
            return 20000 + (id.hashCode() and 0x7FFF)
        }

        private fun buildAlarmPendingIntent(
            context: Context,
            id: String,
            title: String,
            body: String
        ): PendingIntent {
            val intent = Intent(context, VisitReminderReceiver::class.java).apply {
                action = ACTION_FIRE_REMINDER
                putExtra(EXTRA_REMINDER_ID, id)
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_BODY, body)
            }
            return PendingIntent.getBroadcast(
                context,
                requestCodeFor(id),
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                if (manager.getNotificationChannel(CHANNEL_ID) == null) {
                    val lang = TimerForegroundService.currentLang
                    val name = when (lang) {
                        "el" -> "Υπενθυμίσεις Επίσκεψης Γιατρού"
                        "de" -> "Arzttermin-Erinnerungen"
                        "fr" -> "Rappels de rendez-vous médicaux"
                        "it" -> "Promemoria visite mediche"
                        "ru" -> "Напоминания о приёме врача"
                        "sr" -> "Podsetnici za preglede"
                        "es" -> "Recordatorios de citas médicas"
                        "pl" -> "Przypomnienia o wizytach"
                        "pt" -> "Lembretes de consultas"
                        "sv" -> "Påminnelser om läkarbesök"
                        "no" -> "Påminnelser om legetimer"
                        else -> "Doctor Visit Reminders"
                    }
                    val desc = when (lang) {
                        "el" -> "Ειδοποιήσεις πριν από προγραμματισμένες επισκέψεις στον παιδίατρο"
                        "de" -> "Benachrichtigungen vor anstehenden Kinderarztterminen"
                        "fr" -> "Notifications avant les rendez-vous chez le pédiatre"
                        "it" -> "Notifiche prima delle visite dal pediatra"
                        "ru" -> "Уведомления перед визитами к педиатру"
                        "sr" -> "Obaveštenja pre zakazanih pregleda kod pedijatra"
                        "es" -> "Notificaciones antes de las citas con el pediatra"
                        "pl" -> "Powiadomienia przed wizytami u pediatry"
                        "pt" -> "Notificações antes das consultas pediátricas"
                        "sv" -> "Aviseringar före bokade besök hos BVC eller läkare"
                        "no" -> "Varsler før planlagte legetimer"
                        else -> "Notifications before upcoming pediatrician appointments"
                    }
                    val channel = NotificationChannel(
                        CHANNEL_ID,
                        name,
                        NotificationManager.IMPORTANCE_HIGH
                    ).apply {
                        description = desc
                        lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                        enableVibration(true)
                        setShowBadge(true)
                    }
                    manager.createNotificationChannel(channel)
                }
            }
        }

        fun syncAllReminders(context: Context, remindersArrayJson: String) {
            val appCtx = context.applicationContext
            val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val prevObj = try {
                JSONObject(prefs.getString(KEY_MAP, "{}") ?: "{}")
            } catch (_: Exception) {
                JSONObject()
            }

            val incoming = try {
                JSONArray(remindersArrayJson)
            } catch (_: Exception) {
                JSONArray()
            }

            val now = System.currentTimeMillis()
            val nextObj = JSONObject()
            val keptIds = HashSet<String>()

            for (i in 0 until incoming.length()) {
                val item = incoming.optJSONObject(i) ?: continue
                val id = item.optString("id", "").trim()
                val triggerAtMs = item.optLong("triggerAtMs", 0L)
                val title = item.optString("title", "").trim()
                val body = item.optString("body", "").trim()
                if (id.isEmpty() || triggerAtMs <= now || title.isEmpty()) continue

                keptIds.add(id)
                val saved = JSONObject().apply {
                    put("id", id)
                    put("triggerAtMs", triggerAtMs)
                    put("title", title)
                    put("body", body)
                }
                nextObj.put(id, saved)
                scheduleAlarm(appCtx, id, title, body, triggerAtMs)
            }

            // Cancel any previously scheduled alarms that are no longer active
            val prevKeys = prevObj.keys()
            while (prevKeys.hasNext()) {
                val oldId = prevKeys.next()
                if (!keptIds.contains(oldId)) {
                    cancelAlarm(appCtx, oldId)
                }
            }

            prefs.edit().putString(KEY_MAP, nextObj.toString()).apply()
        }

        fun rescheduleAllFromPrefs(context: Context) {
            val appCtx = context.applicationContext
            val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val stored = try {
                JSONObject(prefs.getString(KEY_MAP, "{}") ?: "{}")
            } catch (_: Exception) {
                JSONObject()
            }
            val now = System.currentTimeMillis()
            val cleaned = JSONObject()
            val keys = stored.keys()
            while (keys.hasNext()) {
                val id = keys.next()
                val item = stored.optJSONObject(id) ?: continue
                val triggerAtMs = item.optLong("triggerAtMs", 0L)
                val title = item.optString("title", "")
                val body = item.optString("body", "")
                if (triggerAtMs > now && title.isNotEmpty()) {
                    cleaned.put(id, item)
                    scheduleAlarm(appCtx, id, title, body, triggerAtMs)
                }
            }
            prefs.edit().putString(KEY_MAP, cleaned.toString()).apply()
        }

        private fun scheduleAlarm(
            context: Context,
            id: String,
            title: String,
            body: String,
            triggerAtMs: Long
        ) {
            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val pending = buildAlarmPendingIntent(context, id, title, body)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    if (alarmManager.canScheduleExactAlarms()) {
                        alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pending)
                    } else {
                        alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pending)
                    }
                } else {
                    alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pending)
                }
            } catch (_: SecurityException) {
                try {
                    alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pending)
                } catch (_: Exception) {
                }
            } catch (_: Exception) {
            }
        }

        private fun cancelAlarm(context: Context, id: String) {
            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val pending = buildAlarmPendingIntent(context, id, "", "")
            try {
                alarmManager.cancel(pending)
                pending.cancel()
            } catch (_: Exception) {
            }
        }
    }

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            rescheduleAllFromPrefs(context)
            return
        }

        if (action != ACTION_FIRE_REMINDER) return

        val id = intent.getStringExtra(EXTRA_REMINDER_ID) ?: "visit"
        val title = intent.getStringExtra(EXTRA_TITLE)?.takeIf { it.isNotBlank() }
            ?: "Υπενθύμιση Επίσκεψης Γιατρού"
        val body = intent.getStringExtra(EXTRA_BODY) ?: ""

        // Clean up fired reminder from stored map
        try {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val stored = JSONObject(prefs.getString(KEY_MAP, "{}") ?: "{}")
            if (stored.has(id)) {
                stored.remove(id)
                prefs.edit().putString(KEY_MAP, stored.toString()).apply()
            }
        } catch (_: Exception) {
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }

        ensureChannel(context)

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
            putExtra(EXTRA_OPEN_TAB, "health")
        }
        val openPending = PendingIntent.getActivity(
            context,
            requestCodeFor(id),
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notif = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_timer_notif)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setAutoCancel(true)
            .setContentIntent(openPending)
            .build()

        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        manager?.notify(requestCodeFor(id), notif)
    }
}
