package com.wakebox.app.contract

import android.app.Application
import android.content.Intent
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.wakebox.app.WakeBoxApplication
import com.wakebox.app.engine.AlarmCoordinator
import com.wakebox.app.engine.NextTriggerCalculator
import com.wakebox.app.service.AlarmForegroundService
import com.wakebox.app.service.AlarmReceiver
import com.wakebox.app.service.WakeLockHolder
import com.wakebox.app.model.Alarm
import com.wakebox.app.model.HardwareButtonAction
import com.wakebox.app.model.RingState
import com.wakebox.app.model.WakeBoxSettings
import com.wakebox.app.model.WakeTimer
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
        coordinator.activeSession,
        coordinator.timers
    ) { alarms, settings, runtime, session, timers ->
        Quad(alarms, settings, runtime, session, timers)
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
                val slug = if (alarm.haEnabled) alarm.sensorSlug() else null
                AlarmUiItem(
                    alarm = alarm,
                    nextTriggerText = next?.let { formatter.format(it) },
                    haSensorEntityId = slug?.let { "sensor.${entityPrefix}_next_alarm_$it" },
                    isNextSkipped = NextTriggerCalculator.isNextSkipped(alarm, now)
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
            timers = base.timers.map { timer ->
                val slug = if (timer.haEnabled) timer.sensorSlug() else null
                TimerUiItem(timer = timer, haSensorEntityId = slug?.let { "sensor.${entityPrefix}_timer_$it" })
            },
            exposedTimerSensorCount = base.timers.count { it.haEnabled },
            nextAlarmText = summary.nextAlarm?.let { formatter.format(it) },
            nextAlarmAt = summary.nextAlarm,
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

    override fun toggleSkipNext(alarmId: String) {
        viewModelScope.launch { coordinator.toggleSkipNext(alarmId) }
    }

    override fun addTimerMinutes(timerId: String, minutes: Int) {
        viewModelScope.launch { coordinator.addTimerTime(timerId, minutes * 60L) }
    }

    override fun testRing() {
        WakeLockHolder.acquire(app)
        val intent = Intent(app, AlarmForegroundService::class.java).apply {
            action = AlarmForegroundService.ACTION_START_ALARM
            putExtra(AlarmReceiver.EXTRA_ALARM_ID, AlarmCoordinator.TEST_RING_ID)
            putExtra(AlarmReceiver.EXTRA_IS_SNOOZE, false)
            putExtra(AlarmReceiver.EXTRA_SCHEDULED_AT_MILLIS, System.currentTimeMillis())
        }
        ContextCompat.startForegroundService(app, intent)
    }

    override fun exportBackupJson(): String = coordinator.exportBackupJson()

    override fun importBackupJson(rawJson: String, onResult: (String) -> Unit) {
        viewModelScope.launch {
            val res = coordinator.importBackupJson(rawJson)
            onResult(res.fold(onSuccess = { it }, onFailure = { "Import failed: ${it.message ?: "invalid backup"}" }))
        }
    }

    override fun upsertTimer(timer: WakeTimer, startNow: Boolean) {
        viewModelScope.launch {
            val normalized = if (timer.id.isBlank()) {
                timer.copy(id = "${WakeTimer.ID_PREFIX}${UUID.randomUUID().toString().take(8)}")
            } else {
                timer
            }
            coordinator.upsertTimer(normalized)
            if (startNow) coordinator.startTimer(normalized.id)
        }
    }

    override fun deleteTimer(timerId: String) {
        viewModelScope.launch { coordinator.deleteTimer(timerId) }
    }

    override fun startTimer(timerId: String) {
        viewModelScope.launch { coordinator.startTimer(timerId) }
    }

    override fun pauseTimer(timerId: String) {
        viewModelScope.launch { coordinator.pauseTimer(timerId) }
    }

    override fun resumeTimer(timerId: String) {
        viewModelScope.launch { coordinator.resumeTimer(timerId) }
    }

    override fun cancelTimer(timerId: String) {
        viewModelScope.launch { coordinator.cancelTimer(timerId) }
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
        // App scope: the ringing screen closes at once, which would cancel its own scope mid-send.
        app.appScope.launch {
            coordinator.snooze()
        }
    }

    override fun dismissActiveAlarm() {
        // App scope: the ringing screen closes at once, which would cancel its own scope mid-send.
        app.appScope.launch {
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
        val session: com.wakebox.app.model.ActiveRingingSession?,
        val timers: List<WakeTimer>
    )

    private data class StatusQuad(
        val syncStatus: String,
        val heartbeat: ZonedDateTime?,
        val connStatus: String?
    )
}
