package com.wakebox.app.contract

import com.wakebox.app.model.ActiveRingingSession
import com.wakebox.app.model.Alarm
import com.wakebox.app.model.HardwareButtonAction
import com.wakebox.app.model.NetworkType
import com.wakebox.app.model.PermissionSnapshot
import com.wakebox.app.model.RingState
import com.wakebox.app.model.WakeBoxSettings
import com.wakebox.app.model.WakeTimer
import java.time.ZonedDateTime

data class TimerUiItem(
    val timer: WakeTimer,
    val haSensorEntityId: String? = null
)

data class AlarmUiItem(
    val alarm: Alarm,
    val nextTriggerText: String?,
    val haSensorEntityId: String? = null,
    val isNextSkipped: Boolean = false
)

data class MainUiState(
    val alarms: List<AlarmUiItem> = emptyList(),
    val timers: List<TimerUiItem> = emptyList(),
    val exposedTimerSensorCount: Int = 0,
    val nextAlarmText: String? = null,
    val nextAlarmAt: ZonedDateTime? = null,
    val exposedSensorCount: Int = 0,
    val maxExposedSensors: Int = Alarm.MAX_EXPOSED_HA_SENSORS,
    val snoozeUntilText: String? = null,
    val snoozeCount: Int = 0,
    val ringState: RingState = RingState.IDLE,
    val permissions: PermissionSnapshot = PermissionSnapshot(
        exactAlarm = false,
        fullScreenIntent = false,
        notifications = false,
        batteryOptExempt = false
    ),
    val networkType: NetworkType = NetworkType.NONE,
    val settings: WakeBoxSettings = WakeBoxSettings(),
    val lastSyncStatus: String = "",
    val lastHeartbeatText: String? = null,
    val testConnectionStatus: String? = null
)

data class RingingUiState(
    val session: ActiveRingingSession? = null,
    val isRinging: Boolean = false,
    val use24HourFormat: Boolean = false,
    val showSeconds: Boolean = true,
    val volumeButtonAction: HardwareButtonAction = HardwareButtonAction.SNOOZE,
    val powerButtonAction: HardwareButtonAction = HardwareButtonAction.IGNORE
)

interface WakeBoxActions {
    fun upsertAlarm(alarm: Alarm)
    fun deleteAlarm(alarmId: String)
    fun toggleAlarm(alarmId: String, enabled: Boolean)
    fun toggleSkipNext(alarmId: String)
    /** Create (`id = ""`) or edit a timer preset; `startNow` immediately starts the countdown. */
    fun upsertTimer(timer: WakeTimer, startNow: Boolean = false)
    fun deleteTimer(timerId: String)
    fun startTimer(timerId: String)
    fun pauseTimer(timerId: String)
    fun resumeTimer(timerId: String)
    fun cancelTimer(timerId: String)
    fun addTimerMinutes(timerId: String, minutes: Int)
    fun testRing()
    fun exportBackupJson(): String
    fun importBackupJson(rawJson: String, onResult: (String) -> Unit)
    fun updateSettings(settings: WakeBoxSettings)
    fun previewRingtone(ringtoneUri: String?, volumePct: Int)
    fun stopPreview()
    fun testMqttConnection()
    fun publishDiscovery()
    fun sendHeartbeatNow()
    fun syncNow()
    fun snoozeActiveAlarm()
    fun dismissActiveAlarm()
    fun handleHardwareButton(isPowerButton: Boolean)
    fun refreshHealth()
}
