package com.wakebox.app.engine

import com.wakebox.app.model.Alarm
import com.wakebox.app.model.ExposedAlarmSensor
import com.wakebox.app.model.ExposedTimerSensor
import com.wakebox.app.model.TimerStatus
import com.wakebox.app.model.WakeTimer
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime

data class NextAlarmSummary(
    val nextAlarm: ZonedDateTime?,
    val nextAlarmEntity: Alarm?,
    val exposedAlarms: List<ExposedAlarmSensor>
)

object NextTriggerCalculator {

    fun nextTriggerFor(alarm: Alarm, now: ZonedDateTime): ZonedDateTime? {
        if (!alarm.enabled) return null
        val alarmTime = LocalTime.of(alarm.hour, alarm.minute)
        val today = now.toLocalDate()

        if (alarm.daysOfWeek.isEmpty()) {
            val todayCandidate = ZonedDateTime.of(today, alarmTime, now.zone)
            return if (todayCandidate.isAfter(now)) {
                todayCandidate
            } else {
                ZonedDateTime.of(today.plusDays(1), alarmTime, now.zone)
            }
        }

        val skipMillis = alarm.skippedTriggerEpochMillis
        for (offset in 0L..14L) {
            val date: LocalDate = today.plusDays(offset)
            if (date.dayOfWeek in alarm.daysOfWeek) {
                val candidate = ZonedDateTime.of(date, alarmTime, now.zone)
                if (candidate.isAfter(now)) {
                    if (skipMillis != null && candidate.toInstant().toEpochMilli() == skipMillis) {
                        continue
                    }
                    return candidate
                }
            }
        }
        return null
    }

    fun isNextSkipped(alarm: Alarm, now: ZonedDateTime): Boolean {
        if (!alarm.enabled || alarm.daysOfWeek.isEmpty()) return false
        val skipMillis = alarm.skippedTriggerEpochMillis ?: return false
        return skipMillis > now.toInstant().toEpochMilli()
    }

    fun resolveExposedAlarmSensors(alarms: List<Alarm>, now: ZonedDateTime): List<ExposedAlarmSensor> {
        val seenSlugs = mutableSetOf<String>()
        val result = mutableListOf<ExposedAlarmSensor>()
        val sorted = alarms.sortedWith(compareBy({ it.hour }, { it.minute }, { it.id }))
        for (alarm in sorted) {
            if (!alarm.haEnabled) continue
            val slug = alarm.sensorSlug() ?: continue
            if (!seenSlugs.add(slug)) continue
            val days = DayOfWeek.entries
                .filter { it in alarm.daysOfWeek }
                .map { it.name.take(3).lowercase() }
            result += ExposedAlarmSensor(
                slug = slug,
                alarmId = alarm.id,
                label = alarm.label.trim(),
                enabled = alarm.enabled,
                haEnabled = alarm.haEnabled,
                audioMode = alarm.audioMode,
                days = days,
                nextTrigger = nextTriggerFor(alarm, now),
                hour = alarm.hour,
                minute = alarm.minute,
                skipped = isNextSkipped(alarm, now),
                snoozeMinutes = alarm.snoozeMinutes,
                escalationMinutes = alarm.escalationMinutes
            )
            if (result.size >= Alarm.MAX_EXPOSED_HA_SENSORS) break
        }
        return result
    }

    fun resolveExposedTimerSensors(timers: List<WakeTimer>, now: ZonedDateTime): List<ExposedTimerSensor> {
        val seenSlugs = mutableSetOf<String>()
        val result = mutableListOf<ExposedTimerSensor>()
        for (timer in timers.sortedBy { it.id }) {
            if (!timer.haEnabled) continue
            val slug = timer.sensorSlug() ?: continue
            if (!seenSlugs.add(slug)) continue
            val status = timer.status
            result += ExposedTimerSensor(
                slug = slug,
                timerId = timer.id,
                label = timer.label.trim(),
                status = status,
                durationSeconds = timer.durationSeconds,
                remainingSeconds = if (status == TimerStatus.IDLE) null else timer.remainingSeconds(now),
                haEnabled = timer.haEnabled,
                audioMode = timer.audioMode,
                endsAt = timer.endsAt
            )
            if (result.size >= WakeTimer.MAX_EXPOSED_HA_SENSORS) break
        }
        return result
    }

    fun validateExposedTimerSensor(candidate: WakeTimer, existingTimers: List<WakeTimer>): String? {
        val slug = candidate.sensorSlug()
            ?: return "Label must contain letters or numbers"
        val others = existingTimers.filter { it.id != candidate.id }
        if (others.any { it.sensorSlug() == slug }) {
            return "Another timer already uses this label"
        }
        if (candidate.haEnabled && others.count { it.haEnabled } >= WakeTimer.MAX_EXPOSED_HA_SENSORS) {
            return "Maximum of ${WakeTimer.MAX_EXPOSED_HA_SENSORS} Home Assistant timers reached"
        }
        return null
    }

    fun validateExposedSensor(candidate: Alarm, existingAlarms: List<Alarm>): String? {
        val slug = candidate.sensorSlug()
            ?: return "Label must contain letters or numbers"
        val others = existingAlarms.filter { it.id != candidate.id }
        if (others.any { it.sensorSlug() == slug }) {
            return "Another alarm already uses this label"
        }
        if (candidate.haEnabled && others.count { it.haEnabled } >= Alarm.MAX_EXPOSED_HA_SENSORS) {
            return "Maximum of ${Alarm.MAX_EXPOSED_HA_SENSORS} Home Assistant alarms reached"
        }
        return null
    }

    /**
     * Computes the overall soonest alarm and per-alarm exposed HA sensors.
     * Snooze state is intentionally excluded so snoozing never shifts base triggers.
     */
    fun computeNextAlarms(alarms: List<Alarm>, now: ZonedDateTime): NextAlarmSummary {
        var soonestAny: ZonedDateTime? = null
        var soonestAnyAlarm: Alarm? = null

        for (alarm in alarms) {
            val trigger = nextTriggerFor(alarm, now) ?: continue
            if (soonestAny == null || trigger.isBefore(soonestAny)) {
                soonestAny = trigger
                soonestAnyAlarm = alarm
            }
        }

        return NextAlarmSummary(
            nextAlarm = soonestAny,
            nextAlarmEntity = soonestAnyAlarm,
            exposedAlarms = resolveExposedAlarmSensors(alarms, now)
        )
    }
}
