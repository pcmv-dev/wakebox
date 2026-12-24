package com.wakebox.app.ui

import com.wakebox.app.model.ActiveRingingSession
import com.wakebox.app.model.AlarmAudioMode
import com.wakebox.app.model.AudioSource
import com.wakebox.app.model.PermissionSnapshot
import com.wakebox.app.model.RingKind
import com.wakebox.app.model.RingState
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZonedDateTime

class MessagesTest {

    private val now = ZonedDateTime.parse("2026-12-04T22:00:30-06:00[America/Chicago]")

    @Test
    fun `time until the alarm rounds up to minutes`() {
        fun until(seconds: Long) = formatTimeUntil(now, now.plusSeconds(seconds))
        assertEquals("less than a minute", until(59))
        assertEquals("1 min", until(60))
        assertEquals("2 min", until(61))
        assertEquals("1 h", until(3_599))
        assertEquals("7 h 12 min", until(7 * 3600 + 11 * 60 + 30))
        assertEquals("2 d 3 h", until(51 * 3600))
        assertEquals("1 d", until(24 * 3600))
    }

    private fun session(
        state: RingState,
        source: AudioSource,
        note: String?,
        mode: AlarmAudioMode = AlarmAudioMode.HA_REMOTE_WITH_FALLBACK
    ) = ActiveRingingSession(
        kind = RingKind.ALARM, alarmId = "a", alarmLabel = "Work", haEnabled = true, audioMode = mode,
        ringtoneUri = null, eventId = "e", ringState = state, audioSource = source, scheduledAt = now,
        firedAt = now, snoozeMinutes = 9, escalationMinutes = 3, snoozeCount = 0, handshakeNote = note
    )

    @Test
    fun `normal ringing shows a single line`() {
        val phone = session(RingState.RINGING, AudioSource.PHONE_LOCAL, "Playing on phone", AlarmAudioMode.PHONE_LOCAL)
        assertEquals(RingingStatus("Playing on this phone"), ringingStatus(phone))
        val speaker = session(RingState.RINGING, AudioSource.HA_REMOTE, "HA playing remotely (ok)")
        assertEquals(RingingStatus("Playing on Home Assistant speaker"), ringingStatus(speaker))
    }

    @Test
    fun `fallback and late rings explain why, as a warning`() {
        val timedOut = session(RingState.FALLBACK_RINGING, AudioSource.PHONE_LOCAL, "Local fallback active (ack_timeout)")
        assertEquals(
            RingingStatus("Phone fallback is ringing", "Home Assistant did not answer", warning = true),
            ringingStatus(timedOut)
        )
        val late = session(
            RingState.FALLBACK_RINGING, AudioSource.PHONE_LOCAL, "Late wake (>2 min): playing locally",
            AlarmAudioMode.PHONE_LOCAL
        )
        assertEquals(
            RingingStatus("Playing on this phone", "Ringing more than 2 minutes late", warning = true),
            ringingStatus(late)
        )
    }

    @Test
    fun `missing permissions are listed most serious first`() {
        val none = PermissionSnapshot(exactAlarm = false, fullScreenIntent = false, notifications = false, batteryOptExempt = false)
        assertEquals(HealthCheck.entries.toList(), healthIssues(none).map { it.check })
        val all = PermissionSnapshot(exactAlarm = true, fullScreenIntent = true, notifications = true, batteryOptExempt = true)
        assertEquals(emptyList<HealthIssue>(), healthIssues(all))
    }
}
