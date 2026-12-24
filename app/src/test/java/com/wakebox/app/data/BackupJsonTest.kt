package com.wakebox.app.data

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupJsonTest {

    private fun backup(alarms: String = "[]", timers: String = "[]", version: Int = 1) =
        """{"format_version": $version, "settings": {}, "alarms": $alarms, "timers": $timers}"""

    private fun decode(json: String) = BackupJson.decodeBackup(json, "phone")

    private fun alarm(id: String = "a", hour: Int = 7, minute: Int = 0) =
        """{"id": "$id", "hour": $hour, "minute": $minute}"""

    @Test
    fun `valid backup with no alarms is accepted`() {
        assertTrue(decode(backup()).isSuccess)
    }

    @Test
    fun `missing or mistyped alarm and timer lists are rejected`() {
        assertTrue(decode("""{"settings": {}, "timers": []}""").isFailure)
        assertTrue(decode("""{"settings": {}, "alarms": []}""").isFailure)
        assertTrue(decode(backup(alarms = "{}")).isFailure)
    }

    @Test
    fun `out of range alarm times are rejected`() {
        for ((hour, minute) in listOf(24 to 0, 25 to 0, -1 to 0, 7 to 60, 7 to -1)) {
            val res = decode(backup("[${alarm(hour = hour, minute = minute)}]"))
            assertTrue("$hour:$minute", res.isFailure)
        }
        assertTrue(decode(backup("[${alarm(hour = 23, minute = 59)}]")).isSuccess)
    }

    @Test
    fun `repeated or blank ids and newer formats are rejected`() {
        assertTrue(decode(backup("[${alarm()}, ${alarm()}]")).isFailure)
        assertTrue(decode(backup("[${alarm(id = "")}]")).isFailure)
        assertTrue(decode(backup(timers = """[{"id": "t"}, {"id": "t"}]""")).isFailure)
        assertTrue(decode(backup(version = 2)).isFailure)
    }

    @Test
    fun `extreme durations are clamped`() {
        val res = decode(
            backup(
                alarms = """[{"id": "a", "hour": 7, "minute": 0, "snoozeMinutes": -5, "escalationMinutes": 999}]""",
                timers = """[{"id": "t", "durationSeconds": 9223372036854775807}]"""
            )
        ).getOrThrow()
        assertEquals(1, res.alarms.single().snoozeMinutes)
        assertEquals(30, res.alarms.single().escalationMinutes)
        assertEquals(86_340L, res.timers.single().durationSeconds)
    }

    @Test
    fun `already stored bad alarms load switched off without losing the others`() {
        val stored = JSONArray("[${alarm("bad", hour = 25)}, ${alarm("good")}, ${alarm("good")}]")
        val alarms = BackupJson.decodeAlarmsArray(stored)
        assertEquals(listOf("bad", "good"), alarms.map { it.id })
        assertFalse(alarms[0].enabled)
        assertEquals(23, alarms[0].hour)
        assertTrue(alarms[1].enabled)
    }
}
