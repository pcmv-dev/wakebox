package com.wakebox.app.engine

import com.wakebox.app.model.Alarm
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
        val nap = Alarm(id = "nap", hour = 15, minute = 0, label = "Power Nap", haEnabled = false, exposeHaSensor = false, enabled = true)
        val work = Alarm(id = "work", hour = 5, minute = 30, label = "Work", haEnabled = true, exposeHaSensor = true, enabled = true)
        val laundry = Alarm(id = "laundry", hour = 16, minute = 0, label = "Laundry", haEnabled = false, exposeHaSensor = true, enabled = false)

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
            Alarm(id = "a$idx", hour = 5 + idx, minute = 0, label = "Slot $idx", exposeHaSensor = true)
        }
        val extra = Alarm(id = "a6", hour = 12, minute = 0, label = "Extra", exposeHaSensor = true)
        assertNotNull(NextTriggerCalculator.validateExposedSensor(extra, existing))

        val duplicate = Alarm(id = "dup", hour = 8, minute = 0, label = "Slot 1!", exposeHaSensor = true)
        assertNotNull(NextTriggerCalculator.validateExposedSensor(duplicate, existing.take(2)))

        val symbolOnly = Alarm(id = "sym", hour = 8, minute = 0, label = "***", exposeHaSensor = true)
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
}
