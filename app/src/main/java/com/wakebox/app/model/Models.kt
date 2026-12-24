package com.wakebox.app.model

import java.time.DayOfWeek
import java.time.ZonedDateTime

enum class AlarmAudioMode(val wireName: String, val label: String) {
    HA_REMOTE_WITH_FALLBACK("ha_remote_fallback", "HA Speaker + Phone Fallback"),
    PHONE_LOCAL("phone_local", "Phone Audio"),
    SILENT_VIBRATE_ONLY("silent_vibrate", "Silent / Vibrate");

    companion object {
        fun fromWire(value: String?): AlarmAudioMode = when (value) {
            "ha_remote_fallback", "ha_first_fallback" -> HA_REMOTE_WITH_FALLBACK
            "phone_local" -> PHONE_LOCAL
            "silent_vibrate" -> SILENT_VIBRATE_ONLY
            else -> HA_REMOTE_WITH_FALLBACK
        }
    }
}

data class Alarm(
    val id: String,
    val hour: Int,
    val minute: Int,
    val label: String = "Alarm",
    val enabled: Boolean = true,
    val daysOfWeek: Set<DayOfWeek> = emptySet(),
    val haEnabled: Boolean = true,
    val exposeHaSensor: Boolean = haEnabled,
    val audioMode: AlarmAudioMode = if (haEnabled) AlarmAudioMode.HA_REMOTE_WITH_FALLBACK else AlarmAudioMode.PHONE_LOCAL,
    val ringtoneUri: String? = null,
    val ringtoneTitle: String = "Default Alarm",
    val snoozeMinutes: Int = 9,
    val escalationMinutes: Int = 3,
    val skippedTriggerEpochMillis: Long? = null
) {
    fun sensorSlug(): String? = sensorSlugFor(label)

    companion object {
        const val MAX_EXPOSED_HA_SENSORS = 5
        const val MAX_SENSOR_SLUG_LENGTH = 32

        fun sensorSlugFor(label: String): String? =
            label.trim()
                .lowercase()
                .replace(Regex("[^a-z0-9]+"), "_")
                .trim('_')
                .take(MAX_SENSOR_SLUG_LENGTH)
                .trim('_')
                .ifEmpty { null }
    }
}

enum class TimerStatus(val wireName: String) {
    IDLE("idle"),
    RUNNING("running"),
    PAUSED("paused")
}

/**
 * A reusable countdown preset (e.g. "Nap Time" for 2 h). While running, [endsAt] holds the
 * absolute fire time so it survives reboots; while paused, [pausedRemainingSeconds] holds the
 * remaining countdown. When it fires it rings through the same pipeline as alarms.
 */
data class WakeTimer(
    val id: String,
    val label: String = "Timer",
    val durationSeconds: Long = 30 * 60L,
    val endsAt: ZonedDateTime? = null,
    val pausedRemainingSeconds: Long? = null,
    val haEnabled: Boolean = true,
    val exposeHaSensor: Boolean = haEnabled,
    val audioMode: AlarmAudioMode = if (haEnabled) AlarmAudioMode.HA_REMOTE_WITH_FALLBACK else AlarmAudioMode.PHONE_LOCAL,
    val ringtoneUri: String? = null,
    val ringtoneTitle: String = "Default Alarm",
    val snoozeMinutes: Int = 5,
    val escalationMinutes: Int = 3
) {
    val status: TimerStatus
        get() = when {
            endsAt != null -> TimerStatus.RUNNING
            pausedRemainingSeconds != null -> TimerStatus.PAUSED
            else -> TimerStatus.IDLE
        }

    /** Remaining seconds at [now] (full duration when idle). */
    fun remainingSeconds(now: ZonedDateTime): Long = when {
        endsAt != null -> maxOf(0L, java.time.Duration.between(now, endsAt).seconds)
        pausedRemainingSeconds != null -> pausedRemainingSeconds
        else -> durationSeconds
    }

    fun sensorSlug(): String? = Alarm.sensorSlugFor(label)

    companion object {
        const val MAX_EXPOSED_HA_SENSORS = 5
        const val MIN_DURATION_SECONDS = 60L
        const val MAX_DURATION_SECONDS = 24 * 3600L - 60L
        const val ID_PREFIX = "timer_"
    }
}

data class ExposedTimerSensor(
    val slug: String,
    val timerId: String,
    val label: String,
    val status: TimerStatus,
    val durationSeconds: Long,
    val remainingSeconds: Long?,
    val haEnabled: Boolean,
    val audioMode: AlarmAudioMode,
    val endsAt: ZonedDateTime?
)

/** What triggered a ring cycle. Sent as `kind` on events and `active_kind` on state. */
enum class RingKind(val wireName: String) {
    ALARM("alarm"),
    TIMER("timer");

    companion object {
        fun forId(id: String): RingKind = if (id.startsWith(WakeTimer.ID_PREFIX)) TIMER else ALARM
    }
}

data class ExposedAlarmSensor(
    val slug: String,
    val alarmId: String,
    val label: String,
    val enabled: Boolean,
    val haEnabled: Boolean,
    val audioMode: AlarmAudioMode,
    val days: List<String>,
    val nextTrigger: ZonedDateTime?,
    val hour: Int = nextTrigger?.hour ?: 7,
    val minute: Int = nextTrigger?.minute ?: 0,
    val skipped: Boolean = false,
    val snoozeMinutes: Int = 9,
    val escalationMinutes: Int = 3
)

enum class RingState(val wireName: String) {
    IDLE("idle"),
    RINGING("ringing"),
    SNOOZED("snoozed"),
    ESCALATING("escalating"),
    FALLBACK_RINGING("fallback_ringing");

    val isRinging: Boolean
        get() = this == RINGING || this == ESCALATING || this == FALLBACK_RINGING

    companion object {
        fun fromWire(value: String?): RingState =
            entries.firstOrNull { it.wireName == value } ?: IDLE
    }
}

enum class AudioSource(val wireName: String) {
    NONE("none"),
    HA_REMOTE("ha_remote"),
    PHONE_LOCAL("phone_local"),
    BOTH("both");

    companion object {
        fun fromWire(value: String?): AudioSource = when (value) {
            "ha_remote", "ha_nest" -> HA_REMOTE
            "phone_local" -> PHONE_LOCAL
            "both" -> BOTH
            else -> NONE
        }
    }
}

enum class NetworkType(val wireName: String) {
    WIFI("wifi"),
    CELLULAR("cellular"),
    VPN("vpn"),
    NONE("none")
}

enum class HardwareButtonAction(val wireName: String, val label: String) {
    SNOOZE("snooze", "Snooze"),
    SILENCE_LOCAL("silence_local", "Silence Local Audio"),
    IGNORE("ignore", "Do Nothing");

    companion object {
        fun fromWire(value: String?): HardwareButtonAction =
            entries.firstOrNull { it.wireName == value } ?: IGNORE
    }
}

data class WakeBoxSettings(
    val brokerHost: String = "",
    val brokerPort: Int = 1883,
    val useTls: Boolean = false,
    val username: String = "",
    val password: String = "",
    val discoveryPrefix: String = "homeassistant",
    val deviceId: String = "",
    val deviceName: String = "WakeBox",
    val entityIdPrefix: String = "wakebox",
    val publishHaDiscovery: Boolean = false,
    val allowMqttOffWifi: Boolean = false,
    val use24HourFormat: Boolean = false,
    val showSeconds: Boolean = true,
    val alarmVolumePct: Int = 65,
    val defaultSnoozeMinutes: Int = 9,
    val defaultEscalationMinutes: Int = 3,
    val ackTimeoutMs: Long = 8_000L,
    val volumeButtonAction: HardwareButtonAction = HardwareButtonAction.SNOOZE,
    val powerButtonAction: HardwareButtonAction = HardwareButtonAction.IGNORE,
    val fallbackMinVolumePct: Int = 45,
    val escalationVolumePct: Int = 85
) {
    val brokerUri: String
        get() {
            val scheme = if (useTls) "ssl" else "tcp"
            return "$scheme://${brokerHost.trim()}:$brokerPort"
        }

    fun normalizedDeviceId(): String =
        deviceId.trim().lowercase().replace(Regex("[^a-z0-9_]"), "_").trim('_').ifEmpty { "phone" }

    fun normalizedDiscoveryPrefix(): String =
        discoveryPrefix.trim().trim('/').ifEmpty { "homeassistant" }

    fun normalizedEntityPrefix(): String =
        entityIdPrefix.trim().lowercase().replace(Regex("[^a-z0-9_]"), "_").trim('_').ifEmpty { "wakebox" }
}

data class PermissionSnapshot(
    val exactAlarm: Boolean,
    val fullScreenIntent: Boolean,
    val notifications: Boolean,
    val batteryOptExempt: Boolean
) {
    val permissionsOk: Boolean
        get() = exactAlarm && fullScreenIntent && notifications && batteryOptExempt
}

data class HealthSnapshot(
    val timestamp: ZonedDateTime,
    val appVersion: String,
    val batteryPct: Int,
    val isCharging: Boolean,
    val networkType: NetworkType,
    val permissions: PermissionSnapshot,
    val scheduledCount: Int,
    val nextAlarm: ZonedDateTime?
)

enum class AlarmEventType(val wireName: String) {
    RING("ring"),
    SNOOZE("snooze"),
    DISMISS("dismiss"),
    ESCALATE("escalate"),
    FALLBACK("fallback"),
    MISSED("missed")
}

data class AlarmEventPayload(
    val eventType: AlarmEventType,
    val eventId: String,
    val alarmId: String,
    val alarmLabel: String,
    val haEnabled: Boolean,
    val audioMode: AlarmAudioMode = AlarmAudioMode.HA_REMOTE_WITH_FALLBACK,
    val scheduledAt: ZonedDateTime?,
    val firedAt: ZonedDateTime,
    val snoozeUntil: ZonedDateTime?,
    val snoozeCount: Int,
    val reason: String? = null,
    val mediaUrl: String? = null,
    val kind: RingKind = RingKind.ALARM
)

data class AckPayload(
    val schemaVersion: Int,
    val eventId: String,
    val handled: Boolean,
    val reason: String,
    val responder: String,
    val timestamp: String
)

data class RemoteAlarmCommand(
    val commandId: String,
    val action: String,
    val targetSlug: String? = null,
    val targetAlarmId: String? = null,
    val targetTimerId: String? = null,
    val label: String? = null,
    val hour: Int? = null,
    val minute: Int? = null,
    val enabled: Boolean? = null,
    val days: Set<DayOfWeek>? = null,
    val skipNext: Boolean? = null,
    val snoozeMinutes: Int? = null,
    val escalationMinutes: Int? = null,
    val haEnabled: Boolean? = null,
    val audioMode: AlarmAudioMode? = null,
    val durationSeconds: Long? = null
)

data class StateSnapshotPayload(
    val state: RingState,
    val nextAlarm: ZonedDateTime?,
    val nextAlarmId: String?,
    val nextAlarmLabel: String?,
    val nextAlarmHaEnabled: Boolean?,
    val exposedAlarms: List<ExposedAlarmSensor> = emptyList(),
    val exposedTimers: List<ExposedTimerSensor> = emptyList(),
    val snoozeUntil: ZonedDateTime?,
    val snoozeCount: Int,
    val activeAlarmId: String?,
    val activeAlarmLabel: String?,
    val activeEventId: String?,
    val activeKind: RingKind? = null,
    val audioSource: AudioSource,
    val updatedAt: ZonedDateTime
)

data class ActiveRingingSession(
    val alarmId: String,
    val alarmLabel: String,
    val haEnabled: Boolean,
    val audioMode: AlarmAudioMode = AlarmAudioMode.HA_REMOTE_WITH_FALLBACK,
    val ringtoneUri: String? = null,
    val eventId: String,
    val ringState: RingState,
    val audioSource: AudioSource,
    val scheduledAt: ZonedDateTime?,
    val firedAt: ZonedDateTime,
    val snoozeMinutes: Int,
    val escalationMinutes: Int,
    val snoozeCount: Int,
    val handshakeNote: String? = null,
    val kind: RingKind = RingKind.ALARM
)

data class RuntimeAlarmState(
    val snoozeAlarmId: String? = null,
    val snoozeUntil: ZonedDateTime? = null,
    val snoozeCount: Int = 0,
    val lastPublishedDiscoveryHash: String? = null,
    val publishedExposedSlugs: Set<String> = emptySet(),
    val publishedTimerSlugs: Set<String> = emptySet(),
    /** Set from applying a remote command until the broker is told to drop it. */
    val appliedCommandHash: String? = null
)
