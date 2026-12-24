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
            writeAtomic(timersFile, BackupJson.encodeTimersArray(timers).toString())
            _timers.value = timers
        }
    }

    private fun loadTimers(): List<WakeTimer> {
        if (!timersFile.exists()) return emptyList()
        return runCatching {
            BackupJson.decodeTimersArray(JSONArray(timersFile.readText(Charsets.UTF_8)))
        }.getOrDefault(emptyList())
    }

    override suspend fun saveAlarms(alarms: List<Alarm>) {
        mutex.withLock {
            writeAtomic(alarmsFile, BackupJson.encodeAlarmsArray(alarms).toString())
            _alarms.value = alarms
        }
    }

    override suspend fun updateSettings(settings: WakeBoxSettings) {
        mutex.withLock {
            writeAtomic(settingsFile, BackupJson.encodeSettingsObj(settings).toString())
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
            // Memory first: a failed write must not make the next reschedule drop a pending snooze.
            _runtimeState.value = runtimeState
            writeAtomic(runtimeFile, obj.toString())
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
            BackupJson.decodeAlarmsArray(JSONArray(alarmsFile.readText(Charsets.UTF_8)))
        }.getOrDefault(emptyList())
    }

    private fun loadSettings(): WakeBoxSettings {
        val defaultDeviceId = defaultDeviceSlug()
        if (!settingsFile.exists()) {
            return WakeBoxSettings(deviceId = defaultDeviceId)
        }
        return runCatching {
            BackupJson.decodeSettingsObj(JSONObject(settingsFile.readText(Charsets.UTF_8)), defaultDeviceId)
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
