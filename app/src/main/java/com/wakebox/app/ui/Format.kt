package com.wakebox.app.ui

import com.wakebox.app.model.AlarmAudioMode
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

fun formatAlarmTime(hour: Int, minute: Int, use24Hour: Boolean): String {
    val pattern = if (use24Hour) "HH:mm" else "h:mm a"
    return LocalTime.of(hour, minute).format(DateTimeFormatter.ofPattern(pattern, Locale.US))
}

private val WEEKDAYS = setOf(
    DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY
)
private val WEEKEND = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)

fun daysSummary(days: Set<DayOfWeek>): String = when {
    days.isEmpty() -> "One-shot"
    days.size == 7 -> "Every day"
    days == WEEKDAYS -> "Weekdays"
    days == WEEKEND -> "Weekends"
    else -> DayOfWeek.entries.filter { it in days }
        .joinToString(", ") { it.getDisplayName(TextStyle.SHORT, Locale.US) }
}

/** Countdown readout: `1:59:07` or `4:05`. */
fun formatCountdown(totalSeconds: Long): String {
    val s = totalSeconds.coerceAtLeast(0L)
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, sec)
    else String.format(Locale.US, "%d:%02d", m, sec)
}

/** Human duration: `2h`, `1h 30m`, `45m`. */
fun formatDuration(totalSeconds: Long): String {
    val totalMinutes = (totalSeconds + 59) / 60
    val h = totalMinutes / 60
    val m = totalMinutes % 60
    return when {
        h > 0 && m > 0 -> "${h}h ${m}m"
        h > 0 -> "${h}h"
        else -> "${m}m"
    }
}

fun AlarmAudioMode.shortLabel(): String = when (this) {
    AlarmAudioMode.HA_REMOTE_WITH_FALLBACK -> "HA speaker + fallback"
    AlarmAudioMode.PHONE_LOCAL -> "Phone"
    AlarmAudioMode.SILENT_VIBRATE_ONLY -> "Vibrate"
}

fun AlarmAudioMode.description(): String = when (this) {
    AlarmAudioMode.HA_REMOTE_WITH_FALLBACK -> "Phone stays quiet. Rings if Home Assistant fails or Wi-Fi is down."
    AlarmAudioMode.PHONE_LOCAL -> "Rings on this phone right away. Can still notify Home Assistant."
    AlarmAudioMode.SILENT_VIBRATE_ONLY -> "Vibrates only. Can still notify Home Assistant."
}
