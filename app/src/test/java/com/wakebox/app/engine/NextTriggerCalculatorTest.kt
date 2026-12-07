package com.wakebox.app.engine

import com.wakebox.app.model.Alarm
import com.wakebox.app.model.TimerStatus
import com.wakebox.app.model.WakeTimer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.ZoneId
import java.time.ZonedDateTime

class NextTriggerCalculatorTest {

    private val zone = ZoneId.of("America/Chicago")

    @Test
    fun `one-shot alarm rolls to tomorrow if time already passed`() {
        val now = ZonedDateTime.of(2026, 12, 3, 6, 0, 0, 0, zone)
        val alarm = Alarm(id = "a1", hour = 5, minute = 30, daysOfWeek = emptySet())

        val next = NextTriggerCalculator.nextTriggerFor(alarm, now)
        assertEquals(ZonedDateTime.of(2026, 12, 4, 5, 30, 0, 0, zone), next)
    }

    @Test
    fun `one-shot alarm fires today if still in future`() {
        val now = ZonedDateTime.of(2026, 12, 3, 5, 0, 0, 0, zone)
        val alarm = Alarm(id = "a1", hour = 5, minute = 30, daysOfWeek = emptySet())

        val next = NextTriggerCalculator.nextTriggerFor(alarm, now)
        assertEquals(ZonedDateTime.of(2026, 12, 3, 5, 30, 0, 0, zone), next)
    }

    @Test
    fun `repeating weekday alarm skips weekend`() {
        // 2026-12-04 is Friday; at 06:00 next Mon-Fri alarm is Monday 2026-12-07.
        val now = ZonedDateTime.of(2026, 12, 4, 6, 0, 0, 0, zone)
        val workDays = setOf(
            DayOfWeek.MONDAY,
            DayOfWeek.TUESDAY,
            DayOfWeek.WEDNESDAY,
            DayOfWeek.THURSDAY,
            DayOfWeek.FRIDAY
        )
        val alarm = Alarm(id = "work", hour = 5, minute = 30, daysOfWeek = workDays)

        val next = NextTriggerCalculator.nextTriggerFor(alarm, now)
        assertEquals(ZonedDateTime.of(2026, 12, 7, 5, 30, 0, 0, zone), next)
    }

    @Test
    fun `computeNextAlarms tracks soonest alarm and exposed HA sensors including disabled`() {
        val now = ZonedDateTime.of(2026, 12, 3, 14, 0, 0, 0, zone)
        val nap = Alarm(id = "nap", hour = 15, minute = 0, label = "Power Nap", haEnabled = false, enabled = true)
        val work = Alarm(id = "work", hour = 5, minute = 30, label = "Work", haEnabled = true, enabled = true)
        val laundry = Alarm(id = "laundry", hour = 16, minute = 0, label = "Laundry", haEnabled = true, enabled = false)

        val summary = NextTriggerCalculator.computeNextAlarms(listOf(nap, work, laundry), now)

        assertEquals(ZonedDateTime.of(2026, 12, 3, 15, 0, 0, 0, zone), summary.nextAlarm)
        assertEquals("nap", summary.nextAlarmEntity?.id)
        assertEquals(2, summary.exposedAlarms.size)

        val workExposed = summary.exposedAlarms.first { it.slug == "work" }
        assertEquals(ZonedDateTime.of(2026, 12, 4, 5, 30, 0, 0, zone), workExposed.nextTrigger)
        assertTrue(workExposed.enabled)

        val laundryExposed = summary.exposedAlarms.first { it.slug == "laundry" }
        assertNull(laundryExposed.nextTrigger)
        assertEquals(false, laundryExposed.enabled)
    }

    @Test
    fun `sensorSlugFor and validateExposedSensor enforce non-empty unique slugs and max cap`() {
        assertEquals("morning_shift", Alarm.sensorSlugFor("  Morning Shift! "))
        assertNull(Alarm.sensorSlugFor("!!!"))

        val existing = (1..5).map { idx ->
            Alarm(id = "a$idx", hour = 5 + idx, minute = 0, label = "Slot $idx", haEnabled = true)
        }
        val extra = Alarm(id = "a6", hour = 12, minute = 0, label = "Extra", haEnabled = true)
        assertNotNull(NextTriggerCalculator.validateExposedSensor(extra, existing))

        // Duplicate label is rejected even when haEnabled is false.
        val duplicate = Alarm(id = "dup", hour = 8, minute = 0, label = "Slot 1!", haEnabled = false)
        assertNotNull(NextTriggerCalculator.validateExposedSensor(duplicate, existing.take(2)))

        val symbolOnly = Alarm(id = "sym", hour = 8, minute = 0, label = "***", haEnabled = false)
        assertNotNull(NextTriggerCalculator.validateExposedSensor(symbolOnly, emptyList()))

        val validEdit = existing.first().copy(label = "Slot 1 Renamed")
        assertNull(NextTriggerCalculator.validateExposedSensor(validEdit, existing))
    }

    @Test
    fun `disabled alarm returns null trigger`() {
        val now = ZonedDateTime.of(2026, 12, 3, 5, 0, 0, 0, zone)
        val alarm = Alarm(id = "a1", hour = 5, minute = 30, enabled = false)

        assertNull(NextTriggerCalculator.nextTriggerFor(alarm, now))
    }

    @Test
    fun `resolveExposedTimerSensors and validateExposedTimerSensor track status and enforce max 5`() {
        val now = ZonedDateTime.of(2026, 12, 3, 14, 0, 0, 0, zone)
        val running = WakeTimer(
            id = "timer_nap",
            label = "Nap Time",
            durationSeconds = 7200L,
            endsAt = now.plusMinutes(90),
            exposeHaSensor = true
        )
        val paused = WakeTimer(
            id = "timer_tea",
            label = "Tea",
            durationSeconds = 300L,
            pausedRemainingSeconds = 120L,
            exposeHaSensor = true
        )
        val idle = WakeTimer(
            id = "timer_wash",
            label = "Wash",
            durationSeconds = 1800L,
            exposeHaSensor = true
        )

        val exposed = NextTriggerCalculator.resolveExposedTimerSensors(listOf(running, paused, idle), now)
        assertEquals(3, exposed.size)

        val napExposed = exposed.first { it.slug == "nap_time" }
        assertEquals(TimerStatus.RUNNING, napExposed.status)
        assertEquals(5400L, napExposed.remainingSeconds)
        assertEquals(now.plusMinutes(90), napExposed.endsAt)

        val teaExposed = exposed.first { it.slug == "tea" }
        assertEquals(TimerStatus.PAUSED, teaExposed.status)
        assertEquals(120L, teaExposed.remainingSeconds)
        assertNull(teaExposed.endsAt)

        val washExposed = exposed.first { it.slug == "wash" }
        assertEquals(TimerStatus.IDLE, washExposed.status)
        assertNull(washExposed.remainingSeconds)
        assertNull(washExposed.endsAt)

        val five = (1..5).map { idx ->
            WakeTimer(id = "timer_$idx", label = "Slot $idx", haEnabled = true)
        }
        assertNotNull(
            NextTriggerCalculator.validateExposedTimerSensor(
                WakeTimer(id = "timer_6", label = "Extra", haEnabled = true),
                five
            )
        )
        assertNotNull(
            NextTriggerCalculator.validateExposedTimerSensor(
                WakeTimer(id = "timer_dup", label = "Slot 1!", haEnabled = false),
                five.take(2)
            )
        )
        assertNotNull(
            NextTriggerCalculator.validateExposedTimerSensor(
                WakeTimer(id = "timer_sym", label = "!!!", haEnabled = false),
                emptyList()
            )
        )
        assertNull(
            NextTriggerCalculator.validateExposedTimerSensor(
                five.first().copy(label = "Slot 1 Renamed"),
                five
            )
        )
    }

    @Test
    fun `skip next advances repeating alarm to following occurrence`() {
        // 2026-12-03 is Thursday; Mon-Fri alarm normally fires Friday 2026-12-04 05:30.
        val now = ZonedDateTime.of(2026, 12, 3, 20, 0, 0, 0, zone)
        val friday = ZonedDateTime.of(2026, 12, 4, 5, 30, 0, 0, zone)
        val monday = ZonedDateTime.of(2026, 12, 7, 5, 30, 0, 0, zone)
        val workDays = setOf(
            DayOfWeek.MONDAY,
            DayOfWeek.TUESDAY,
            DayOfWeek.WEDNESDAY,
            DayOfWeek.THURSDAY,
            DayOfWeek.FRIDAY
        )
        val alarm = Alarm(
            id = "work",
            hour = 5,
            minute = 30,
            daysOfWeek = workDays,
            skippedTriggerEpochMillis = friday.toInstant().toEpochMilli()
        )
        assertTrue(NextTriggerCalculator.isNextSkipped(alarm, now))
        assertEquals(monday, NextTriggerCalculator.nextTriggerFor(alarm, now))
    }
}
