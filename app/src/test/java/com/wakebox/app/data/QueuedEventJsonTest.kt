package com.wakebox.app.data

import com.wakebox.app.model.AlarmEventPayload
import com.wakebox.app.model.AlarmEventType
import com.wakebox.app.model.RingKind
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZonedDateTime

class QueuedEventJsonTest {

    @Test
    fun `queued event survives a round trip with and without optional fields`() {
        val now = ZonedDateTime.parse("2026-12-04T07:30:00-06:00[America/Chicago]")
        val full = AlarmEventPayload(
            eventType = AlarmEventType.SNOOZE, eventId = "e1", alarmId = "work", alarmLabel = "Work",
            haEnabled = true, scheduledAt = now, firedAt = now, snoozeUntil = now.plusMinutes(9),
            snoozeCount = 2, reason = "user_snooze", mediaUrl = "http://x/a.mp3", kind = RingKind.TIMER
        )
        val sparse = full.copy(scheduledAt = null, snoozeUntil = null, reason = null, mediaUrl = null)

        for (event in listOf(full, sparse)) {
            assertEquals(event, QueuedEventJson.decode(QueuedEventJson.encode(event)))
        }
    }
}
