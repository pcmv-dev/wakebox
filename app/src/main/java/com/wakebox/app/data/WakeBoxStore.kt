package com.wakebox.app.data

import android.content.Context
import android.os.Build
import com.wakebox.app.model.Alarm
import com.wakebox.app.model.AlarmAudioMode
import com.wakebox.app.model.HardwareButtonAction
import com.wakebox.app.model.RuntimeAlarmState
import com.wakebox.app.model.WakeBoxSettings
import com.wakebox.app.model.WakeTimer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.DayOfWeek
import java.time.ZonedDateTime

interface WakeBoxRepository {
    val alarms: StateFlow<List<Alarm>>
    val settings: StateFlow<WakeBoxSettings>
    val runtimeState: StateFlow<RuntimeAlarmState>
    val timers: StateFlow<List<WakeTimer>>

    suspend fun saveAlarms(alarms: List<Alarm>)
    suspend fun saveTimers(timers: List<WakeTimer>)
    suspend fun updateSettings(settings: WakeBoxSettings)
    suspend fun updateRuntimeState(runtimeState: RuntimeAlarmState)
}

/**
 * Direct Boot-safe storage backed by Device Protected Storage so scheduled alarms,
 * snooze state, and MQTT config remain readable before PIN unlock after overnight reboots.
 */
class WakeBoxStore(context: Context) : WakeBoxRepository {

    private val storageDir: File = run {
        val dpsContext = context.createDeviceProtectedStorageContext()
        File(dpsContext.filesDir, "wakebox").apply { mkdirs() }
    }

    private val alarmsFile = File(storageDir, "alarms.json")
    private val settingsFile = File(storageDir, "settings.json")
    private val runtimeFile = File(storageDir, "runtime_state.json")
    private val timersFile = File(storageDir, "timers.json")

    private val mutex = Mutex()

    private val _alarms = MutableStateFlow(loadAlarms())
    override val alarms: StateFlow<List<Alarm>> = _alarms.asStateFlow()

    private val _settings = MutableStateFlow(loadSettings())
    override val settings: StateFlow<WakeBoxSettings> = _settings.asStateFlow()

    private val _runtimeState = MutableStateFlow(loadRuntimeState())
    override val runtimeState: StateFlow<RuntimeAlarmState> = _runtimeState.asStateFlow()

    private val _timers = MutableStateFlow(loadTimers())
    override val timers: StateFlow<List<WakeTimer>> = _timers.asStateFlow()

    override suspend fun saveTimers(timers: List<WakeTimer>) {
        mutex.withLock {
            val arr = JSONArray()
            timers.forEach { t ->
                arr.put(JSONObject().apply {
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
            writeAtomic(timersFile, arr.toString())
            _timers.value = timers
        }
    }

    private fun loadTimers(): List<WakeTimer> {
        if (!timersFile.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(timersFile.readText(Charsets.UTF_8))
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(
                        WakeTimer(
                            id = o.getString("id"),
                            label = o.optString("label", "Timer"),
                            durationSeconds = o.optLong("durationSeconds", 30 * 60L),
                            endsAt = if (o.isNull("endsAt")) null else runCatching { ZonedDateTime.parse(o.getString("endsAt")) }.getOrNull(),
                            pausedRemainingSeconds = if (!o.has("pausedRemainingSeconds") || o.isNull("pausedRemainingSeconds")) null else o.getLong("pausedRemainingSeconds"),
                            haEnabled = o.optBoolean("haEnabled", true),
                            exposeHaSensor = o.optBoolean("exposeHaSensor", false),
                            audioMode = AlarmAudioMode.fromWire(o.optString("audioMode")),
                            ringtoneUri = if (!o.has("ringtoneUri") || o.isNull("ringtoneUri")) null else o.optString("ringtoneUri"),
                            ringtoneTitle = o.optString("ringtoneTitle", "Default Alarm"),
                            snoozeMinutes = o.optInt("snoozeMinutes", 5),
                            escalationMinutes = o.optInt("escalationMinutes", 3)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    override suspend fun saveAlarms(alarms: List<Alarm>) {
        mutex.withLock {
            val arr = JSONArray()
            alarms.forEach { alarm ->
                arr.put(JSONObject().apply {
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
                })
            }
            writeAtomic(alarmsFile, arr.toString())
            _alarms.value = alarms
        }
    }

    override suspend fun updateSettings(settings: WakeBoxSettings) {
        mutex.withLock {
            val obj = JSONObject().apply {
                put("brokerHost", settings.brokerHost)
                put("brokerPort", settings.brokerPort)
                put("useTls", settings.useTls)
                put("username", settings.username)
                put("password", settings.password)
                put("discoveryPrefix", settings.discoveryPrefix)
                put("deviceId", settings.deviceId)
                put("deviceName", settings.deviceName)
                put("entityIdPrefix", settings.entityIdPrefix)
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
            writeAtomic(settingsFile, obj.toString())
            _settings.value = settings
        }
    }

    override suspend fun updateRuntimeState(runtimeState: RuntimeAlarmState) {
        mutex.withLock {
            val obj = JSONObject().apply {
                put("snoozeAlarmId", runtimeState.snoozeAlarmId ?: JSONObject.NULL)
                put("snoozeUntil", runtimeState.snoozeUntil?.toString() ?: JSONObject.NULL)
                put("snoozeCount", runtimeState.snoozeCount)
                put("lastPublishedDiscoveryHash", runtimeState.lastPublishedDiscoveryHash ?: JSONObject.NULL)
                put("publishedExposedSlugs", JSONArray(runtimeState.publishedExposedSlugs.sorted()))
                put("publishedTimerSlugs", JSONArray(runtimeState.publishedTimerSlugs.sorted()))
            }
            writeAtomic(runtimeFile, obj.toString())
            _runtimeState.value = runtimeState
        }
    }

    private fun writeAtomic(target: File, content: String) {
        val tmp = File(target.parentFile, "${target.name}.tmp")
        tmp.writeText(content, Charsets.UTF_8)
        if (!tmp.renameTo(target)) {
            target.writeText(content, Charsets.UTF_8)
            tmp.delete()
        }
    }

    private fun loadAlarms(): List<Alarm> {
        if (!alarmsFile.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(alarmsFile.readText(Charsets.UTF_8))
            buildList {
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
                    val ringtoneUri = if (!o.has("ringtoneUri") || o.isNull("ringtoneUri")) {
                        null
                    } else {
                        o.optString("ringtoneUri")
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
                            exposeHaSensor = o.optBoolean("exposeHaSensor", false),
                            audioMode = audioMode,
                            ringtoneUri = ringtoneUri,
                            ringtoneTitle = o.optString("ringtoneTitle", "Default Alarm"),
                            snoozeMinutes = o.optInt("snoozeMinutes", 9),
                            escalationMinutes = o.optInt("escalationMinutes", 3)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun loadSettings(): WakeBoxSettings {
        val defaultDeviceId = defaultDeviceSlug()
        if (!settingsFile.exists()) {
            return WakeBoxSettings(deviceId = defaultDeviceId)
        }
        return runCatching {
            val o = JSONObject(settingsFile.readText(Charsets.UTF_8))
            val fallbackFloor = o.optInt("fallbackMinVolumePct", 45)
            val alarmVol = if (o.has("alarmVolumePct")) o.optInt("alarmVolumePct", 65) else 65
            WakeBoxSettings(
                brokerHost = o.optString("brokerHost", ""),
                brokerPort = o.optInt("brokerPort", 1883),
                useTls = o.optBoolean("useTls", false),
                username = o.optString("username", ""),
                password = o.optString("password", ""),
                discoveryPrefix = o.optString("discoveryPrefix", "homeassistant"),
                deviceId = o.optString("deviceId", defaultDeviceId).ifBlank { defaultDeviceId },
                deviceName = o.optString("deviceName", "WakeBox"),
                entityIdPrefix = o.optString("entityIdPrefix", "wakebox"),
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
        }.getOrDefault(WakeBoxSettings(deviceId = defaultDeviceId))
    }

    private fun loadRuntimeState(): RuntimeAlarmState {
        if (!runtimeFile.exists()) return RuntimeAlarmState()
        return runCatching {
            val o = JSONObject(runtimeFile.readText(Charsets.UTF_8))
            val snoozeId = if (o.isNull("snoozeAlarmId")) null else o.optString("snoozeAlarmId")
            val snoozeUntilRaw = if (o.isNull("snoozeUntil")) null else o.optString("snoozeUntil")
            val snoozeUntil = snoozeUntilRaw?.let { runCatching { ZonedDateTime.parse(it) }.getOrNull() }
            val lastDiscoveryHash = if (!o.has("lastPublishedDiscoveryHash") || o.isNull("lastPublishedDiscoveryHash")) {
                null
            } else {
                o.optString("lastPublishedDiscoveryHash")
            }
            val slugsArr = o.optJSONArray("publishedExposedSlugs") ?: JSONArray()
            val publishedSlugs = buildSet {
                for (i in 0 until slugsArr.length()) {
                    val s = slugsArr.optString(i, "")
                    if (s.isNotBlank()) add(s)
                }
            }
            val timerSlugsArr = o.optJSONArray("publishedTimerSlugs") ?: JSONArray()
            val publishedTimerSlugs = buildSet {
                for (i in 0 until timerSlugsArr.length()) {
                    val s = timerSlugsArr.optString(i, "")
                    if (s.isNotBlank()) add(s)
                }
            }
            RuntimeAlarmState(
                snoozeAlarmId = snoozeId,
                snoozeUntil = snoozeUntil,
                snoozeCount = o.optInt("snoozeCount", 0),
                lastPublishedDiscoveryHash = lastDiscoveryHash,
                publishedExposedSlugs = publishedSlugs,
                publishedTimerSlugs = publishedTimerSlugs
            )
        }.getOrDefault(RuntimeAlarmState())
    }

    private fun defaultDeviceSlug(): String =
        (Build.MODEL ?: "phone")
            .lowercase()
            .replace(Regex("[^a-z0-9]+"), "_")
            .trim('_')
            .ifEmpty { "phone" }
}
