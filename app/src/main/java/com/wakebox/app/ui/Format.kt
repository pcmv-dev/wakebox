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
