package com.wakebox.app.ui

import com.wakebox.app.model.ActiveRingingSession
import com.wakebox.app.model.AlarmAudioMode
import com.wakebox.app.model.AudioSource
import com.wakebox.app.model.PermissionSnapshot
import com.wakebox.app.model.RingState
import java.time.Duration
import java.time.ZonedDateTime

/** "7 h 12 min", rounded up to whole minutes. */
fun formatTimeUntil(now: ZonedDateTime, trigger: ZonedDateTime): String {
    val seconds = Duration.between(now, trigger).seconds
    if (seconds < 60L) return "less than a minute"
    val minutes = (seconds + 59L) / 60L
    val days = minutes / (24 * 60)
    val hours = minutes % (24 * 60) / 60
    val mins = minutes % 60
    return when {
        days > 0 -> if (hours > 0) "$days d $hours h" else "$days d"
        hours > 0 -> if (mins > 0) "$hours h $mins min" else "$hours h"
        else -> "$mins min"
    }
}

/** What the ringing screen says: one line for where the sound is, a second only if there is more to know. */
data class RingingStatus(val title: String, val detail: String? = null, val warning: Boolean = false)

fun ringingStatus(session: ActiveRingingSession?): RingingStatus {
    if (session == null) return RingingStatus("WakeBox")
    val fellBack = session.ringState == RingState.FALLBACK_RINGING
    val title = when {
        session.audioSource == AudioSource.BOTH -> "Playing on Home Assistant speaker and this phone"
        session.audioSource == AudioSource.HA_REMOTE -> "Playing on Home Assistant speaker"
        session.audioSource == AudioSource.PHONE_LOCAL ->
            if (fellBack && session.audioMode == AlarmAudioMode.HA_REMOTE_WITH_FALLBACK) "Phone fallback is ringing"
            else "Playing on this phone"
        session.audioMode == AlarmAudioMode.SILENT_VIBRATE_ONLY -> "Vibrating"
        else -> "Waiting for Home Assistant…"
    }
    val note = session.handshakeNote.orEmpty()
    return when {
        note == "Local audio silenced" -> RingingStatus(title, "Phone sound silenced")
        session.ringState == RingState.ESCALATING -> RingingStatus(title, "Escalated to full volume", warning = true)
        fellBack -> RingingStatus(title, fallbackReason(note), warning = true)
        else -> RingingStatus(title)
    }
}

private fun fallbackReason(note: String): String? = when {
    note.startsWith("Late wake") -> "Ringing more than 2 minutes late"
    "nack_received" in note -> "Home Assistant could not play it"
    "ack_timeout" in note -> "Home Assistant did not answer"
    "broker_unreachable" in note -> "Could not reach the MQTT broker"
    "broker_not_configured" in note -> "No MQTT broker is set up"
    "off_wifi" in note -> "Phone is not on Wi-Fi"
    "ha_disabled_on_alarm" in note -> "Home Assistant is off for this alarm"
    else -> null
}

enum class HealthCheck { NOTIFICATIONS, EXACT_ALARMS, FULL_SCREEN, BATTERY }

/** A missing permission: what goes wrong, and what to do after tapping Fix. */
data class HealthIssue(val check: HealthCheck, val problem: String, val fix: String)

/** Most serious first. */
fun healthIssues(p: PermissionSnapshot): List<HealthIssue> = buildList {
    if (!p.notifications) add(
        HealthIssue(HealthCheck.NOTIFICATIONS, "Notifications are blocked, so a ringing alarm may not show.", "Tap Fix and allow notifications.")
    )
    if (!p.exactAlarm) add(
        HealthIssue(HealthCheck.EXACT_ALARMS, "Alarms can fire late.", "Tap Fix and turn on Alarms & reminders.")
    )
    if (!p.fullScreenIntent) add(
        HealthIssue(HealthCheck.FULL_SCREEN, "The alarm can't take over the lock screen.", "Tap Fix and allow full-screen notifications.")
    )
    if (!p.batteryOptExempt) add(
        HealthIssue(HealthCheck.BATTERY, "Your phone may delay alarms to save battery.", "Tap Fix and choose Allow.")
    )
}
