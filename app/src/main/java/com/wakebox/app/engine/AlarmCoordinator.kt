package com.wakebox.app.engine

import android.util.Log
import com.wakebox.app.BuildConfig
import com.wakebox.app.bridge.HaBridge
import com.wakebox.app.bridge.HandshakeResult
import com.wakebox.app.data.BackupJson
import com.wakebox.app.data.ContractJson
import com.wakebox.app.data.WakeBoxRepository
import com.wakebox.app.service.NoopTimerNotifier
import com.wakebox.app.service.TimerNotifier
import com.wakebox.app.model.ActiveRingingSession
import com.wakebox.app.model.Alarm
import com.wakebox.app.model.AlarmAudioMode
import com.wakebox.app.model.AlarmEventPayload
import com.wakebox.app.model.AlarmEventType
import com.wakebox.app.model.AudioSource
import com.wakebox.app.model.ExposedAlarmSensor
import com.wakebox.app.model.ExposedTimerSensor
import com.wakebox.app.model.HealthSnapshot
import com.wakebox.app.model.NetworkType
import com.wakebox.app.model.RemoteAlarmCommand
import com.wakebox.app.model.RingKind
import com.wakebox.app.model.RingState
import com.wakebox.app.model.RuntimeAlarmState
import com.wakebox.app.model.StateSnapshotPayload
import com.wakebox.app.model.TimerStatus
import com.wakebox.app.model.WakeBoxSettings
import com.wakebox.app.model.WakeTimer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID

class AlarmCoordinator(
    private val repository: WakeBoxRepository,
    private val scheduler: AlarmScheduler,
    private val audioController: AlarmAudioController,
    private val haBridge: HaBridge,
    private val healthChecker: PermissionHealthChecker,
    private val scope: CoroutineScope,
    private val clock: Clock = Clock.systemDefaultZone(),
    private val mediaServer: RingtoneMediaServer = NoopRingtoneMediaServer,
    private val timerNotifier: TimerNotifier = NoopTimerNotifier,
    private val outbox: EventOutbox = NoopEventOutbox
) {
    private val stateMutex = Mutex()
    /** Held across every read-modify-write of the alarm and timer lists. Never held during network I/O. */
    private val editMutex = Mutex()
    /** One command poll at a time, so two cannot apply the same message. */
    private val commandMutex = Mutex()
    private var handshakeJob: Job? = null
    private var escalationJob: Job? = null

    private val _activeSession = MutableStateFlow<ActiveRingingSession?>(null)
    val activeSession: StateFlow<ActiveRingingSession?> = _activeSession.asStateFlow()

    private val _lastSyncStatus = MutableStateFlow("Not synced yet")
    val lastSyncStatus: StateFlow<String> = _lastSyncStatus.asStateFlow()

    private val _lastHeartbeatAt = MutableStateFlow<ZonedDateTime?>(null)
    val lastHeartbeatAt: StateFlow<ZonedDateTime?> = _lastHeartbeatAt.asStateFlow()

    val alarms: StateFlow<List<Alarm>> = repository.alarms
    val settings: StateFlow<WakeBoxSettings> = repository.settings
    val runtimeState: StateFlow<RuntimeAlarmState> = repository.runtimeState
    val timers: StateFlow<List<WakeTimer>> = repository.timers

    // ---- Timers -------------------------------------------------------------------------

    suspend fun upsertTimer(timer: WakeTimer) = editTimers { all ->
        val current = all.toMutableList()
        val clamped = timer.copy(
            durationSeconds = timer.durationSeconds.coerceIn(WakeTimer.MIN_DURATION_SECONDS, WakeTimer.MAX_DURATION_SECONDS),
            exposeHaSensor = timer.haEnabled
        )
        val haCapReached = clamped.haEnabled &&
            current.count { it.id != clamped.id && it.haEnabled } >= WakeTimer.MAX_EXPOSED_HA_SENSORS
        val validated = if (haCapReached) {
            clamped.copy(
                haEnabled = false,
                exposeHaSensor = false,
                audioMode = if (clamped.audioMode == AlarmAudioMode.HA_REMOTE_WITH_FALLBACK) {
                    AlarmAudioMode.PHONE_LOCAL
                } else {
                    clamped.audioMode
                }
            )
        } else {
            clamped
        }
        val idx = current.indexOfFirst { it.id == validated.id }
        if (idx >= 0) {
            // Editing never silently changes a running/paused countdown.
            val existing = current[idx]
            current[idx] = validated.copy(
                endsAt = existing.endsAt,
                pausedRemainingSeconds = existing.pausedRemainingSeconds
            )
        } else {
            current.add(validated)
        }
        current
    }

    suspend fun deleteTimer(timerId: String) {
        scheduler.cancelTimer(timerId)
        editTimers { all -> all.filterNot { it.id == timerId } }
    }

    suspend fun startTimer(timerId: String) {
        val now = ZonedDateTime.now(clock)
        updateTimer(timerId) { it.copy(endsAt = now.plusSeconds(it.durationSeconds), pausedRemainingSeconds = null) }
    }

    suspend fun pauseTimer(timerId: String) {
        val now = ZonedDateTime.now(clock)
        updateTimer(timerId) { t ->
            if (t.status != TimerStatus.RUNNING) t
            else t.copy(endsAt = null, pausedRemainingSeconds = t.remainingSeconds(now).coerceAtLeast(1L))
        }
    }

    suspend fun resumeTimer(timerId: String) {
        val now = ZonedDateTime.now(clock)
        updateTimer(timerId) { t ->
            val remaining = t.pausedRemainingSeconds ?: return@updateTimer t
            t.copy(endsAt = now.plusSeconds(remaining), pausedRemainingSeconds = null)
        }
    }

    /** Stops a running/paused timer and resets it to its full duration. */
    suspend fun cancelTimer(timerId: String) {
        scheduler.cancelTimer(timerId)
        updateTimer(timerId) { it.copy(endsAt = null, pausedRemainingSeconds = null) }
    }

    /** Adds [extraSeconds] to a running or paused timer (starts an idle timer with base+extra). */
    suspend fun addTimerTime(timerId: String, extraSeconds: Long) {
        val now = ZonedDateTime.now(clock)
        updateTimer(timerId) { t ->
            when (t.status) {
                TimerStatus.RUNNING -> {
                    val base = t.endsAt?.takeIf { it.isAfter(now) } ?: now
                    t.copy(endsAt = base.plusSeconds(extraSeconds), pausedRemainingSeconds = null)
                }
                TimerStatus.PAUSED -> {
                    val cur = t.pausedRemainingSeconds ?: t.durationSeconds
                    t.copy(pausedRemainingSeconds = (cur + extraSeconds).coerceAtLeast(1L))
                }
                TimerStatus.IDLE -> {
                    t.copy(endsAt = now.plusSeconds(t.durationSeconds + extraSeconds), pausedRemainingSeconds = null)
                }
            }
        }
    }

    /** Toggles skipping the next scheduled occurrence of a repeating alarm. */
    suspend fun toggleSkipNext(alarmId: String) {
        val now = ZonedDateTime.now(clock)
        editAlarms { current -> skipNextToggled(current, alarmId, now) }
    }

    private fun skipNextToggled(current: List<Alarm>, alarmId: String, now: ZonedDateTime): List<Alarm>? {
        val target = current.firstOrNull { it.id == alarmId } ?: return null
        if (!target.enabled || target.daysOfWeek.isEmpty()) return null
        val currentlySkipped = NextTriggerCalculator.isNextSkipped(target, now)
        val updatedAlarm = if (currentlySkipped) {
            target.copy(skippedTriggerEpochMillis = null)
        } else {
            val next = NextTriggerCalculator.nextTriggerFor(target.copy(skippedTriggerEpochMillis = null), now)
                ?: return null
            target.copy(skippedTriggerEpochMillis = next.toInstant().toEpochMilli())
        }
        return current.map { if (it.id == alarmId) updatedAlarm else it }
    }

    fun exportBackupJson(): String =
        BackupJson.encodeBackup(
            settings = repository.settings.value,
            alarms = repository.alarms.value,
            timers = repository.timers.value
        )

    suspend fun importBackupJson(rawJson: String): Result<String> {
        val decoded = BackupJson.decodeBackup(rawJson, repository.settings.value.normalizedDeviceId())
        val backup = decoded.getOrElse { return Result.failure(it) }
        editMutex.withLock {
            repository.alarms.value.forEach { scheduler.cancelAlarm(it.id) }
            repository.timers.value.forEach { scheduler.cancelTimer(it.id) }
            repository.updateSettings(backup.settings)
            repository.saveAlarms(backup.alarms)
            repository.saveTimers(backup.timers)
            timerNotifier.sync(backup.timers)
        }
        syncAlarmsAndPublish()
        return Result.success("Restored ${backup.alarms.size} alarms, ${backup.timers.size} timers, and settings")
    }

    private suspend fun updateTimer(timerId: String, transform: (WakeTimer) -> WakeTimer) = editTimers { current ->
        if (current.none { it.id == timerId }) null
        else current.map { if (it.id == timerId) transform(it) else it }
    }

    /** Saves the result of [transform] (null means no change), then syncs outside the lock. */
    private suspend fun editTimers(transform: (List<WakeTimer>) -> List<WakeTimer>?) {
        editMutex.withLock {
            val next = transform(repository.timers.value) ?: return
            repository.saveTimers(next)
            timerNotifier.sync(next)
        }
        syncAlarmsAndPublish()
    }

    private suspend fun editAlarms(transform: (List<Alarm>) -> List<Alarm>?) {
        editMutex.withLock {
            val next = transform(repository.alarms.value) ?: return
            repository.saveAlarms(next)
        }
        syncAlarmsAndPublish()
    }

    suspend fun saveAlarms(alarms: List<Alarm>) = editAlarms { alarms }

    suspend fun upsertAlarm(alarm: Alarm) = editAlarms { all ->
        val current = all.toMutableList()
        val synced = alarm.copy(exposeHaSensor = alarm.haEnabled)
        val haCapReached = synced.haEnabled &&
            current.count { it.id != synced.id && it.haEnabled } >= Alarm.MAX_EXPOSED_HA_SENSORS
        val validatedAlarm = if (haCapReached) {
            synced.copy(
                haEnabled = false,
                exposeHaSensor = false,
                audioMode = if (synced.audioMode == AlarmAudioMode.HA_REMOTE_WITH_FALLBACK) {
                    AlarmAudioMode.PHONE_LOCAL
                } else {
                    synced.audioMode
                }
            )
        } else {
            synced
        }
        val idx = current.indexOfFirst { it.id == validatedAlarm.id }
        if (idx >= 0) current[idx] = validatedAlarm else current.add(validatedAlarm)
        current
    }

    suspend fun deleteAlarm(alarmId: String) {
        scheduler.cancelAlarm(alarmId)
        editAlarms { all -> all.filterNot { it.id == alarmId } }
    }

    suspend fun toggleAlarm(alarmId: String, enabled: Boolean) = editAlarms { all ->
        all.map { if (it.id == alarmId) it.copy(enabled = enabled) else it }
    }

    suspend fun updateSettings(newSettings: WakeBoxSettings) {
        val prev = repository.settings.value
        repository.updateSettings(newSettings)
        if (prev.publishHaDiscovery && !newSettings.publishHaDiscovery) {
            val runtime = repository.runtimeState.value
            val alarmSlugs = (runtime.publishedExposedSlugs + repository.alarms.value.mapNotNull { it.sensorSlug() }).distinct()
            val timerSlugs = (runtime.publishedTimerSlugs + repository.timers.value.mapNotNull { it.sensorSlug() }).distinct()
            if (canReachMqtt(newSettings, healthChecker.networkType())) {
                haBridge.clearDiscovery(newSettings, alarmSlugs, timerSlugs)
            }
            repository.updateRuntimeState(
                runtime.copy(
                    lastPublishedDiscoveryHash = "",
                    publishedExposedSlugs = emptySet(),
                    publishedTimerSlugs = emptySet()
                )
            )
        }
        syncAlarmsAndPublish()
    }

    private fun computeDiscoveryHash(
        settings: WakeBoxSettings,
        exposedAlarms: List<ExposedAlarmSensor>,
        exposedTimers: List<ExposedTimerSensor>
    ): String {
        val deviceId = settings.normalizedDeviceId()
        val entityPrefix = settings.normalizedEntityPrefix()
        val parts = buildString {
            append(
                ContractJson.encodeDiscovery(
                    deviceId = deviceId,
                    appVersion = BuildConfig.VERSION_NAME,
                    deviceName = settings.deviceName,
                    entityPrefix = entityPrefix
                )
            )
            exposedAlarms.sortedBy { it.slug }.forEach { exposed ->
                append('\n')
                append(
                    ContractJson.encodeExposedAlarmDiscovery(
                        deviceId = deviceId,
                        appVersion = BuildConfig.VERSION_NAME,
                        exposed = exposed,
                        deviceName = settings.deviceName,
                        entityPrefix = entityPrefix
                    )
                )
            }
            exposedTimers.sortedBy { it.slug }.forEach { exposed ->
                append('\n')
                append(
                    ContractJson.encodeExposedTimerDiscovery(
                        deviceId = deviceId,
                        appVersion = BuildConfig.VERSION_NAME,
                        exposed = exposed,
                        deviceName = settings.deviceName,
                        entityPrefix = entityPrefix
                    )
                )
            }
        }
        return ContractJson.discoveryFingerprint(parts)
    }

    private suspend fun ensureDiscoveryUpToDate(
        settings: WakeBoxSettings,
        exposedAlarms: List<ExposedAlarmSensor>,
        exposedTimers: List<ExposedTimerSensor>,
        force: Boolean = false
    ): Pair<Boolean, Result<Unit>?> {
        if (!settings.publishHaDiscovery) {
            return false to null
        }
        val hash = computeDiscoveryHash(settings, exposedAlarms, exposedTimers)
        val runtime = repository.runtimeState.value
        val currentSlugs = exposedAlarms.map { it.slug }.toSet()
        val removedSlugs = (runtime.publishedExposedSlugs - currentSlugs).sorted()
        val currentTimerSlugs = exposedTimers.map { it.slug }.toSet()
        val removedTimerSlugs = (runtime.publishedTimerSlugs - currentTimerSlugs).sorted()
        if (!force && hash == runtime.lastPublishedDiscoveryHash && removedSlugs.isEmpty() && removedTimerSlugs.isEmpty()) {
            return false to null
        }
        val res = haBridge.publishDiscovery(
            settings,
            BuildConfig.VERSION_NAME,
            exposedAlarms,
            removedSlugs,
            exposedTimers,
            removedTimerSlugs
        )
        if (res.isSuccess) {
            repository.updateRuntimeState(
                repository.runtimeState.value.copy(
                    lastPublishedDiscoveryHash = hash,
                    publishedExposedSlugs = currentSlugs,
                    publishedTimerSlugs = currentTimerSlugs
                )
            )
        }
        return true to res
    }

    suspend fun pullAndApplyRemoteCommands(): Int = commandMutex.withLock {
        val curSettings = repository.settings.value
        if (!canReachMqtt(curSettings, healthChecker.networkType())) return@withLock 0
        var count = 0
        var batchProcessed = false
        haBridge.consumeCommands(
            settings = curSettings,
            apply = { payload, cmds ->
                val hash = ContractJson.discoveryFingerprint(payload)
                // Already applied if an earlier poll saved it but could not clear it.
                if (hash != repository.runtimeState.value.appliedCommandHash) {
                    if (cmds.isNotEmpty() || payload.isNotBlank()) batchProcessed = true
                    editMutex.withLock { applyCommands(cmds) }
                    repository.updateRuntimeState(repository.runtimeState.value.copy(appliedCommandHash = hash))
                    count += cmds.size
                }
            },
            cleared = {
                repository.updateRuntimeState(repository.runtimeState.value.copy(appliedCommandHash = null))
            }
        )
        if (batchProcessed) syncAlarmsAndPublish()
        count
    }

    /** Saves the edits in [cmds] and returns whether anything changed. Call with [editMutex] held. */
    private suspend fun applyCommands(cmds: List<RemoteAlarmCommand>): Boolean {
        val now = ZonedDateTime.now(clock)
        val updatedAlarms = repository.alarms.value.toMutableList()
        val updatedTimers = repository.timers.value.toMutableList()
        var alarmsChanged = false
        var timersChanged = false

        for (cmd in cmds) {
            val idx = findAlarmTarget(cmd, updatedAlarms)
            val timerIdx = findTimerTarget(cmd, updatedTimers)

            when (cmd.action) {
                "toggle_alarm" -> {
                    if (idx >= 0 && cmd.enabled != null) {
                        val cur = updatedAlarms[idx]
                        if (cur.enabled != cmd.enabled) {
                            updatedAlarms[idx] = cur.copy(enabled = cmd.enabled)
                            alarmsChanged = true
                        }
                    }
                }

                "skip_next" -> {
                    if (idx >= 0) {
                        val cur = updatedAlarms[idx]
                        val wantSkip = cmd.skipNext ?: !NextTriggerCalculator.isNextSkipped(cur, now)
                        val newSkipMillis = if (wantSkip && cur.enabled && cur.daysOfWeek.isNotEmpty()) {
                            NextTriggerCalculator.nextTriggerFor(cur.copy(skippedTriggerEpochMillis = null), now)
                                ?.toInstant()?.toEpochMilli()
                        } else {
                            null
                        }
                        if (cur.skippedTriggerEpochMillis != newSkipMillis) {
                            updatedAlarms[idx] = cur.copy(skippedTriggerEpochMillis = newSkipMillis)
                            alarmsChanged = true
                        }
                    }
                }

                "upsert_alarm" -> {
                    if (idx >= 0) {
                        val cur = updatedAlarms[idx]
                        val nextHaEnabled = cmd.haEnabled ?: cur.haEnabled
                        val nextAudioMode = cmd.audioMode ?: cur.audioMode
                        val nextDays = cmd.days ?: cur.daysOfWeek
                        val baseNext = cur.copy(
                            hour = cmd.hour?.coerceIn(0, 23) ?: cur.hour,
                            minute = cmd.minute?.coerceIn(0, 59) ?: cur.minute,
                            enabled = cmd.enabled ?: cur.enabled,
                            label = cmd.label ?: cur.label,
                            daysOfWeek = nextDays,
                            haEnabled = nextHaEnabled,
                            exposeHaSensor = nextHaEnabled,
                            audioMode = nextAudioMode,
                            snoozeMinutes = cmd.snoozeMinutes?.coerceIn(1, 60) ?: cur.snoozeMinutes,
                            escalationMinutes = cmd.escalationMinutes?.coerceIn(1, 30) ?: cur.escalationMinutes
                        )
                        val next = when (cmd.skipNext) {
                            true -> {
                                val nextTrigger = if (baseNext.enabled && baseNext.daysOfWeek.isNotEmpty()) {
                                    NextTriggerCalculator.nextTriggerFor(baseNext.copy(skippedTriggerEpochMillis = null), now)
                                        ?.toInstant()?.toEpochMilli()
                                } else null
                                baseNext.copy(skippedTriggerEpochMillis = nextTrigger)
                            }
                            false -> baseNext.copy(skippedTriggerEpochMillis = null)
                            null -> baseNext
                        }
                        if (next != cur) {
                            updatedAlarms[idx] = next
                            alarmsChanged = true
                        }
                    } else if (cmd.hour != null) {
                        val haEnabled = cmd.haEnabled ?: (cmd.targetSlug != null)
                        val newAlarm = Alarm(
                            id = cmd.targetAlarmId ?: "alarm_${UUID.randomUUID().toString().take(8)}",
                            hour = cmd.hour.coerceIn(0, 23),
                            minute = cmd.minute?.coerceIn(0, 59) ?: 0,
                            label = cmd.label ?: "Alarm",
                            enabled = cmd.enabled ?: true,
                            daysOfWeek = cmd.days ?: emptySet(),
                            haEnabled = haEnabled,
                            exposeHaSensor = haEnabled,
                            audioMode = cmd.audioMode ?: if (haEnabled) AlarmAudioMode.HA_REMOTE_WITH_FALLBACK else AlarmAudioMode.PHONE_LOCAL,
                            snoozeMinutes = cmd.snoozeMinutes?.coerceIn(1, 60) ?: 9,
                            escalationMinutes = cmd.escalationMinutes?.coerceIn(1, 30) ?: 3
                        )
                        updatedAlarms.add(newAlarm)
                        alarmsChanged = true
                    }
                }

                "delete_alarm" -> {
                    if (idx >= 0) {
                        val removed = updatedAlarms.removeAt(idx)
                        scheduler.cancelAlarm(removed.id)
                        alarmsChanged = true
                    }
                }

                "timer_start" -> {
                    if (timerIdx >= 0) {
                        val cur = updatedTimers[timerIdx]
                        val dur = cmd.durationSeconds?.coerceIn(WakeTimer.MIN_DURATION_SECONDS, WakeTimer.MAX_DURATION_SECONDS)
                            ?: if (cur.status == TimerStatus.PAUSED) (cur.pausedRemainingSeconds ?: cur.durationSeconds) else cur.durationSeconds
                        val next = cur.copy(
                            durationSeconds = cmd.durationSeconds?.coerceIn(WakeTimer.MIN_DURATION_SECONDS, WakeTimer.MAX_DURATION_SECONDS)
                                ?: cur.durationSeconds,
                            endsAt = now.plusSeconds(dur),
                            pausedRemainingSeconds = null
                        )
                        if (next != cur) {
                            updatedTimers[timerIdx] = next
                            timersChanged = true
                        }
                    } else if (cmd.durationSeconds != null) {
                        val dur = cmd.durationSeconds.coerceIn(WakeTimer.MIN_DURATION_SECONDS, WakeTimer.MAX_DURATION_SECONDS)
                        val haEnabled = cmd.haEnabled ?: (cmd.targetSlug != null)
                        val newTimer = WakeTimer(
                            id = cmd.targetTimerId ?: "${WakeTimer.ID_PREFIX}${UUID.randomUUID().toString().take(8)}",
                            label = cmd.label ?: "Timer",
                            durationSeconds = dur,
                            endsAt = now.plusSeconds(dur),
                            haEnabled = haEnabled,
                            exposeHaSensor = haEnabled,
                            audioMode = cmd.audioMode ?: if (haEnabled) AlarmAudioMode.HA_REMOTE_WITH_FALLBACK else AlarmAudioMode.PHONE_LOCAL
                        )
                        updatedTimers.add(newTimer)
                        timersChanged = true
                    }
                }

                "timer_pause" -> {
                    if (timerIdx >= 0) {
                        val cur = updatedTimers[timerIdx]
                        if (cur.status == TimerStatus.RUNNING) {
                            updatedTimers[timerIdx] = cur.copy(
                                endsAt = null,
                                pausedRemainingSeconds = cur.remainingSeconds(now).coerceAtLeast(1L)
                            )
                            timersChanged = true
                        }
                    }
                }

                "timer_cancel" -> {
                    if (timerIdx >= 0) {
                        val cur = updatedTimers[timerIdx]
                        if (cur.status != TimerStatus.IDLE) {
                            scheduler.cancelTimer(cur.id)
                            updatedTimers[timerIdx] = cur.copy(endsAt = null, pausedRemainingSeconds = null)
                            timersChanged = true
                        }
                    }
                }

                "timer_delete" -> {
                    if (timerIdx >= 0) {
                        val removed = updatedTimers.removeAt(timerIdx)
                        scheduler.cancelTimer(removed.id)
                        timersChanged = true
                    }
                }
            }
        }
        if (alarmsChanged) {
            repository.saveAlarms(updatedAlarms)
        }
        if (timersChanged) {
            repository.saveTimers(updatedTimers)
            timerNotifier.sync(updatedTimers)
        }
        return alarmsChanged || timersChanged
    }

    /**
     * Resolves the alarm a command edits. The target id wins; otherwise the target slug;
     * the label is only used when the command carries neither an id nor a slug.
     */
    private fun findAlarmTarget(cmd: RemoteAlarmCommand, alarms: List<Alarm>): Int {
        if (cmd.targetAlarmId != null) {
            val byId = alarms.indexOfFirst { it.id == cmd.targetAlarmId }
            if (byId >= 0) return byId
            val slug = cmd.targetSlug
            return if (slug != null) alarms.indexOfFirst { it.sensorSlug() == slug } else -1
        }
        val slug = cmd.targetSlug
        if (slug != null) return alarms.indexOfFirst { it.sensorSlug() == slug }
        val label = cmd.label ?: return -1
        return alarms.indexOfFirst { it.label.equals(label, ignoreCase = true) }
    }

    /** Same precedence as [findAlarmTarget], for timers. */
    private fun findTimerTarget(cmd: RemoteAlarmCommand, timers: List<WakeTimer>): Int {
        if (cmd.targetTimerId != null) {
            val byId = timers.indexOfFirst { it.id == cmd.targetTimerId }
            if (byId >= 0) return byId
            val slug = cmd.targetSlug
            return if (slug != null) timers.indexOfFirst { it.sensorSlug() == slug } else -1
        }
        val slug = cmd.targetSlug
        if (slug != null) return timers.indexOfFirst { it.sensorSlug() == slug }
        val label = cmd.label ?: return -1
        return timers.indexOfFirst { it.label.equals(label, ignoreCase = true) }
    }

    suspend fun syncAlarmsAndPublish(): Result<Unit> {
        val now = ZonedDateTime.now(clock)
        scheduler.rescheduleAll(repository.alarms.value, repository.runtimeState.value, now)
        scheduler.rescheduleTimers(repository.timers.value)
        val curSettings = repository.settings.value
        if (curSettings.brokerHost.isBlank()) {
            _lastSyncStatus.value = "Local only (MQTT broker not configured)"
            return Result.success(Unit)
        }
        val statePayload = buildStateSnapshot(now)
        val (_, discoveryRes) = ensureDiscoveryUpToDate(curSettings, statePayload.exposedAlarms, statePayload.exposedTimers)
        val result = haBridge.publishState(curSettings, statePayload)
        _lastSyncStatus.value = when {
            discoveryRes != null && discoveryRes.isFailure ->
                "Discovery sync failed: ${discoveryRes.exceptionOrNull()?.message ?: "unknown"}"
            result.isSuccess -> "Synced state at ${now.toLocalTime().withNano(0)}"
            else -> "Sync failed: ${result.exceptionOrNull()?.message ?: "unknown"}"
        }
        return result
    }

    suspend fun publishDiscovery(): Result<Unit> {
        val curSettings = repository.settings.value
        val now = ZonedDateTime.now(clock)
        val exposed = NextTriggerCalculator.resolveExposedAlarmSensors(repository.alarms.value, now)
        val exposedTimers = NextTriggerCalculator.resolveExposedTimerSensors(repository.timers.value, now)
        val (_, res) = ensureDiscoveryUpToDate(curSettings, exposed, exposedTimers, force = true)
        val finalRes = res ?: Result.success(Unit)
        if (finalRes.isSuccess && curSettings.brokerHost.isNotBlank()) {
            haBridge.publishState(curSettings, buildStateSnapshot(now))
        }
        _lastSyncStatus.value = finalRes.fold(
            onSuccess = { "Discovery published for ${curSettings.normalizedDeviceId()}" },
            onFailure = { "Discovery failed: ${it.message ?: "unknown"}" }
        )
        return finalRes
    }

    suspend fun sendHeartbeat(includeDiscovery: Boolean = false): Result<HealthSnapshot> {
        pullAndApplyRemoteCommands()
        val now = ZonedDateTime.now(clock)
        val curSettings = repository.settings.value
        val alarms = repository.alarms.value
        val summary = NextTriggerCalculator.computeNextAlarms(alarms, now)
        val (attemptedDiscovery, discoveryRes) = ensureDiscoveryUpToDate(
            curSettings,
            summary.exposedAlarms,
            NextTriggerCalculator.resolveExposedTimerSensors(repository.timers.value, now),
            force = includeDiscovery
        )
        if (attemptedDiscovery && discoveryRes?.isSuccess == true && curSettings.brokerHost.isNotBlank()) {
            haBridge.publishState(curSettings, buildStateSnapshot(now))
        }
        val scheduledCount = alarms.count { it.enabled }
        val health = healthChecker.snapshot(scheduledCount, summary.nextAlarm, now)
        val res = haBridge.publishHealth(curSettings, health)
        if (res.isSuccess) {
            _lastHeartbeatAt.value = now
        }
        _lastSyncStatus.value = res.fold(
            onSuccess = { "Heartbeat sent (${health.networkType.wireName})" },
            onFailure = { "Heartbeat failed: ${it.message ?: "unknown"}" }
        )
        return res.map { health }
    }

    /** Bookkeeping around a ring must never stop the ring itself (full disk, system service errors). */
    private inline fun <T> bestEffort(what: String, block: () -> T): T? =
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("WakeBox", "$what failed", e)
            null
        }

    suspend fun onAlarmFired(alarmId: String, isSnooze: Boolean, scheduledAtMillis: Long) {
        val now = ZonedDateTime.now(clock)
        val curSettings = repository.settings.value
        val kind = RingKind.forId(alarmId)
        val storedTimer = if (kind == RingKind.TIMER) repository.timers.value.firstOrNull { it.id == alarmId } else null
        if (storedTimer != null && !isSnooze && storedTimer.status != TimerStatus.IDLE) {
            // The countdown is done: reset to idle so its HA sensor flips to unknown and the
            // card shows the full duration again, ready for the next nap.
            editMutex.withLock {
                val resetTimers = repository.timers.value.map {
                    if (it.id == storedTimer.id) it.copy(endsAt = null, pausedRemainingSeconds = null) else it
                }
                bestEffort("Resetting the timer") { repository.saveTimers(resetTimers) }
                bestEffort("Updating the timer notification") { timerNotifier.sync(resetTimers) }
            }
        }
        // Timers ring through the exact same pipeline as alarms, so project them onto an Alarm.
        val storedAlarm = if (alarmId == TEST_RING_ID) {
            val useHa = curSettings.brokerHost.isNotBlank()
            Alarm(
                id = TEST_RING_ID,
                hour = now.hour,
                minute = now.minute,
                label = "Test Ring",
                enabled = true,
                haEnabled = useHa,
                audioMode = if (useHa) AlarmAudioMode.HA_REMOTE_WITH_FALLBACK else AlarmAudioMode.PHONE_LOCAL,
                snoozeMinutes = 1,
                escalationMinutes = 1
            )
        } else {
            storedTimer?.let { t ->
                Alarm(
                    id = t.id,
                    hour = now.hour,
                    minute = now.minute,
                    label = t.label,
                    enabled = true,
                    haEnabled = t.haEnabled,
                    audioMode = t.audioMode,
                    ringtoneUri = t.ringtoneUri,
                    ringtoneTitle = t.ringtoneTitle,
                    snoozeMinutes = t.snoozeMinutes,
                    escalationMinutes = t.escalationMinutes
                )
            } ?: repository.alarms.value.firstOrNull { it.id == alarmId }
                ?: Alarm(
                    id = alarmId,
                    hour = now.hour,
                    minute = now.minute,
                    label = if (kind == RingKind.TIMER) "Timer" else "Alarm",
                    enabled = true,
                    haEnabled = false,
                    audioMode = AlarmAudioMode.PHONE_LOCAL,
                    snoozeMinutes = curSettings.defaultSnoozeMinutes,
                    escalationMinutes = curSettings.defaultEscalationMinutes
                )
        }

        val scheduledAt = if (scheduledAtMillis > 0L) {
            Instant.ofEpochMilli(scheduledAtMillis).atZone(clock.zone)
        } else {
            now
        }
        val isLateWake = Duration.between(scheduledAt, now).seconds > LATE_WAKE_THRESHOLD_SECONDS
        val snoozeCount = if (isSnooze) repository.runtimeState.value.snoozeCount else 0
        val eventId = generateEventId(now)

        if (isSnooze) {
            bestEffort("Clearing the snooze") {
                repository.updateRuntimeState(
                    repository.runtimeState.value.copy(snoozeAlarmId = null, snoozeUntil = null)
                )
            }
        }
        bestEffort("Rescheduling alarms") {
            scheduler.rescheduleAll(repository.alarms.value, repository.runtimeState.value, now)
        }
        bestEffort("Rescheduling timers") { scheduler.rescheduleTimers(repository.timers.value) }

        val network = bestEffort("Reading the network type") { healthChecker.networkType() } ?: NetworkType.NONE
        val canUseMqtt = canReachMqtt(curSettings, network)
        val mode = storedAlarm.audioMode

        val initialSession = ActiveRingingSession(
            kind = kind,
            alarmId = storedAlarm.id,
            alarmLabel = storedAlarm.label,
            haEnabled = storedAlarm.haEnabled,
            audioMode = mode,
            ringtoneUri = storedAlarm.ringtoneUri,
            eventId = eventId,
            ringState = when {
                mode == AlarmAudioMode.SILENT_VIBRATE_ONLY -> RingState.RINGING
                isLateWake -> RingState.FALLBACK_RINGING
                else -> RingState.RINGING
            },
            audioSource = when {
                mode == AlarmAudioMode.SILENT_VIBRATE_ONLY -> AudioSource.NONE
                mode == AlarmAudioMode.PHONE_LOCAL || isLateWake -> AudioSource.PHONE_LOCAL
                else -> AudioSource.NONE
            },
            scheduledAt = scheduledAt,
            firedAt = now,
            snoozeMinutes = storedAlarm.snoozeMinutes,
            escalationMinutes = storedAlarm.escalationMinutes,
            snoozeCount = snoozeCount,
            handshakeNote = when {
                mode == AlarmAudioMode.SILENT_VIBRATE_ONLY -> "Silent / vibrate mode"
                isLateWake -> "Late wake (>2 min): playing locally"
                mode == AlarmAudioMode.PHONE_LOCAL -> if (storedAlarm.haEnabled) "Playing on phone • notifying HA" else "Playing on phone"
                else -> "Contacting Home Assistant..."
            }
        )

        bestEffort("Dropping the queued event") { outbox.cancelAll() }

        stateMutex.withLock {
            handshakeJob?.cancel()
            escalationJob?.cancel()
            mediaServer.stop()
            _activeSession.value = initialSession
            startEscalationTimerLocked(eventId, storedAlarm.escalationMinutes, curSettings)
        }

        if (mode == AlarmAudioMode.SILENT_VIBRATE_ONLY) {
            audioController.startVibrateOnly()
            if (storedAlarm.haEnabled && canUseMqtt) {
                scope.launch {
                    val event = buildEvent(AlarmEventType.RING, initialSession, snoozeUntil = null, reason = "silent_mode")
                    haBridge.publishEventWithRetry(curSettings, event, buildStateSnapshot(ZonedDateTime.now(clock)), 4_000L)
                }
            }
            return
        }

        if (isLateWake) {
            audioController.startLocalLoop(curSettings.alarmVolumePct, storedAlarm.ringtoneUri)
            if (storedAlarm.haEnabled && canUseMqtt) {
                scope.launch {
                    val event = buildEvent(AlarmEventType.MISSED, initialSession, snoozeUntil = null, reason = "late_wake")
                    haBridge.publishEventWithRetry(curSettings, event, buildStateSnapshot(ZonedDateTime.now(clock)), 4_000L)
                }
            }
            return
        }

        if (mode == AlarmAudioMode.PHONE_LOCAL) {
            audioController.startLocalLoop(curSettings.alarmVolumePct, storedAlarm.ringtoneUri)
            if (storedAlarm.haEnabled && canUseMqtt) {
                scope.launch {
                    val event = buildEvent(AlarmEventType.RING, initialSession, snoozeUntil = null, reason = null)
                    haBridge.publishEventWithRetry(curSettings, event, buildStateSnapshot(ZonedDateTime.now(clock)), 5_000L)
                }
            }
            return
        }

        // HA_REMOTE_WITH_FALLBACK
        if (!storedAlarm.haEnabled || !canUseMqtt) {
            val reason = when {
                !storedAlarm.haEnabled -> "ha_disabled_on_alarm"
                curSettings.brokerHost.isBlank() -> "broker_not_configured"
                else -> "off_wifi"
            }
            triggerLocalFallback(eventId, reason, curSettings, publishToBroker = storedAlarm.haEnabled && canUseMqtt)
            return
        }

        val job = scope.launch {
            // Runs from the start of the ring: a stalled network must not hold back the sound.
            // The fallback gets its own coroutine so cancelling the watchdog cannot cut off its publish.
            val watchdog = launch {
                delay(curSettings.ackTimeoutMs + HANDSHAKE_GRACE_MS)
                scope.launch {
                    triggerLocalFallback(eventId, "ack_timeout", curSettings, publishToBroker = true)
                }
            }
            val mediaUrl = bestEffort("Starting the ringtone server") { mediaServer.startFor(storedAlarm.ringtoneUri) }
            val result = bestEffort("Home Assistant handshake") {
                val ringEvent = buildEvent(
                    type = AlarmEventType.RING,
                    session = initialSession,
                    snoozeUntil = null,
                    reason = null,
                    mediaUrl = mediaUrl
                )
                haBridge.runRingHandshake(curSettings, ringEvent, buildStateSnapshot(now), curSettings.ackTimeoutMs)
            } ?: HandshakeResult.BrokerUnreachable("handshake failed")
            watchdog.cancel()
            when (result) {
                is HandshakeResult.Acked -> {
                    stateMutex.withLock {
                        val cur = _activeSession.value
                        if (cur != null && cur.eventId == eventId) {
                            _activeSession.value = cur.copy(
                                audioSource = if (cur.audioSource == AudioSource.PHONE_LOCAL || cur.audioSource == AudioSource.BOTH) {
                                    AudioSource.BOTH
                                } else {
                                    AudioSource.HA_REMOTE
                                },
                                handshakeNote = "HA playing remotely (${result.reason})"
                            )
                        }
                    }
                    haBridge.publishState(curSettings, buildStateSnapshot(ZonedDateTime.now(clock)))
                }

                is HandshakeResult.Nacked -> {
                    triggerLocalFallback(eventId, "nack_received:${result.reason}", curSettings, publishToBroker = true)
                }

                HandshakeResult.TimedOut -> {
                    triggerLocalFallback(eventId, "ack_timeout", curSettings, publishToBroker = true)
                }

                is HandshakeResult.BrokerUnreachable -> {
                    triggerLocalFallback(eventId, "broker_unreachable", curSettings, publishToBroker = false)
                }
            }
        }
        stateMutex.withLock { handshakeJob = job }
    }

    suspend fun snooze() {
        val now = ZonedDateTime.now(clock)
        val curSettings = repository.settings.value
        val session: ActiveRingingSession
        val newSnoozeCount: Int
        val snoozeUntil: ZonedDateTime

        stateMutex.withLock {
            session = _activeSession.value ?: return
            handshakeJob?.cancel()
            escalationJob?.cancel()
            mediaServer.stop()
            audioController.stop()
            newSnoozeCount = session.snoozeCount + 1
            snoozeUntil = now.plusMinutes(session.snoozeMinutes.toLong())
            _activeSession.value = null
        }

        bestEffort("Saving the snooze") {
            repository.updateRuntimeState(
                repository.runtimeState.value.copy(
                    snoozeAlarmId = session.alarmId,
                    snoozeUntil = snoozeUntil,
                    snoozeCount = newSnoozeCount
                )
            )
        }
        scheduler.scheduleSnooze(session.alarmId, snoozeUntil)

        val snoozeEvent = buildEvent(
            type = AlarmEventType.SNOOZE,
            session = session.copy(snoozeCount = newSnoozeCount),
            snoozeUntil = snoozeUntil,
            reason = "user_snooze"
        )
        val reachable = canReachMqtt(curSettings, healthChecker.networkType())
        queueEvent(snoozeEvent, curSettings, reachable)
        if (!reachable) {
            _lastSyncStatus.value = "Snoozed locally until ${snoozeUntil.toLocalTime().withNano(0)}"
            return
        }

        val statePayload = buildStateSnapshot(now)
        val res = haBridge.publishEventWithRetry(curSettings, snoozeEvent, statePayload, 10_000L)
        if (res.isSuccess) unqueueEvent(snoozeEvent)
        _lastSyncStatus.value = res.fold(
            onSuccess = { "Snoozed until ${snoozeUntil.toLocalTime().withNano(0)}" },
            onFailure = { "Snoozed locally (MQTT failed: ${it.message})" }
        )
    }

    suspend fun dismiss(reason: String = "user_swipe") {
        val now = ZonedDateTime.now(clock)
        val curSettings = repository.settings.value
        val session: ActiveRingingSession?

        stateMutex.withLock {
            session = _activeSession.value
            handshakeJob?.cancel()
            escalationJob?.cancel()
            mediaServer.stop()
            audioController.stop()
            _activeSession.value = null
        }

        scheduler.cancelSnooze()
        val clearedRuntime = repository.runtimeState.value.copy(
            snoozeAlarmId = null,
            snoozeUntil = null,
            snoozeCount = 0
        )
        bestEffort("Clearing the snooze") { repository.updateRuntimeState(clearedRuntime) }

        if (session != null) {
            val oneTime = editMutex.withLock {
                val currentAlarms = repository.alarms.value
                val matched = currentAlarms.firstOrNull { it.id == session.alarmId && it.daysOfWeek.isEmpty() }
                if (matched != null) {
                    val updated = currentAlarms.map {
                        if (it.id == matched.id) it.copy(enabled = false) else it
                    }
                    bestEffort("Disabling the one-time alarm") { repository.saveAlarms(updated) }
                }
                matched
            }
            if (oneTime != null) {
                scheduler.cancelAlarm(oneTime.id)
            } else {
                scheduler.rescheduleAll(repository.alarms.value, clearedRuntime, now)
            }

            val dismissEvent = buildEvent(
                type = AlarmEventType.DISMISS,
                session = session,
                snoozeUntil = null,
                reason = reason
            )
            val reachable = canReachMqtt(curSettings, healthChecker.networkType())
            queueEvent(dismissEvent, curSettings, reachable)
            if (!reachable) {
                _lastSyncStatus.value = "Dismissed locally"
                return
            }

            val statePayload = buildStateSnapshot(now)
            val res = haBridge.publishEventWithRetry(curSettings, dismissEvent, statePayload, 10_000L)
            if (res.isSuccess) unqueueEvent(dismissEvent)
            _lastSyncStatus.value = res.fold(
                onSuccess = { "Dismissed and synced to HA" },
                onFailure = { "Dismissed locally (MQTT failed: ${it.message})" }
            )
        } else {
            syncAlarmsAndPublish()
        }
    }

    /** Queued before sending, so the event is not lost if this process dies mid-retry. */
    private fun queueEvent(event: AlarmEventPayload, settings: WakeBoxSettings, reachable: Boolean) {
        if (settings.brokerHost.isBlank()) return
        // When sending directly, the backup waits until those attempts are over to avoid a double send.
        val delayMillis = if (reachable) QUEUED_EVENT_DELAY_MS else 0L
        bestEffort("Queueing the ${event.eventType.wireName} event") {
            outbox.schedule(event, clock.millis(), delayMillis)
        }
    }

    private fun unqueueEvent(event: AlarmEventPayload) {
        bestEffort("Dropping the queued event") { outbox.cancel(event.eventId) }
    }

    /** Returns true when the queued event needs no further attempts: sent, too old or superseded. */
    suspend fun deliverQueuedEvent(event: AlarmEventPayload, queuedAtMillis: Long): Boolean {
        // Home Assistant acts on these (stop speaker, morning routine), so never send one very late.
        if (clock.millis() - queuedAtMillis > QUEUED_EVENT_MAX_AGE_MS) return true
        val active = _activeSession.value
        if (active != null && active.eventId != event.eventId) return true
        val curSettings = repository.settings.value
        if (curSettings.brokerHost.isBlank()) return true
        if (!canReachMqtt(curSettings, healthChecker.networkType())) return false
        val state = buildStateSnapshot(ZonedDateTime.now(clock))
        return haBridge.publishEventWithRetry(curSettings, event, state, 0L).isSuccess
    }

    fun silenceLocalOnly() {
        audioController.stop()
        val cur = _activeSession.value ?: return
        _activeSession.value = cur.copy(
            audioSource = if (cur.audioSource == AudioSource.BOTH || cur.audioSource == AudioSource.HA_REMOTE) {
                AudioSource.HA_REMOTE
            } else {
                AudioSource.NONE
            },
            handshakeNote = "Local audio silenced"
        )
    }

    fun previewRingtone(ringtoneUri: String?, volumePct: Int) {
        audioController.previewRingtone(ringtoneUri, volumePct)
    }

    fun stopPreview() {
        audioController.stopPreview()
    }

    private fun canReachMqtt(settings: WakeBoxSettings, network: NetworkType): Boolean {
        if (settings.brokerHost.isBlank()) return false
        return network == NetworkType.WIFI || (settings.allowMqttOffWifi && network != NetworkType.NONE)
    }

    private suspend fun triggerLocalFallback(
        eventId: String,
        reason: String,
        settings: WakeBoxSettings,
        publishToBroker: Boolean
    ) {
        val sessionSnapshot: ActiveRingingSession?
        stateMutex.withLock {
            val cur = _activeSession.value
            if (cur == null || cur.eventId != eventId) return
            // Already ringing locally: a late handshake result must not restart or downgrade it.
            if (cur.ringState == RingState.FALLBACK_RINGING || cur.ringState == RingState.ESCALATING) return
            mediaServer.stop()
            if (cur.audioMode == AlarmAudioMode.SILENT_VIBRATE_ONLY) {
                audioController.startVibrateOnly()
                val updated = cur.copy(
                    ringState = RingState.RINGING,
                    audioSource = AudioSource.NONE,
                    handshakeNote = "Silent / vibrate mode ($reason)"
                )
                _activeSession.value = updated
                sessionSnapshot = updated
            } else {
                audioController.startLocalLoop(settings.alarmVolumePct, cur.ringtoneUri)
                val updated = cur.copy(
                    ringState = RingState.FALLBACK_RINGING,
                    audioSource = AudioSource.PHONE_LOCAL,
                    handshakeNote = "Local fallback active ($reason)"
                )
                _activeSession.value = updated
                sessionSnapshot = updated
            }
        }

        if (publishToBroker && sessionSnapshot != null) {
            val now = ZonedDateTime.now(clock)
            val event = buildEvent(AlarmEventType.FALLBACK, sessionSnapshot, snoozeUntil = null, reason = reason)
            haBridge.publishEventWithRetry(settings, event, buildStateSnapshot(now), 5_000L)
        }
    }

    private fun startEscalationTimerLocked(
        eventId: String,
        escalationMinutes: Int,
        settings: WakeBoxSettings
    ) {
        val delayMs = (escalationMinutes.coerceAtLeast(1) * 60_000L)
        escalationJob = scope.launch {
            delay(delayMs)
            val escalatedSession: ActiveRingingSession?
            stateMutex.withLock {
                val cur = _activeSession.value
                if (cur == null || cur.eventId != eventId) return@launch
                if (cur.audioMode == AlarmAudioMode.SILENT_VIBRATE_ONLY) {
                    audioController.startVibrateOnly()
                    val updated = cur.copy(
                        ringState = RingState.ESCALATING,
                        audioSource = AudioSource.NONE,
                        handshakeNote = "Escalating: silent vibration active"
                    )
                    _activeSession.value = updated
                    escalatedSession = updated
                } else {
                    val targetVolume = maxOf(settings.escalationVolumePct, settings.alarmVolumePct)
                    audioController.escalateVolume(targetVolume, cur.ringtoneUri)
                    val nextAudio = if (cur.audioSource == AudioSource.HA_REMOTE || cur.audioSource == AudioSource.BOTH) {
                        AudioSource.BOTH
                    } else {
                        AudioSource.PHONE_LOCAL
                    }
                    val updated = cur.copy(
                        ringState = RingState.ESCALATING,
                        audioSource = nextAudio,
                        handshakeNote = "Escalating: local audio + vibration active"
                    )
                    _activeSession.value = updated
                    escalatedSession = updated
                }
            }
            if (escalatedSession != null && canReachMqtt(settings, healthChecker.networkType())) {
                val now = ZonedDateTime.now(clock)
                val event = buildEvent(AlarmEventType.ESCALATE, escalatedSession, snoozeUntil = null, reason = "escalation_timer")
                haBridge.publishEventWithRetry(settings, event, buildStateSnapshot(now), 5_000L)
            }
        }
    }

    fun buildStateSnapshot(now: ZonedDateTime): StateSnapshotPayload {
        val session = _activeSession.value
        val runtime = repository.runtimeState.value
        val summary = NextTriggerCalculator.computeNextAlarms(repository.alarms.value, now)
        val ringState = when {
            session != null -> session.ringState
            runtime.snoozeUntil != null && runtime.snoozeUntil.isAfter(now) -> RingState.SNOOZED
            else -> RingState.IDLE
        }
        return StateSnapshotPayload(
            state = ringState,
            nextAlarm = summary.nextAlarm,
            nextAlarmId = summary.nextAlarmEntity?.id,
            nextAlarmLabel = summary.nextAlarmEntity?.label,
            nextAlarmHaEnabled = summary.nextAlarmEntity?.haEnabled,
            exposedAlarms = summary.exposedAlarms,
            exposedTimers = NextTriggerCalculator.resolveExposedTimerSensors(repository.timers.value, now),
            snoozeUntil = if (session == null) runtime.snoozeUntil?.takeIf { it.isAfter(now) } else null,
            snoozeCount = session?.snoozeCount ?: runtime.snoozeCount,
            activeAlarmId = session?.alarmId,
            activeAlarmLabel = session?.alarmLabel,
            activeEventId = session?.eventId,
            activeKind = session?.kind,
            audioSource = session?.audioSource ?: AudioSource.NONE,
            updatedAt = now
        )
    }

    private fun buildEvent(
        type: AlarmEventType,
        session: ActiveRingingSession,
        snoozeUntil: ZonedDateTime?,
        reason: String?,
        mediaUrl: String? = null
    ): AlarmEventPayload = AlarmEventPayload(
        eventType = type,
        eventId = session.eventId,
        alarmId = session.alarmId,
        alarmLabel = session.alarmLabel,
        haEnabled = session.haEnabled,
        audioMode = session.audioMode,
        scheduledAt = session.scheduledAt,
        firedAt = session.firedAt,
        snoozeUntil = snoozeUntil,
        snoozeCount = session.snoozeCount,
        reason = reason,
        mediaUrl = mediaUrl,
        kind = session.kind
    )

    private fun generateEventId(now: ZonedDateTime): String {
        val stamp = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss").format(now)
        val suffix = UUID.randomUUID().toString().replace("-", "").take(6)
        return "$stamp-$suffix"
    }

    companion object {
        const val LATE_WAKE_THRESHOLD_SECONDS = 120L
        const val HANDSHAKE_GRACE_MS = 2_000L
        const val QUEUED_EVENT_DELAY_MS = 30_000L
        const val QUEUED_EVENT_MAX_AGE_MS = 10 * 60_000L
        const val TEST_RING_ID = "alarm_test_ring"
    }
}
