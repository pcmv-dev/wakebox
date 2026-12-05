package com.wakebox.app.contract

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.wakebox.app.WakeBoxApplication
import com.wakebox.app.engine.NextTriggerCalculator
import com.wakebox.app.model.Alarm
import com.wakebox.app.model.HardwareButtonAction
import com.wakebox.app.model.RingState
import com.wakebox.app.model.WakeBoxSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID

class WakeBoxViewModel(application: Application) : AndroidViewModel(application), WakeBoxActions {

    private val app = application as WakeBoxApplication
    private val coordinator = app.coordinator
    private val healthChecker = app.healthChecker

    private val refreshTick = MutableStateFlow(0)
    private val testConnectionStatus = MutableStateFlow<String?>(null)

    private val displayFormatter12h = DateTimeFormatter.ofPattern("EEE h:mm a")
    private val displayFormatter24h = DateTimeFormatter.ofPattern("EEE HH:mm")

    private val baseDataFlow = combine(
        coordinator.alarms,
        coordinator.settings,
        coordinator.runtimeState,
        coordinator.activeSession
    ) { alarms, settings, runtime, session ->
        Quad(alarms, settings, runtime, session)
    }

    private val statusDataFlow = combine(
        coordinator.lastSyncStatus,
        coordinator.lastHeartbeatAt,
        testConnectionStatus,
        refreshTick
    ) { syncStatus, heartbeat, connStatus, _ ->
        StatusQuad(syncStatus, heartbeat, connStatus)
    }

    val mainUiState: StateFlow<MainUiState> = combine(baseDataFlow, statusDataFlow) { base, status ->
        val now = ZonedDateTime.now()
        val formatter = if (base.settings.use24HourFormat) displayFormatter24h else displayFormatter12h
        val summary = NextTriggerCalculator.computeNextAlarms(base.alarms, now)
        val entityPrefix = base.settings.normalizedEntityPrefix()
        val items = base.alarms
            .sortedWith(compareBy({ it.hour }, { it.minute }))
            .map { alarm ->
                val next = NextTriggerCalculator.nextTriggerFor(alarm, now)
                val slug = if (alarm.exposeHaSensor) alarm.sensorSlug() else null
                AlarmUiItem(
                    alarm = alarm,
                    nextTriggerText = next?.let { formatter.format(it) },
                    haSensorEntityId = slug?.let { "sensor.${entityPrefix}_next_alarm_$it" }
                )
            }

        val activeSnooze = base.runtime.snoozeUntil?.takeIf { it.isAfter(now) }
        val ringState = when {
            base.session != null -> base.session.ringState
            activeSnooze != null -> RingState.SNOOZED
            else -> RingState.IDLE
        }

        MainUiState(
            alarms = items,
            nextAlarmText = summary.nextAlarm?.let { formatter.format(it) },
            exposedSensorCount = summary.exposedAlarms.size,
            maxExposedSensors = Alarm.MAX_EXPOSED_HA_SENSORS,
            snoozeUntilText = activeSnooze?.let { formatter.format(it) },
            snoozeCount = base.session?.snoozeCount ?: base.runtime.snoozeCount,
            ringState = ringState,
            permissions = healthChecker.permissions(),
            networkType = healthChecker.networkType(),
            settings = base.settings,
            lastSyncStatus = status.syncStatus,
            lastHeartbeatText = status.heartbeat?.let { formatter.format(it) },
            testConnectionStatus = status.connStatus
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = MainUiState(
            permissions = healthChecker.permissions(),
            networkType = healthChecker.networkType(),
            settings = coordinator.settings.value
        )
    )

    val ringingUiState: StateFlow<RingingUiState> = combine(
        coordinator.activeSession,
        coordinator.settings
    ) { session, settings ->
        RingingUiState(
            session = session,
            isRinging = session != null,
            use24HourFormat = settings.use24HourFormat,
            showSeconds = settings.showSeconds,
            volumeButtonAction = settings.volumeButtonAction,
            powerButtonAction = settings.powerButtonAction
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = RingingUiState(
            session = coordinator.activeSession.value,
            isRinging = coordinator.activeSession.value != null,
            use24HourFormat = coordinator.settings.value.use24HourFormat,
            showSeconds = coordinator.settings.value.showSeconds,
            volumeButtonAction = coordinator.settings.value.volumeButtonAction,
            powerButtonAction = coordinator.settings.value.powerButtonAction
        )
    )

    override fun upsertAlarm(alarm: Alarm) {
        viewModelScope.launch {
            val normalized = if (alarm.id.isBlank()) {
                alarm.copy(id = "alarm_${UUID.randomUUID().toString().take(8)}")
            } else {
                alarm
            }
            coordinator.upsertAlarm(normalized)
        }
    }

    override fun deleteAlarm(alarmId: String) {
        viewModelScope.launch {
            coordinator.deleteAlarm(alarmId)
        }
    }

    override fun toggleAlarm(alarmId: String, enabled: Boolean) {
        viewModelScope.launch {
            coordinator.toggleAlarm(alarmId, enabled)
        }
    }

    override fun updateSettings(settings: WakeBoxSettings) {
        viewModelScope.launch {
            coordinator.updateSettings(settings)
        }
    }

    override fun previewRingtone(ringtoneUri: String?, volumePct: Int) {
        coordinator.previewRingtone(ringtoneUri, volumePct)
    }

    override fun stopPreview() {
        coordinator.stopPreview()
    }

    override fun testMqttConnection() {
        viewModelScope.launch {
            testConnectionStatus.value = "Testing connection..."
            val res = app.haBridge.testConnection(coordinator.settings.value)
            testConnectionStatus.value = res.fold(
                onSuccess = { it },
                onFailure = { "Failed: ${it.message ?: "unknown error"}" }
            )
        }
    }

    override fun publishDiscovery() {
        viewModelScope.launch {
            coordinator.publishDiscovery()
        }
    }

    override fun sendHeartbeatNow() {
        viewModelScope.launch {
            coordinator.sendHeartbeat(includeDiscovery = true)
            refreshTick.value++
        }
    }

    override fun syncNow() {
        viewModelScope.launch {
            coordinator.pullAndApplyRemoteCommands()
            coordinator.syncAlarmsAndPublish()
        }
    }

    override fun snoozeActiveAlarm() {
        viewModelScope.launch {
            coordinator.snooze()
        }
    }

    override fun dismissActiveAlarm() {
        viewModelScope.launch {
            coordinator.dismiss("user_swipe")
        }
    }

    override fun handleHardwareButton(isPowerButton: Boolean) {
        val settings = coordinator.settings.value
        val action = if (isPowerButton) settings.powerButtonAction else settings.volumeButtonAction
        when (action) {
            HardwareButtonAction.SNOOZE -> snoozeActiveAlarm()
            HardwareButtonAction.SILENCE_LOCAL -> coordinator.silenceLocalOnly()
            HardwareButtonAction.IGNORE -> Unit
        }
    }

    override fun refreshHealth() {
        refreshTick.value++
        viewModelScope.launch {
            coordinator.pullAndApplyRemoteCommands()
        }
    }

    private data class Quad(
        val alarms: List<Alarm>,
        val settings: WakeBoxSettings,
        val runtime: com.wakebox.app.model.RuntimeAlarmState,
        val session: com.wakebox.app.model.ActiveRingingSession?
    )

    private data class StatusQuad(
        val syncStatus: String,
        val heartbeat: ZonedDateTime?,
        val connStatus: String?
    )
}
