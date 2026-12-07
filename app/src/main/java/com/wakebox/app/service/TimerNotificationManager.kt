package com.wakebox.app.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.wakebox.app.R
import com.wakebox.app.model.TimerStatus
import com.wakebox.app.model.WakeTimer
import com.wakebox.app.ui.MainActivity
import com.wakebox.app.ui.formatCountdown
import java.time.ZonedDateTime

interface TimerNotifier {
    fun sync(timers: List<WakeTimer>)
}

object NoopTimerNotifier : TimerNotifier {
    override fun sync(timers: List<WakeTimer>) = Unit
}

/**
 * Shows an ongoing silent shade notification with a live countdown chronometer while any
 * timer is running or paused, with Pause/Resume, +5m, and Cancel actions.
 */
class AndroidTimerNotifier(private val context: Context) : TimerNotifier {

    override fun sync(timers: List<WakeTimer>) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val active = timers.filter { it.status != TimerStatus.IDLE }
        if (active.isEmpty()) {
            nm.cancel(NOTIF_ID)
            return
        }
        ensureChannel(nm)

        val primary = active
            .filter { it.status == TimerStatus.RUNNING }
            .minByOrNull { it.endsAt?.toInstant()?.toEpochMilli() ?: Long.MAX_VALUE }
            ?: active.first()

        val extraSuffix = if (active.size > 1) " (+${active.size - 1} more)" else ""
        val title = "${primary.label}$extraSuffix"

        val contentIntent = PendingIntent.getActivity(
            context,
            REQ_CONTENT,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_alarm_notif)
            .setContentTitle(title)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(contentIntent)

        if (primary.status == TimerStatus.RUNNING && primary.endsAt != null) {
            val endsAtMillis = primary.endsAt.toInstant().toEpochMilli()
            builder
                .setWhen(endsAtMillis)
                .setShowWhen(true)
                .setUsesChronometer(true)
                .setChronometerCountDown(true)
                .setContentText("Running")
                .addAction(0, "Pause", actionPi(TimerActionReceiver.ACTION_PAUSE, primary.id, REQ_PAUSE))
                .addAction(0, "+5m", actionPi(TimerActionReceiver.ACTION_ADD_5M, primary.id, REQ_ADD_5M))
                .addAction(0, "Cancel", actionPi(TimerActionReceiver.ACTION_CANCEL, primary.id, REQ_CANCEL))
        } else {
            val remaining = primary.remainingSeconds(ZonedDateTime.now())
            builder
                .setShowWhen(false)
                .setUsesChronometer(false)
                .setContentText("Paused · ${formatCountdown(remaining)}")
                .addAction(0, "Resume", actionPi(TimerActionReceiver.ACTION_RESUME, primary.id, REQ_RESUME))
                .addAction(0, "+5m", actionPi(TimerActionReceiver.ACTION_ADD_5M, primary.id, REQ_ADD_5M))
                .addAction(0, "Cancel", actionPi(TimerActionReceiver.ACTION_CANCEL, primary.id, REQ_CANCEL))
        }

        runCatching { nm.notify(NOTIF_ID, builder.build()) }
    }

    private fun actionPi(action: String, timerId: String, requestCode: Int): PendingIntent {
        val intent = Intent(context, TimerActionReceiver::class.java).apply {
            this.action = action
            putExtra(TimerActionReceiver.EXTRA_TIMER_ID, timerId)
        }
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun ensureChannel(nm: NotificationManager) {
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "WakeBox Active Timers",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Ongoing countdown notification while a timer is running or paused"
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
    }

    companion object {
        private const val CHANNEL_ID = "wakebox_timers_ongoing"
        private const val NOTIF_ID = 5101
        private const val REQ_CONTENT = 5100
        private const val REQ_PAUSE = 5102
        private const val REQ_RESUME = 5103
        private const val REQ_ADD_5M = 5104
        private const val REQ_CANCEL = 5105
    }
}
