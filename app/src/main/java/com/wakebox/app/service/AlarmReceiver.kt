package com.wakebox.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.wakebox.app.R
import com.wakebox.app.ui.MainActivity

class AlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_ALARM_FIRED) return
        val alarmId = intent.getStringExtra(EXTRA_ALARM_ID) ?: return
        val isSnooze = intent.getBooleanExtra(EXTRA_IS_SNOOZE, false)
        val scheduledAtMillis = intent.getLongExtra(EXTRA_SCHEDULED_AT_MILLIS, System.currentTimeMillis())

        // Acquire CPU wake lock before handing off to the foreground service.
        WakeLockHolder.acquire(context)

        val serviceIntent = Intent(context, AlarmForegroundService::class.java).apply {
            action = AlarmForegroundService.ACTION_START_ALARM
            putExtra(EXTRA_ALARM_ID, alarmId)
            putExtra(EXTRA_IS_SNOOZE, isSnooze)
            putExtra(EXTRA_SCHEDULED_AT_MILLIS, scheduledAtMillis)
        }
        try {
            ContextCompat.startForegroundService(context, serviceIntent)
        } catch (e: IllegalStateException) {
            // Android 12+ can refuse this after an inexact alarm (exact permission revoked).
            Log.e(TAG, "Could not start the alarm service", e)
            postFallbackAlarm(context)
            WakeLockHolder.release()
        }
    }

    /** Last resort: a notification that loops the system alarm sound until the user opens it. */
    private fun postFallbackAlarm(context: Context) {
        runCatching {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(FALLBACK_CHANNEL_ID, "WakeBox Backup Alarm", NotificationManager.IMPORTANCE_HIGH)
            channel.setSound(
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build()
            )
            channel.enableVibration(true)
            nm.createNotificationChannel(channel)

            val open = PendingIntent.getActivity(
                context,
                FALLBACK_NOTIF_ID,
                Intent(context, MainActivity::class.java).apply { flags = Intent.FLAG_ACTIVITY_NEW_TASK },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notification = NotificationCompat.Builder(context, FALLBACK_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_alarm_notif)
                .setContentTitle("WakeBox alarm")
                .setContentText("Your alarm is due. Allow exact alarms in WakeBox Health.")
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
            notification.flags = notification.flags or Notification.FLAG_INSISTENT
            nm.notify(FALLBACK_NOTIF_ID, notification)
        }.onFailure { Log.e(TAG, "Could not post the backup alarm", it) }
    }

    companion object {
        private const val TAG = "WakeBoxAlarmReceiver"
        private const val FALLBACK_CHANNEL_ID = "wakebox_alarm_backup"
        private const val FALLBACK_NOTIF_ID = 4203
        const val ACTION_ALARM_FIRED = "com.wakebox.app.ACTION_ALARM_FIRED"
        const val EXTRA_ALARM_ID = "extra_alarm_id"
        const val EXTRA_IS_SNOOZE = "extra_is_snooze"
        const val EXTRA_SCHEDULED_AT_MILLIS = "extra_scheduled_at_millis"
    }
}
