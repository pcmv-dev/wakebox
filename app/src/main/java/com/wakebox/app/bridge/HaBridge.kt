package com.wakebox.app.bridge

import com.wakebox.app.model.AlarmEventPayload
import com.wakebox.app.model.ExposedAlarmSensor
import com.wakebox.app.model.ExposedTimerSensor
import com.wakebox.app.model.HealthSnapshot
import com.wakebox.app.model.RemoteAlarmCommand
import com.wakebox.app.model.StateSnapshotPayload
import com.wakebox.app.model.WakeBoxSettings

sealed interface HandshakeResult {
    data class Acked(val reason: String) : HandshakeResult
    data class Nacked(val reason: String) : HandshakeResult
    data object TimedOut : HandshakeResult
    data class BrokerUnreachable(val error: String) : HandshakeResult
}

/**
 * Boundary between WakeBox's local alarm engine and Home Assistant.
 * MQTT Auto-Discovery is the primary implementation; a custom HA integration can swap in cleanly here.
 */
interface HaBridge {
    suspend fun publishDiscovery(
        settings: WakeBoxSettings,
        appVersion: String,
        exposedAlarms: List<ExposedAlarmSensor> = emptyList(),
        removedExposedSlugs: List<String> = emptyList(),
        exposedTimers: List<ExposedTimerSensor> = emptyList(),
        removedTimerSlugs: List<String> = emptyList()
    ): Result<Unit>
    suspend fun clearDiscovery(
        settings: WakeBoxSettings,
        alarmSlugs: List<String> = emptyList(),
        timerSlugs: List<String> = emptyList()
    ): Result<Unit> = Result.success(Unit)
    suspend fun publishState(settings: WakeBoxSettings, state: StateSnapshotPayload): Result<Unit>
    suspend fun publishHealth(settings: WakeBoxSettings, health: HealthSnapshot): Result<Unit>
    suspend fun runRingHandshake(
        settings: WakeBoxSettings,
        ringEvent: AlarmEventPayload,
        statePayload: StateSnapshotPayload,
        ackTimeoutMs: Long
    ): HandshakeResult

    suspend fun publishEventWithRetry(
        settings: WakeBoxSettings,
        event: AlarmEventPayload,
        statePayload: StateSnapshotPayload,
        retryWindowMs: Long = 10_000L
    ): Result<Unit>

    suspend fun testConnection(settings: WakeBoxSettings): Result<String>

    /**
     * Passes each pending command payload to [apply] and removes it from the broker only after
     * [apply] returns. [cleared] is called once the removal has been sent.
     */
    suspend fun consumeCommands(
        settings: WakeBoxSettings,
        apply: suspend (payload: String, commands: List<RemoteAlarmCommand>) -> Unit,
        cleared: suspend () -> Unit
    ): Result<Unit> = Result.success(Unit)
}
