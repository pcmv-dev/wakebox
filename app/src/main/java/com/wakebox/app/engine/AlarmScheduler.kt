package com.wakebox.app.engine

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.wakebox.app.model.Alarm
import com.wakebox.app.model.RuntimeAlarmState
import com.wakebox.app.model.WakeTimer
import com.wakebox.app.service.AlarmReceiver
import com.wakebox.app.ui.MainActivity
import java.time.Duration
import java.time.ZonedDateTime

interface AlarmScheduler {
    fun scheduleAlarm(alarm: Alarm, triggerAt: ZonedDateTime)
    fun cancelAlarm(alarmId: String)
    fun scheduleSnooze(alarmId: String, triggerAt: ZonedDateTime)
    fun cancelSnooze()
    fun rescheduleAll(alarms: List<Alarm>, runtimeState: RuntimeAlarmState, now: ZonedDateTime): Int

    fun scheduleTimer(timerId: String, triggerAt: ZonedDateTime) = Unit
    fun cancelTimer(timerId: String) = Unit

    /** Arms every running timer and cancels idle/paused ones. Returns the number armed. */
    fun rescheduleTimers(timers: List<WakeTimer>): Int {
        var count = 0
        for (timer in timers) {
            val endsAt = timer.endsAt
            if (endsAt != null) {
                scheduleTimer(timer.id, endsAt)
                count++
            } else {
                cancelTimer(timer.id)
            }
        }
        return count
    }
}

/**
 * Without the exact-alarm permission the exact APIs throw SecurityException. A late alarm is
 * better than a crash, so fall back to an inexact one.
 */
internal fun armExactOrInexact(canExact: Boolean, exact: () -> Unit, inexact: () -> Unit) {
    if (canExact) {
        try {
            exact()
            return
        } catch (_: SecurityException) {
            // Permission revoked between the check and the call.
        }
    }
    inexact()
}

/** How long after its time a missed snooze (phone switched off) still rings. */
internal val MISSED_SNOOZE_WINDOW: Duration = Duration.ofHours(1)

/**
 * The snooze to (re)arm, if any. One that recently expired keeps its original time: AlarmManager
 * fires a past time immediately, and the ring is then handled as a late wake.
 */
internal fun snoozeToArm(state: RuntimeAlarmState, now: ZonedDateTime): Pair<String, ZonedDateTime>? {
    val id = state.snoozeAlarmId ?: return null
    val until = state.snoozeUntil ?: return null
    return if (until.isAfter(now.minus(MISSED_SNOOZE_WINDOW))) id to until else null
}

class AndroidAlarmScheduler(private val context: Context) : AlarmScheduler {

    private val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    override fun scheduleAlarm(alarm: Alarm, triggerAt: ZonedDateTime) {
        val triggerMillis = triggerAt.toInstant().toEpochMilli()
        val fireIntent = buildFirePendingIntent(
            requestCode = requestCodeFor(alarm.id),
            alarmId = alarm.id,
            isSnooze = false,
            scheduledAtMillis = triggerMillis
        )
        scheduleExactClock(triggerMillis, fireIntent)
    }

    override fun cancelAlarm(alarmId: String) {
        cancelFireIntent(requestCodeFor(alarmId))
    }

    override fun scheduleTimer(timerId: String, triggerAt: ZonedDateTime) {
        val triggerMillis = triggerAt.toInstant().toEpochMilli()
        val fireIntent = buildFirePendingIntent(
            requestCode = timerRequestCodeFor(timerId),
            alarmId = timerId,
            isSnooze = false,
            scheduledAtMillis = triggerMillis
        )
        // Timers deliberately avoid setAlarmClock() so they never show up as the system
        // "next alarm" (which other apps, e.g. the HA Companion next_alarm sensor, read).
        // setExactAndAllowWhileIdle still fires on time in Doze for exact-alarm apps.
        armExactOrInexact(
            canExact = canScheduleExact(),
            exact = { alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMillis, fireIntent) },
            inexact = { alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMillis, fireIntent) }
        )
    }

    override fun cancelTimer(timerId: String) {
        cancelFireIntent(timerRequestCodeFor(timerId))
    }

    private fun canScheduleExact(): Boolean =
        android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()

    /**
     * PendingIntent lookup matches on Intent.filterEquals (which includes the action), so the
     * lookup intent must carry the same action used when scheduling or nothing gets cancelled.
     */
    private fun cancelFireIntent(requestCode: Int) {
        val pending = PendingIntent.getBroadcast(
            context,
            requestCode,
            Intent(context, AlarmReceiver::class.java).apply { action = AlarmReceiver.ACTION_ALARM_FIRED },
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )
        if (pending != null) {
            alarmManager.cancel(pending)
            pending.cancel()
        }
    }

    override fun scheduleSnooze(alarmId: String, triggerAt: ZonedDateTime) {
        val triggerMillis = triggerAt.toInstant().toEpochMilli()
        val fireIntent = buildFirePendingIntent(
            requestCode = SNOOZE_REQUEST_CODE,
            alarmId = alarmId,
            isSnooze = true,
            scheduledAtMillis = triggerMillis
        )
        scheduleExactClock(triggerMillis, fireIntent)
    }

    override fun cancelSnooze() {
        cancelFireIntent(SNOOZE_REQUEST_CODE)
    }

    override fun rescheduleAll(
        alarms: List<Alarm>,
        runtimeState: RuntimeAlarmState,
        now: ZonedDateTime
    ): Int {
        var count = 0
        for (alarm in alarms) {
            if (!alarm.enabled) {
                cancelAlarm(alarm.id)
                continue
            }
            val next = NextTriggerCalculator.nextTriggerFor(alarm, now)
            if (next != null) {
                scheduleAlarm(alarm, next)
                count++
            } else {
                cancelAlarm(alarm.id)
            }
        }

        val snooze = snoozeToArm(runtimeState, now)
        if (snooze != null) {
            scheduleSnooze(snooze.first, snooze.second)
            count++
        } else {
            cancelSnooze()
        }
        return count
    }

    private fun scheduleExactClock(triggerMillis: Long, fireIntent: PendingIntent) {
        val showIntent = PendingIntent.getActivity(
            context,
            SHOW_INTENT_REQUEST_CODE,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val info = AlarmManager.AlarmClockInfo(triggerMillis, showIntent)
        armExactOrInexact(
            canExact = canScheduleExact(),
            exact = { alarmManager.setAlarmClock(info, fireIntent) },
            inexact = { alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMillis, fireIntent) }
        )
    }

    private fun buildFirePendingIntent(
        requestCode: Int,
        alarmId: String,
        isSnooze: Boolean,
        scheduledAtMillis: Long
    ): PendingIntent {
        val intent = Intent(context, AlarmReceiver::class.java).apply {
            action = AlarmReceiver.ACTION_ALARM_FIRED
            putExtra(AlarmReceiver.EXTRA_ALARM_ID, alarmId)
            putExtra(AlarmReceiver.EXTRA_IS_SNOOZE, isSnooze)
            putExtra(AlarmReceiver.EXTRA_SCHEDULED_AT_MILLIS, scheduledAtMillis)
        }
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    companion object {
        private const val SHOW_INTENT_REQUEST_CODE = 800_001
        private const val SNOOZE_REQUEST_CODE = 900_001

        fun requestCodeFor(alarmId: String): Int {
            val masked = alarmId.hashCode() and 0x0FFFFFFF
            return if (masked == 0) 1 else masked
        }

        /** Timers live in a separate request-code space (bit 28 set) so they never collide with alarms. */
        fun timerRequestCodeFor(timerId: String): Int =
            (timerId.hashCode() and 0x0FFFFFFF) or 0x10000000
    }
}
