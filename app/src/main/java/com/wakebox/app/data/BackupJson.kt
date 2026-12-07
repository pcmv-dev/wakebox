package com.wakebox.app.data

import com.wakebox.app.model.Alarm
import com.wakebox.app.model.AlarmAudioMode
import com.wakebox.app.model.HardwareButtonAction
import com.wakebox.app.model.WakeBoxSettings
import com.wakebox.app.model.WakeTimer
import org.json.JSONArray
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.ZonedDateTime

data class WakeBoxBackup(
    val settings: WakeBoxSettings,
    val alarms: List<Alarm>,
    val timers: List<WakeTimer>
)

/**
 * Shared JSON serialization for local Direct Boot persistence and user export/import backups.
 */
object BackupJson {
    private const val BACKUP_FORMAT_VERSION = 1

    fun encodeBackup(settings: WakeBoxSettings, alarms: List<Alarm>, timers: List<WakeTimer>): String =
        JSONObject().apply {
            put("format_version", BACKUP_FORMAT_VERSION)
            put("exported_at", ZonedDateTime.now().toString())
            put("settings", encodeSettingsObj(settings))
            put("alarms", encodeAlarmsArray(alarms))
            put("timers", encodeTimersArray(timers))
        }.toString(2)

    fun decodeBackup(rawJson: String, defaultDeviceId: String): Result<WakeBoxBackup> = runCatching {
        val root = JSONObject(rawJson)
        val settingsObj = root.optJSONObject("settings") ?: error("Missing 'settings' object in backup")
        val settings = decodeSettingsObj(settingsObj, defaultDeviceId)
        val alarms = root.optJSONArray("alarms")?.let(::decodeAlarmsArray) ?: emptyList()
        // Reset running/paused countdowns on import so stale timestamps from another device never fire.
        val timers = (root.optJSONArray("timers")?.let(::decodeTimersArray) ?: emptyList())
            .map { it.copy(endsAt = null, pausedRemainingSeconds = null) }
        WakeBoxBackup(settings = settings, alarms = alarms, timers = timers)
    }

    fun encodeAlarmsArray(alarms: List<Alarm>): JSONArray = JSONArray().apply {
        alarms.forEach { alarm ->
            put(JSONObject().apply {
                put("id", alarm.id)
                put("hour", alarm.hour)
                put("minute", alarm.minute)
                put("label", alarm.label)
                put("enabled", alarm.enabled)
                put("daysOfWeek", JSONArray(alarm.daysOfWeek.map { it.name }))
                put("haEnabled", alarm.haEnabled)
                put("exposeHaSensor", alarm.exposeHaSensor)
                put("audioMode", alarm.audioMode.wireName)
                put("ringtoneUri", alarm.ringtoneUri ?: JSONObject.NULL)
                put("ringtoneTitle", alarm.ringtoneTitle)
                put("snoozeMinutes", alarm.snoozeMinutes)
                put("escalationMinutes", alarm.escalationMinutes)
                put("skippedTriggerEpochMillis", alarm.skippedTriggerEpochMillis ?: JSONObject.NULL)
            })
        }
    }

    fun decodeAlarmsArray(arr: JSONArray): List<Alarm> = buildList {
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val daysArr = o.optJSONArray("daysOfWeek") ?: JSONArray()
            val days = buildSet {
                for (j in 0 until daysArr.length()) {
                    runCatching { DayOfWeek.valueOf(daysArr.getString(j)) }
                        .getOrNull()
                        ?.let(::add)
                }
            }
            val haEnabled = o.optBoolean("haEnabled", true)
            val audioMode = if (o.has("audioMode") && !o.isNull("audioMode")) {
                AlarmAudioMode.fromWire(o.optString("audioMode"))
            } else if (haEnabled) {
                AlarmAudioMode.HA_REMOTE_WITH_FALLBACK
            } else {
                AlarmAudioMode.PHONE_LOCAL
            }
            val ringtoneUri = if (!o.has("ringtoneUri") || o.isNull("ringtoneUri")) null else o.optString("ringtoneUri")
            val skippedMillis = if (!o.has("skippedTriggerEpochMillis") || o.isNull("skippedTriggerEpochMillis")) {
                null
            } else {
                o.optLong("skippedTriggerEpochMillis").takeIf { it > 0L }
            }
            add(
                Alarm(
                    id = o.getString("id"),
                    hour = o.getInt("hour"),
                    minute = o.getInt("minute"),
                    label = o.optString("label", "Alarm"),
                    enabled = o.optBoolean("enabled", true),
                    daysOfWeek = days,
                    haEnabled = haEnabled,
                    exposeHaSensor = o.optBoolean("exposeHaSensor", haEnabled),
                    audioMode = audioMode,
                    ringtoneUri = ringtoneUri,
                    ringtoneTitle = o.optString("ringtoneTitle", "Default Alarm"),
                    snoozeMinutes = o.optInt("snoozeMinutes", 9),
                    escalationMinutes = o.optInt("escalationMinutes", 3),
                    skippedTriggerEpochMillis = skippedMillis
                )
            )
        }
    }

    fun encodeTimersArray(timers: List<WakeTimer>): JSONArray = JSONArray().apply {
        timers.forEach { t ->
            put(JSONObject().apply {
                put("id", t.id)
                put("label", t.label)
                put("durationSeconds", t.durationSeconds)
                put("endsAt", t.endsAt?.toString() ?: JSONObject.NULL)
                put("pausedRemainingSeconds", t.pausedRemainingSeconds ?: JSONObject.NULL)
                put("haEnabled", t.haEnabled)
                put("exposeHaSensor", t.exposeHaSensor)
                put("audioMode", t.audioMode.wireName)
                put("ringtoneUri", t.ringtoneUri ?: JSONObject.NULL)
                put("ringtoneTitle", t.ringtoneTitle)
                put("snoozeMinutes", t.snoozeMinutes)
                put("escalationMinutes", t.escalationMinutes)
            })
        }
    }

    fun decodeTimersArray(arr: JSONArray): List<WakeTimer> = buildList {
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val haEnabled = o.optBoolean("haEnabled", true)
            add(
                WakeTimer(
                    id = o.getString("id"),
                    label = o.optString("label", "Timer"),
                    durationSeconds = o.optLong("durationSeconds", 30 * 60L),
                    endsAt = if (o.isNull("endsAt")) null else runCatching { ZonedDateTime.parse(o.getString("endsAt")) }.getOrNull(),
                    pausedRemainingSeconds = if (!o.has("pausedRemainingSeconds") || o.isNull("pausedRemainingSeconds")) null else o.getLong("pausedRemainingSeconds"),
                    haEnabled = haEnabled,
                    exposeHaSensor = o.optBoolean("exposeHaSensor", haEnabled),
                    audioMode = AlarmAudioMode.fromWire(o.optString("audioMode")),
                    ringtoneUri = if (!o.has("ringtoneUri") || o.isNull("ringtoneUri")) null else o.optString("ringtoneUri"),
                    ringtoneTitle = o.optString("ringtoneTitle", "Default Alarm"),
                    snoozeMinutes = o.optInt("snoozeMinutes", 5),
                    escalationMinutes = o.optInt("escalationMinutes", 3)
                )
            )
        }
    }

    fun encodeSettingsObj(settings: WakeBoxSettings): JSONObject = JSONObject().apply {
        put("brokerHost", settings.brokerHost)
        put("brokerPort", settings.brokerPort)
        put("useTls", settings.useTls)
        put("username", settings.username)
        put("password", settings.password)
        put("discoveryPrefix", settings.discoveryPrefix)
        put("deviceId", settings.deviceId)
        put("deviceName", settings.deviceName)
        put("entityIdPrefix", settings.entityIdPrefix)
        put("publishHaDiscovery", settings.publishHaDiscovery)
        put("allowMqttOffWifi", settings.allowMqttOffWifi)
        put("use24HourFormat", settings.use24HourFormat)
        put("showSeconds", settings.showSeconds)
        put("alarmVolumePct", settings.alarmVolumePct)
        put("defaultSnoozeMinutes", settings.defaultSnoozeMinutes)
        put("defaultEscalationMinutes", settings.defaultEscalationMinutes)
        put("ackTimeoutMs", settings.ackTimeoutMs)
        put("volumeButtonAction", settings.volumeButtonAction.wireName)
        put("powerButtonAction", settings.powerButtonAction.wireName)
        put("fallbackMinVolumePct", settings.fallbackMinVolumePct)
        put("escalationVolumePct", settings.escalationVolumePct)
    }

    fun decodeSettingsObj(o: JSONObject, defaultDeviceId: String): WakeBoxSettings {
        val fallbackFloor = o.optInt("fallbackMinVolumePct", 45)
        val alarmVol = if (o.has("alarmVolumePct")) o.optInt("alarmVolumePct", 65) else 65
        return WakeBoxSettings(
            brokerHost = o.optString("brokerHost", ""),
            brokerPort = o.optInt("brokerPort", 1883),
            useTls = o.optBoolean("useTls", false),
            username = o.optString("username", ""),
            password = o.optString("password", ""),
            discoveryPrefix = o.optString("discoveryPrefix", "homeassistant"),
            deviceId = o.optString("deviceId", defaultDeviceId).ifBlank { defaultDeviceId },
            deviceName = o.optString("deviceName", "WakeBox"),
            entityIdPrefix = o.optString("entityIdPrefix", "wakebox"),
            publishHaDiscovery = o.optBoolean("publishHaDiscovery", false),
            allowMqttOffWifi = o.optBoolean("allowMqttOffWifi", false),
            use24HourFormat = o.optBoolean("use24HourFormat", false),
            showSeconds = o.optBoolean("showSeconds", true),
            alarmVolumePct = alarmVol.coerceIn(10, 100),
            defaultSnoozeMinutes = o.optInt("defaultSnoozeMinutes", 9),
            defaultEscalationMinutes = o.optInt("defaultEscalationMinutes", 3),
            ackTimeoutMs = o.optLong("ackTimeoutMs", 8_000L),
            volumeButtonAction = HardwareButtonAction.fromWire(o.optString("volumeButtonAction")),
            powerButtonAction = HardwareButtonAction.fromWire(o.optString("powerButtonAction")),
            fallbackMinVolumePct = fallbackFloor,
            escalationVolumePct = o.optInt("escalationVolumePct", 85)
        )
    }
}
