package com.wakebox.app.engine

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.wakebox.app.model.Alarm
import com.wakebox.app.model.RuntimeAlarmState
import com.wakebox.app.service.AlarmReceiver
import com.wakebox.app.ui.MainActivity
import java.time.ZonedDateTime

interface AlarmScheduler {
    fun scheduleAlarm(alarm: Alarm, triggerAt: ZonedDateTime)
    fun cancelAlarm(alarmId: String)
    fun scheduleSnooze(alarmId: String, triggerAt: ZonedDateTime)
    fun cancelSnooze()
    fun rescheduleAll(alarms: List<Alarm>, runtimeState: RuntimeAlarmState, now: ZonedDateTime): Int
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
        val pending = PendingIntent.getBroadcast(
            context,
            requestCodeFor(alarmId),
            Intent(context, AlarmReceiver::class.java),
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
        val pending = PendingIntent.getBroadcast(
            context,
            SNOOZE_REQUEST_CODE,
            Intent(context, AlarmReceiver::class.java),
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )
        if (pending != null) {
            alarmManager.cancel(pending)
            pending.cancel()
        }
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

        val snoozeId = runtimeState.snoozeAlarmId
        val snoozeUntil = runtimeState.snoozeUntil
        if (snoozeId != null && snoozeUntil != null && snoozeUntil.isAfter(now)) {
            scheduleSnooze(snoozeId, snoozeUntil)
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
        alarmManager.setAlarmClock(info, fireIntent)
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
    }
}
