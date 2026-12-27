package com.wakebox.app.data

import com.wakebox.app.model.AckPayload
import com.wakebox.app.model.Alarm
import com.wakebox.app.model.AlarmAudioMode
import com.wakebox.app.model.AlarmEventPayload
import com.wakebox.app.model.ExposedAlarmSensor
import com.wakebox.app.model.ExposedTimerSensor
import com.wakebox.app.model.HealthSnapshot
import com.wakebox.app.model.RemoteAlarmCommand
import com.wakebox.app.model.StateSnapshotPayload
import com.wakebox.app.model.WakeTimer
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.time.DayOfWeek
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

object ContractJson {
    const val SCHEMA_VERSION = 1
    private val isoFormatter: DateTimeFormatter = DateTimeFormatter.ISO_OFFSET_DATE_TIME

    fun formatTimestamp(value: ZonedDateTime?): Any =
        value?.let { isoFormatter.format(it) } ?: JSONObject.NULL

    fun discoveryTopic(discoveryPrefix: String, deviceId: String): String {
        val prefix = discoveryPrefix.trim().trim('/').ifEmpty { "homeassistant" }
        return "$prefix/device/wakebox_$deviceId/config"
    }

    fun discoveryTopic(deviceId: String): String =
        discoveryTopic("homeassistant", deviceId)

    fun exposedAlarmDiscoveryTopic(discoveryPrefix: String, deviceId: String, slug: String): String {
        val prefix = discoveryPrefix.trim().trim('/').ifEmpty { "homeassistant" }
        return "$prefix/sensor/wakebox_$deviceId/alarm_$slug/config"
    }

    fun exposedTimerDiscoveryTopic(discoveryPrefix: String, deviceId: String, slug: String): String {
        val prefix = discoveryPrefix.trim().trim('/').ifEmpty { "homeassistant" }
        return "$prefix/sensor/wakebox_$deviceId/timer_$slug/config"
    }

    fun stateTopic(deviceId: String): String =
        "wakebox/$deviceId/state"

    fun healthTopic(deviceId: String): String =
        "wakebox/$deviceId/health"

    fun eventTopic(deviceId: String): String =
        "wakebox/$deviceId/event"

    fun ackTopic(deviceId: String): String =
        "wakebox/$deviceId/ack"

    fun cmdTopic(deviceId: String): String =
        "wakebox/$deviceId/cmd"

    fun encodeState(payload: StateSnapshotPayload): String = JSONObject().apply {
        put("schema_version", SCHEMA_VERSION)
        put("state", payload.state.wireName)
        put("ringing", payload.state.isRinging)
        put("next_alarm", formatTimestamp(payload.nextAlarm))
        put("next_alarm_id", payload.nextAlarmId ?: JSONObject.NULL)
        put("next_alarm_label", payload.nextAlarmLabel ?: JSONObject.NULL)
        put("next_alarm_ha_enabled", payload.nextAlarmHaEnabled ?: JSONObject.NULL)
        val exposedObj = JSONObject()
        payload.exposedAlarms.take(Alarm.MAX_EXPOSED_HA_SENSORS).forEach { sensor ->
            exposedObj.put(sensor.slug, JSONObject().apply {
                put("id", sensor.alarmId)
                put("next_trigger", formatTimestamp(sensor.nextTrigger))
                put("label", sensor.label)
                put("hour", sensor.hour)
                put("minute", sensor.minute)
                put("enabled", sensor.enabled)
                put("skipped", sensor.skipped)
                put("ha_enabled", sensor.haEnabled)
                put("audio_mode", sensor.audioMode.wireName)
                put("days", JSONArray(sensor.days))
                put("snooze_minutes", sensor.snoozeMinutes)
                put("escalation_minutes", sensor.escalationMinutes)
            })
        }
        put("exposed_alarms", exposedObj)
        val timersObj = JSONObject()
        payload.exposedTimers.take(WakeTimer.MAX_EXPOSED_HA_SENSORS).forEach { timer ->
            timersObj.put(timer.slug, JSONObject().apply {
                put("id", timer.timerId)
                put("ends_at", formatTimestamp(timer.endsAt))
                put("label", timer.label)
                put("status", timer.status.wireName)
                put("duration_s", timer.durationSeconds)
                put("remaining_s", timer.remainingSeconds ?: JSONObject.NULL)
                put("ha_enabled", timer.haEnabled)
                put("audio_mode", timer.audioMode.wireName)
            })
        }
        put("exposed_timers", timersObj)
        put("snooze_until", formatTimestamp(payload.snoozeUntil))
        put("snooze_count", payload.snoozeCount)
        put("active_alarm_id", payload.activeAlarmId ?: JSONObject.NULL)
        put("active_alarm_label", payload.activeAlarmLabel ?: JSONObject.NULL)
        put("active_event_id", payload.activeEventId ?: JSONObject.NULL)
        put("active_kind", payload.activeKind?.wireName ?: JSONObject.NULL)
        put("audio_source", payload.audioSource.wireName)
        put("updated_at", formatTimestamp(payload.updatedAt))
    }.toString()

    fun encodeHealth(payload: HealthSnapshot): String = JSONObject().apply {
        put("schema_version", SCHEMA_VERSION)
        put("timestamp", formatTimestamp(payload.timestamp))
        put("app_version", payload.appVersion)
        put("battery_pct", payload.batteryPct)
        put("is_charging", payload.isCharging)
        put("network_type", payload.networkType.wireName)
        put("permissions_ok", payload.permissions.permissionsOk)
        put("permissions", JSONObject().apply {
            put("exact_alarm", payload.permissions.exactAlarm)
            put("full_screen_intent", payload.permissions.fullScreenIntent)
            put("notifications", payload.permissions.notifications)
            put("battery_opt_exempt", payload.permissions.batteryOptExempt)
        })
        put("scheduled_count", payload.scheduledCount)
        put("next_alarm", formatTimestamp(payload.nextAlarm))
    }.toString()

    fun encodeEvent(payload: AlarmEventPayload): String = JSONObject().apply {
        put("schema_version", SCHEMA_VERSION)
        put("event_type", payload.eventType.wireName)
        put("event_id", payload.eventId)
        put("kind", payload.kind.wireName)
        put("alarm_id", payload.alarmId)
        put("alarm_label", payload.alarmLabel)
        put("ha_enabled", payload.haEnabled)
        put("audio_mode", payload.audioMode.wireName)
        put("expects_ack", payload.haEnabled && payload.audioMode == AlarmAudioMode.HA_REMOTE_WITH_FALLBACK)
        put("scheduled_at", formatTimestamp(payload.scheduledAt))
        put("fired_at", formatTimestamp(payload.firedAt))
        put("snooze_until", formatTimestamp(payload.snoozeUntil))
        put("snooze_count", payload.snoozeCount)
        put("reason", payload.reason ?: JSONObject.NULL)
        put("media_url", payload.mediaUrl ?: JSONObject.NULL)
    }.toString()

    fun decodeAck(rawJson: String): AckPayload? = runCatching {
        val obj = JSONObject(rawJson)
        AckPayload(
            schemaVersion = obj.optInt("schema_version", SCHEMA_VERSION),
            eventId = obj.getString("event_id"),
            handled = obj.getBoolean("handled"),
            reason = obj.optString("reason", ""),
            responder = obj.optString("responder", ""),
            timestamp = obj.optString("timestamp", "")
        )
    }.getOrNull()

    fun decodeCommand(rawJson: String): RemoteAlarmCommand? =
        decodeCommands(rawJson).firstOrNull()

    /**
     * Decodes a `wakebox/<device_id>/cmd` payload. Supports:
     * - a single command JSON object `{ "action": ... }`
     * - a JSON array of command objects `[ { "action": ... }, ... ]`
     * - a wrapper object `{ "commands": [ ... ] }`
     * A malformed command object is skipped; the rest of the batch still decodes.
     */
    fun decodeCommands(rawJson: String): List<RemoteAlarmCommand> = runCatching {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) return emptyList()
        if (trimmed.startsWith("[")) {
            val arr = JSONArray(trimmed)
            return List(arr.length()) { idx -> arr.optJSONObject(idx) }
                .mapNotNull { decodeOne(it) }
        }
        val obj = JSONObject(trimmed)
        if (obj.has("commands") && obj.optJSONArray("commands") != null) {
            val arr = obj.getJSONArray("commands")
            return List(arr.length()) { idx -> arr.optJSONObject(idx) }
                .mapNotNull { decodeOne(it) }
        }
        listOfNotNull(decodeOne(obj))
    }.getOrElse { emptyList() }

    /** Decodes one command object, swallowing per-command errors so one bad entry cannot drop a batch. */
    private fun decodeOne(obj: JSONObject?): RemoteAlarmCommand? = obj?.let {
        runCatching { decodeCommandObject(it) }.getOrNull()
    }

    private fun decodeCommandObject(obj: JSONObject): RemoteAlarmCommand? {
        val action = obj.optString("action", "").trim()
        if (action.isEmpty()) return null
        val days: Set<DayOfWeek>? = if (obj.has("days") && !obj.isNull("days")) {
            val arr = obj.optJSONArray("days")
            if (arr != null) {
                buildSet {
                    for (i in 0 until arr.length()) {
                        parseDayOfWeek(arr.opt(i))?.let(::add)
                    }
                }
            } else {
                null
            }
        } else {
            null
        }
        val audioMode = obj.optString("audio_mode", "").trim().takeIf { it.isNotEmpty() }?.let {
            AlarmAudioMode.fromWire(it)
        }
        val haEnabled = if (obj.has("ha_enabled") && !obj.isNull("ha_enabled")) obj.getBoolean("ha_enabled") else null
        return RemoteAlarmCommand(
            commandId = obj.optString("command_id", ""),
            action = action,
            targetSlug = obj.optString("target_slug", "").ifBlank { null },
            targetAlarmId = obj.optString("target_alarm_id", "").ifBlank { null },
            targetTimerId = obj.optString("target_timer_id", "").ifBlank { null },
            label = obj.optString("label", "").ifBlank { null },
            hour = if (obj.has("hour") && !obj.isNull("hour")) obj.getInt("hour") else null,
            minute = if (obj.has("minute") && !obj.isNull("minute")) obj.getInt("minute") else null,
            enabled = if (obj.has("enabled") && !obj.isNull("enabled")) obj.getBoolean("enabled") else null,
            days = days,
            skipNext = if (obj.has("skip_next") && !obj.isNull("skip_next")) obj.getBoolean("skip_next") else null,
            snoozeMinutes = if (obj.has("snooze_minutes") && !obj.isNull("snooze_minutes")) obj.getInt("snooze_minutes") else null,
            escalationMinutes = if (obj.has("escalation_minutes") && !obj.isNull("escalation_minutes")) obj.getInt("escalation_minutes") else null,
            haEnabled = haEnabled,
            audioMode = audioMode,
            durationSeconds = if (obj.has("duration_s") && !obj.isNull("duration_s")) obj.getLong("duration_s") else null
        )
    }

    private fun parseDayOfWeek(raw: Any?): DayOfWeek? = when (raw) {
        is Number -> {
            val v = raw.toInt()
            if (v in 1..7) DayOfWeek.of(v) else null
        }
        is String -> when (raw.trim().lowercase()) {
            "mon", "monday", "1" -> DayOfWeek.MONDAY
            "tue", "tuesday", "2" -> DayOfWeek.TUESDAY
            "wed", "wednesday", "3" -> DayOfWeek.WEDNESDAY
            "thu", "thursday", "4" -> DayOfWeek.THURSDAY
            "fri", "friday", "5" -> DayOfWeek.FRIDAY
            "sat", "saturday", "6" -> DayOfWeek.SATURDAY
            "sun", "sunday", "7" -> DayOfWeek.SUNDAY
            else -> null
        }
        else -> null
    }

    fun encodeDiscovery(
        deviceId: String,
        appVersion: String,
        deviceName: String = "WakeBox",
        entityPrefix: String = "wakebox",
        deviceModel: String = "WakeBox Android"
    ): String {
        val stateT = stateTopic(deviceId)
        val healthT = healthTopic(deviceId)
        val eventT = eventTopic(deviceId)
        val uidPrefix = "wakebox_$deviceId"
        val cleanName = deviceName.trim().ifEmpty { "WakeBox" }
        val cleanEntityPrefix = normalizeEntityPrefix(entityPrefix)

        val dev = buildDeviceJson(uidPrefix, cleanName, deviceModel, appVersion)
        val origin = buildOriginJson(appVersion)

        val cmps = JSONObject().apply {
            put("next_alarm", JSONObject().apply {
                put("p", "sensor")
                put("name", "Next Alarm")
                put("default_entity_id", "sensor.${cleanEntityPrefix}_next_alarm")
                put("unique_id", "${uidPrefix}_next_alarm")
                put("device_class", "timestamp")
                put("icon", "mdi:alarm")
                put("state_topic", stateT)
                put("value_template", "{{ value_json.next_alarm if value_json.next_alarm else none }}")
                put("json_attributes_topic", stateT)
                put(
                    "json_attributes_template",
                    "{{ {'alarm_id': value_json.next_alarm_id, 'label': value_json.next_alarm_label, 'ha_enabled': value_json.next_alarm_ha_enabled} | tojson }}"
                )
            })
            put("snooze_until", JSONObject().apply {
                put("p", "sensor")
                put("name", "Snooze Until")
                put("default_entity_id", "sensor.${cleanEntityPrefix}_snooze_until")
                put("unique_id", "${uidPrefix}_snooze_until")
                put("device_class", "timestamp")
                put("icon", "mdi:alarm-snooze")
                put("state_topic", stateT)
                put("value_template", "{{ value_json.snooze_until if value_json.snooze_until else none }}")
            })
            put("state", JSONObject().apply {
                put("p", "sensor")
                put("name", "State")
                put("default_entity_id", "sensor.${cleanEntityPrefix}_state")
                put("unique_id", "${uidPrefix}_state")
                put("device_class", "enum")
                put("options", JSONArray(listOf("idle", "ringing", "snoozed", "escalating", "fallback_ringing")))
                put("icon", "mdi:state-machine")
                put("state_topic", stateT)
                put("value_template", "{{ value_json.state }}")
            })
            put("audio_source", JSONObject().apply {
                put("p", "sensor")
                put("name", "Audio Source")
                put("default_entity_id", "sensor.${cleanEntityPrefix}_audio_source")
                put("unique_id", "${uidPrefix}_audio_source")
                put("device_class", "enum")
                put("options", JSONArray(listOf("none", "ha_remote", "phone_local", "both")))
                put("icon", "mdi:speaker-wireless")
                put("state_topic", stateT)
                put("value_template", "{{ value_json.audio_source }}")
            })
            put("snooze_count", JSONObject().apply {
                put("p", "sensor")
                put("name", "Snooze Count")
                put("default_entity_id", "sensor.${cleanEntityPrefix}_snooze_count")
                put("unique_id", "${uidPrefix}_snooze_count")
                put("state_class", "measurement")
                put("icon", "mdi:counter")
                put("state_topic", stateT)
                put("value_template", "{{ value_json.snooze_count }}")
            })
            put("active_alarm", JSONObject().apply {
                put("p", "sensor")
                put("name", "Active Alarm")
                put("default_entity_id", "sensor.${cleanEntityPrefix}_active_alarm")
                put("unique_id", "${uidPrefix}_active_alarm")
                put("icon", "mdi:label-outline")
                put("state_topic", stateT)
                put("value_template", "{{ value_json.active_alarm_label if value_json.active_alarm_label else 'none' }}")
            })
            put("ringing", JSONObject().apply {
                put("p", "binary_sensor")
                put("name", "Ringing")
                put("default_entity_id", "binary_sensor.${cleanEntityPrefix}_ringing")
                put("unique_id", "${uidPrefix}_ringing")
                put("icon", "mdi:bell-ring")
                put("state_topic", stateT)
                put("value_template", "{{ 'ON' if value_json.ringing else 'OFF' }}")
            })
            put("permission_health", JSONObject().apply {
                put("p", "binary_sensor")
                put("name", "Permission Problem")
                put("default_entity_id", "binary_sensor.${cleanEntityPrefix}_permission_health")
                put("unique_id", "${uidPrefix}_permission_health")
                put("device_class", "problem")
                put("entity_category", "diagnostic")
                put("state_topic", healthT)
                put("value_template", "{{ 'OFF' if value_json.permissions_ok else 'ON' }}")
                put("json_attributes_topic", healthT)
                put("json_attributes_template", "{{ value_json.permissions | tojson }}")
            })
            put("last_heartbeat", JSONObject().apply {
                put("p", "sensor")
                put("name", "Last Heartbeat")
                put("default_entity_id", "sensor.${cleanEntityPrefix}_last_heartbeat")
                put("unique_id", "${uidPrefix}_last_heartbeat")
                put("device_class", "timestamp")
                put("entity_category", "diagnostic")
                put("icon", "mdi:heart-pulse")
                put("state_topic", healthT)
                put("value_template", "{{ value_json.timestamp }}")
                put("json_attributes_topic", healthT)
                put(
                    "json_attributes_template",
                    "{{ {'battery_pct': value_json.battery_pct, 'is_charging': value_json.is_charging, 'network_type': value_json.network_type, 'app_version': value_json.app_version, 'scheduled_count': value_json.scheduled_count} | tojson }}"
                )
            })
            put("alarm", JSONObject().apply {
                put("p", "event")
                put("name", "Alarm Event")
                put("default_entity_id", "event.${cleanEntityPrefix}_alarm")
                put("unique_id", "${uidPrefix}_alarm_event")
                put("icon", "mdi:alarm-light")
                put("state_topic", eventT)
                put("event_types", JSONArray(listOf("ring", "snooze", "dismiss", "escalate", "fallback", "missed")))
            })
        }

        return JSONObject().apply {
            put("dev", dev)
            put("o", origin)
            put("cmps", cmps)
        }.toString()
    }

    fun encodeExposedAlarmDiscovery(
        deviceId: String,
        appVersion: String,
        exposed: ExposedAlarmSensor,
        deviceName: String = "WakeBox",
        entityPrefix: String = "wakebox",
        deviceModel: String = "WakeBox Android"
    ): String {
        val stateT = stateTopic(deviceId)
        val uidPrefix = "wakebox_$deviceId"
        val cleanName = deviceName.trim().ifEmpty { "WakeBox" }
        val cleanEntityPrefix = normalizeEntityPrefix(entityPrefix)

        return JSONObject().apply {
            put("name", "Next Alarm (${exposed.label})")
            put("default_entity_id", "sensor.${cleanEntityPrefix}_next_alarm_${exposed.slug}")
            put("unique_id", "${uidPrefix}_alarm_${exposed.slug}")
            put("device_class", "timestamp")
            put("icon", "mdi:alarm-check")
            put("state_topic", stateT)
            put(
                "value_template",
                "{{ (value_json.get('exposed_alarms', {}).get('${exposed.slug}') or {}).get('next_trigger') or none }}"
            )
            put("json_attributes_topic", stateT)
            put(
                "json_attributes_template",
                "{% set a = value_json.get('exposed_alarms', {}).get('${exposed.slug}') or {} %}{{ {'label': a.get('label'), 'enabled': a.get('enabled'), 'ha_enabled': a.get('ha_enabled'), 'audio_mode': a.get('audio_mode'), 'days': a.get('days', [])} | tojson }}"
            )
            put("device", buildDeviceJson(uidPrefix, cleanName, deviceModel, appVersion))
            put("origin", buildOriginJson(appVersion))
        }.toString()
    }

    fun encodeExposedTimerDiscovery(
        deviceId: String,
        appVersion: String,
        exposed: ExposedTimerSensor,
        deviceName: String = "WakeBox",
        entityPrefix: String = "wakebox",
        deviceModel: String = "WakeBox Android"
    ): String {
        val stateT = stateTopic(deviceId)
        val uidPrefix = "wakebox_$deviceId"
        val cleanName = deviceName.trim().ifEmpty { "WakeBox" }
        val cleanEntityPrefix = normalizeEntityPrefix(entityPrefix)
        val slug = exposed.slug

        return JSONObject().apply {
            put("name", "Timer (${exposed.label})")
            put("default_entity_id", "sensor.${cleanEntityPrefix}_timer_$slug")
            put("unique_id", "${uidPrefix}_timer_$slug")
            put("device_class", "timestamp")
            put("icon", "mdi:timer-outline")
            put("state_topic", stateT)
            put(
                "value_template",
                "{{ (value_json.get('exposed_timers', {}).get('$slug') or {}).get('ends_at') or none }}"
            )
            put("json_attributes_topic", stateT)
            put(
                "json_attributes_template",
                "{% set t = value_json.get('exposed_timers', {}).get('$slug') or {} %}{{ {'label': t.get('label'), 'status': t.get('status'), 'duration_s': t.get('duration_s'), 'remaining_s': t.get('remaining_s'), 'ha_enabled': t.get('ha_enabled'), 'audio_mode': t.get('audio_mode')} | tojson }}"
            )
            put("device", buildDeviceJson(uidPrefix, cleanName, deviceModel, appVersion))
            put("origin", buildOriginJson(appVersion))
        }.toString()
    }

    private fun normalizeEntityPrefix(entityPrefix: String): String =
        entityPrefix.trim().lowercase().replace(Regex("[^a-z0-9_]"), "_").trim('_').ifEmpty { "wakebox" }

    private fun buildDeviceJson(
        uidPrefix: String,
        cleanName: String,
        deviceModel: String,
        appVersion: String
    ): JSONObject = JSONObject().apply {
        put("identifiers", JSONArray().put(uidPrefix))
        put("name", cleanName)
        put("manufacturer", "WakeBox")
        put("model", deviceModel.ifBlank { "WakeBox Android" })
        put("sw_version", appVersion)
    }

    private fun buildOriginJson(appVersion: String): JSONObject = JSONObject().apply {
        put("name", "WakeBox")
        put("sw", appVersion)
        put("url", "https://github.com/pcmv-dev/wakebox")
    }

    fun discoveryFingerprint(discoveryJson: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(discoveryJson.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}
