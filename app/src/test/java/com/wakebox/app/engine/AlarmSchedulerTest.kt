package com.wakebox.app.engine

import com.wakebox.app.model.RuntimeAlarmState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.ZonedDateTime

class AlarmSchedulerTest {

    private fun arm(canExact: Boolean, revoked: Boolean = false): List<String> {
        val calls = mutableListOf<String>()
        armExactOrInexact(
            canExact = canExact,
            exact = {
                if (revoked) throw SecurityException("revoked")
                calls += "exact"
            },
            inexact = { calls += "inexact" }
        )
        return calls
    }

    private val now = ZonedDateTime.parse("2026-12-04T07:30:00-06:00[America/Chicago]")

    private fun snoozedUntil(until: ZonedDateTime) =
        snoozeToArm(RuntimeAlarmState(snoozeAlarmId = "work", snoozeUntil = until), now)

    @Test
    fun `pending and recently missed snoozes are armed at their original time`() {
        for (until in listOf(now.plusMinutes(5), now, now.minusMinutes(21), now.minusMinutes(59))) {
            assertEquals("work" to until, snoozedUntil(until))
        }
    }

    @Test
    fun `stale or absent snooze is not armed`() {
        assertNull(snoozedUntil(now.minusHours(1)))
        assertNull(snoozedUntil(now.minusDays(1)))
        assertNull(snoozeToArm(RuntimeAlarmState(), now))
    }

    @Test
    fun `uses exact alarm when allowed and inexact otherwise`() {
        assertEquals(listOf("exact"), arm(canExact = true))
        assertEquals(listOf("inexact"), arm(canExact = false))
        assertEquals(listOf("inexact"), arm(canExact = true, revoked = true))
    }
}
