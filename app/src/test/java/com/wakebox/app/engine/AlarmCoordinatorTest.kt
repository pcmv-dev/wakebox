package com.wakebox.app.engine

import com.wakebox.app.bridge.HaBridge
import com.wakebox.app.bridge.HandshakeResult
import com.wakebox.app.data.WakeBoxRepository
import com.wakebox.app.model.Alarm
import com.wakebox.app.model.AlarmAudioMode
import com.wakebox.app.model.AlarmEventPayload
import com.wakebox.app.model.AlarmEventType
import com.wakebox.app.model.AudioSource
import com.wakebox.app.model.ExposedAlarmSensor
import com.wakebox.app.model.ExposedTimerSensor
import com.wakebox.app.model.HealthSnapshot
import com.wakebox.app.model.NetworkType
import com.wakebox.app.model.PermissionSnapshot
import com.wakebox.app.model.RemoteAlarmCommand
import com.wakebox.app.model.RingKind
import com.wakebox.app.model.RingState
import com.wakebox.app.model.RuntimeAlarmState
import com.wakebox.app.model.StateSnapshotPayload
import com.wakebox.app.model.TimerStatus
import com.wakebox.app.model.WakeBoxSettings
import com.wakebox.app.model.WakeTimer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.time.Clock
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

@OptIn(ExperimentalCoroutinesApi::class)
class AlarmCoordinatorTest {

    private val zone = ZoneId.of("America/Chicago")
    private val fixedInstant = Instant.parse("2026-12-04T11:30:00Z") // 05:30 America/Chicago
    private val fixedClock = Clock.fixed(fixedInstant, zone)
    private val configuredSettings = WakeBoxSettings(brokerHost = "192.168.1.50", deviceId = "test_phone", publishHaDiscovery = true)

    @Test
    fun `acked HA ring keeps local phone silent until escalation timer fires`() = runTest {
        val workAlarm = Alarm(
            id = "work",
            hour = 5,
            minute = 30,
            haEnabled = true,
            audioMode = AlarmAudioMode.HA_REMOTE_WITH_FALLBACK,
            ringtoneUri = "content://media/custom/alarm.mp3",
            escalationMinutes = 3
        )
        val repo = FakeRepo(listOf(workAlarm), configuredSettings)
        val scheduler = FakeScheduler()
        val audio = FakeAudioController()
        val bridge = FakeHaBridge(HandshakeResult.Acked("speaker_playing"))
        val health = FakeHealthChecker(NetworkType.WIFI)
        val mediaServer = FakeMediaServer("http://10.1.1.76:42420/alarm_test.mp3")

        val coordinator = AlarmCoordinator(repo, scheduler, audio, bridge, health, this, fixedClock, mediaServer)

        coordinator.onAlarmFired("work", isSnooze = false, scheduledAtMillis = fixedInstant.toEpochMilli())
        runCurrent()

        val active = coordinator.activeSession.value
        assertNotNull(active)
        assertEquals(RingState.RINGING, active?.ringState)
        assertEquals(AudioSource.HA_REMOTE, active?.audioSource)
        assertFalse(audio.isPlaying())
        assertTrue(mediaServer.running)
        assertEquals("http://10.1.1.76:42420/alarm_test.mp3", bridge.publishedEvents.first().mediaUrl)

        // Advance past 3 minute escalation timer: phone MUST start local audio even though HA acked.
        advanceTimeBy(3 * 60_000L + 100L)
        runCurrent()

        val escalated = coordinator.activeSession.value
        assertEquals(RingState.ESCALATING, escalated?.ringState)
        assertEquals(AudioSource.BOTH, escalated?.audioSource)
        assertTrue(audio.isPlaying())
        assertTrue(audio.escalated)
        assertEquals(AlarmEventType.ESCALATE, bridge.publishedEvents.last().eventType)

        coordinator.dismiss("user_swipe")
        runCurrent()
        assertFalse(audio.isPlaying())
        assertFalse(mediaServer.running)
        assertNull(coordinator.activeSession.value)
    }

    @Test
    fun `nack triggers immediate local fallback with configured volume and ringtone`() = runTest {
        val customUri = "content://media/internal/audio/media/42"
        val workAlarm = Alarm(
            id = "work",
            hour = 5,
            minute = 30,
            haEnabled = true,
            audioMode = AlarmAudioMode.HA_REMOTE_WITH_FALLBACK,
            ringtoneUri = customUri
        )
        val repo = FakeRepo(listOf(workAlarm), configuredSettings.copy(alarmVolumePct = 55))
        val audio = FakeAudioController()
        val bridge = FakeHaBridge(HandshakeResult.Nacked("not_home"))
        val coordinator = AlarmCoordinator(
            repo, FakeScheduler(), audio, bridge, FakeHealthChecker(NetworkType.WIFI), this, fixedClock
        )

        coordinator.onAlarmFired("work", isSnooze = false, scheduledAtMillis = fixedInstant.toEpochMilli())
        runCurrent()

        val active = coordinator.activeSession.value
        assertEquals(RingState.FALLBACK_RINGING, active?.ringState)
        assertEquals(AudioSource.PHONE_LOCAL, active?.audioSource)
        assertTrue(audio.isPlaying())
        assertEquals(55, audio.lastVolumePct)
        assertEquals(customUri, audio.lastRingtoneUri)
        assertEquals(AlarmEventType.FALLBACK, bridge.publishedEvents.last().eventType)

        coordinator.dismiss()
    }

    @Test
    fun `phone local mode with haEnabled true plays immediately AND notifies HA without ACK wait`() = runTest {
        val customUri = "content://media/internal/audio/media/99"
        val localWithHa = Alarm(
            id = "local_ha",
            hour = 7,
            minute = 0,
            haEnabled = true,
            audioMode = AlarmAudioMode.PHONE_LOCAL,
            ringtoneUri = customUri
        )
        val repo = FakeRepo(listOf(localWithHa), configuredSettings.copy(alarmVolumePct = 70))
        val audio = FakeAudioController()
        val bridge = FakeHaBridge(HandshakeResult.Acked("speaker_playing"))
        val coordinator = AlarmCoordinator(
            repo, FakeScheduler(), audio, bridge, FakeHealthChecker(NetworkType.WIFI), this, fixedClock
        )

        coordinator.onAlarmFired("local_ha", isSnooze = false, scheduledAtMillis = fixedInstant.toEpochMilli())
        runCurrent()

        assertEquals(0, bridge.handshakeCount)
        assertEquals(RingState.RINGING, coordinator.activeSession.value?.ringState)
        assertEquals(AudioSource.PHONE_LOCAL, coordinator.activeSession.value?.audioSource)
        assertTrue(audio.isPlaying())
        assertEquals(70, audio.lastVolumePct)
        assertEquals(customUri, audio.lastRingtoneUri)
        assertEquals(AlarmEventType.RING, bridge.publishedEvents.first().eventType)
        assertTrue(bridge.publishedEvents.first().haEnabled)

        coordinator.dismiss()
    }

    @Test
    fun `silent vibrate mode vibrates without starting audio playback`() = runTest {
        val silentAlarm = Alarm(
            id = "silent",
            hour = 7,
            minute = 0,
            haEnabled = false,
            audioMode = AlarmAudioMode.SILENT_VIBRATE_ONLY
        )
        val repo = FakeRepo(listOf(silentAlarm), configuredSettings)
        val audio = FakeAudioController()
        val bridge = FakeHaBridge(HandshakeResult.Acked("speaker_playing"))
        val coordinator = AlarmCoordinator(
            repo, FakeScheduler(), audio, bridge, FakeHealthChecker(NetworkType.WIFI), this, fixedClock
        )

        coordinator.onAlarmFired("silent", isSnooze = false, scheduledAtMillis = fixedInstant.toEpochMilli())
        runCurrent()

        assertEquals(0, bridge.handshakeCount)
        assertFalse(audio.isPlaying())
        assertTrue(audio.vibrateOnlyCalled)
        assertEquals(AudioSource.NONE, coordinator.activeSession.value?.audioSource)

        coordinator.dismiss()
    }

    @Test
    fun `allowMqttOffWifi permits HA handshake over VPN or cellular`() = runTest {
        val workAlarm = Alarm(
            id = "work",
            hour = 5,
            minute = 30,
            haEnabled = true,
            audioMode = AlarmAudioMode.HA_REMOTE_WITH_FALLBACK
        )
        val repo = FakeRepo(listOf(workAlarm), configuredSettings.copy(allowMqttOffWifi = true))
        val audio = FakeAudioController()
        val bridge = FakeHaBridge(HandshakeResult.Acked("speaker_playing"))
        val coordinator = AlarmCoordinator(
            repo, FakeScheduler(), audio, bridge, FakeHealthChecker(NetworkType.VPN), this, fixedClock
        )

        coordinator.onAlarmFired("work", isSnooze = false, scheduledAtMillis = fixedInstant.toEpochMilli())
        runCurrent()

        assertEquals(1, bridge.handshakeCount)
        assertEquals(AudioSource.HA_REMOTE, coordinator.activeSession.value?.audioSource)
        assertFalse(audio.isPlaying())

        coordinator.dismiss()
    }

    @Test
    fun `blank brokerHost runs offline cleanly with local audio`() = runTest {
        val workAlarm = Alarm(
            id = "work",
            hour = 5,
            minute = 30,
            haEnabled = true,
            audioMode = AlarmAudioMode.HA_REMOTE_WITH_FALLBACK
        )
        val repo = FakeRepo(listOf(workAlarm), WakeBoxSettings(brokerHost = ""))
        val audio = FakeAudioController()
        val bridge = FakeHaBridge(HandshakeResult.Acked("speaker_playing"))
        val coordinator = AlarmCoordinator(
            repo, FakeScheduler(), audio, bridge, FakeHealthChecker(NetworkType.WIFI), this, fixedClock
        )

        coordinator.onAlarmFired("work", isSnooze = false, scheduledAtMillis = fixedInstant.toEpochMilli())
        runCurrent()

        assertEquals(0, bridge.handshakeCount)
        assertTrue(audio.isPlaying())
        assertEquals(RingState.FALLBACK_RINGING, coordinator.activeSession.value?.ringState)

        coordinator.dismiss()
    }

    @Test
    fun `snooze preserves exposed alarm base nextTrigger and discovery hash`() = runTest {
        val workAlarm = Alarm(
            id = "work",
            hour = 5,
            minute = 30,
            label = "Work",
            haEnabled = true,
            exposeHaSensor = true,
            snoozeMinutes = 9,
            daysOfWeek = setOf(java.time.DayOfWeek.FRIDAY)
        )
        val repo = FakeRepo(
            listOf(workAlarm),
            configuredSettings,
            RuntimeAlarmState(lastPublishedDiscoveryHash = "keep-this-hash")
        )
        val scheduler = FakeScheduler()
        val audio = FakeAudioController()
        val bridge = FakeHaBridge(HandshakeResult.Acked("speaker_playing"))
        val coordinator = AlarmCoordinator(
            repo, scheduler, audio, bridge, FakeHealthChecker(NetworkType.WIFI), this, fixedClock
        )

        coordinator.onAlarmFired("work", isSnooze = false, scheduledAtMillis = fixedInstant.toEpochMilli())
        runCurrent()
        coordinator.snooze()
        runCurrent()

        assertNull(coordinator.activeSession.value)
        assertNotNull(scheduler.snoozeScheduledAt)
        val snapshot = coordinator.buildStateSnapshot(ZonedDateTime.now(fixedClock))
        assertEquals(RingState.SNOOZED, snapshot.state)
        assertEquals(1, snapshot.snoozeCount)
        assertNotNull(snapshot.snoozeUntil)
        val workExposed = snapshot.exposedAlarms.firstOrNull { it.slug == "work" }
        assertNotNull(workExposed)
        assertEquals(ZonedDateTime.of(2026, 12, 11, 5, 30, 0, 0, zone), workExposed?.nextTrigger)
        assertEquals("keep-this-hash", repo.runtimeState.value.lastPublishedDiscoveryHash)
    }

    @Test
    fun `adding renaming deleting exposed alarm republishes discovery and retries after offline failure`() = runTest {
        val repo = FakeRepo(emptyList(), configuredSettings)
        val scheduler = FakeScheduler()
        val audio = FakeAudioController()
        val bridge = FakeHaBridge(HandshakeResult.Acked("speaker_playing"))
        val coordinator = AlarmCoordinator(
            repo, scheduler, audio, bridge, FakeHealthChecker(NetworkType.WIFI), this, fixedClock
        )

        // Initial add while broker publish fails -> hash remains null so next sync retries
        bridge.discoveryResult = Result.failure(IllegalStateException("offline"))
        val laundry = Alarm(
            id = "laundry",
            hour = 18,
            minute = 0,
            label = "Laundry",
            exposeHaSensor = true
        )
        coordinator.upsertAlarm(laundry)
        runCurrent()
        assertEquals(1, bridge.discoveryPublishCount)
        assertNull(repo.runtimeState.value.lastPublishedDiscoveryHash)

        // Broker comes back online -> sync retries and records discovery hash + active slugs
        bridge.discoveryResult = Result.success(Unit)
        coordinator.syncAlarmsAndPublish()
        runCurrent()
        assertEquals(2, bridge.discoveryPublishCount)
        assertEquals(listOf("laundry"), bridge.lastExposedSlugs)
        assertEquals(emptyList<String>(), bridge.lastRemovedSlugs)
        val hashAfterAdd = repo.runtimeState.value.lastPublishedDiscoveryHash
        assertNotNull(hashAfterAdd)
        assertEquals(setOf("laundry"), repo.runtimeState.value.publishedExposedSlugs)

        // Toggling off keeps sensor in discovery (no republish), just emits null nextTrigger
        coordinator.toggleAlarm("laundry", enabled = false)
        runCurrent()
        assertEquals(2, bridge.discoveryPublishCount)
        assertNull(bridge.lastPublishedState?.exposedAlarms?.first()?.nextTrigger)

        // Renaming changes slug -> republishes discovery with new slug and removes old slug
        coordinator.upsertAlarm(laundry.copy(label = "Dryer", enabled = true))
        runCurrent()
        assertEquals(3, bridge.discoveryPublishCount)
        assertEquals(listOf("dryer"), bridge.lastExposedSlugs)
        assertEquals(listOf("laundry"), bridge.lastRemovedSlugs)
        assertEquals(setOf("dryer"), repo.runtimeState.value.publishedExposedSlugs)

        // Deleting removes sensor from discovery via removedExposedSlugs
        coordinator.deleteAlarm("laundry")
        runCurrent()
        assertEquals(4, bridge.discoveryPublishCount)
        assertTrue(bridge.lastExposedSlugs.isEmpty())
        assertEquals(listOf("dryer"), bridge.lastRemovedSlugs)
        assertTrue(repo.runtimeState.value.publishedExposedSlugs.isEmpty())
    }

    @Test
    fun `pullAndApplyRemoteCommands updates matching exposed alarm and publishes state`() = runTest {
        val work = Alarm(
            id = "work",
            hour = 5,
            minute = 40,
            label = "Work",
            enabled = true,
            exposeHaSensor = true
        )
        val repo = FakeRepo(listOf(work), configuredSettings)
        val bridge = FakeHaBridge(HandshakeResult.Acked("speaker_playing"))
        bridge.pendingCommands += RemoteAlarmCommand(
            commandId = "ha-1",
            action = "upsert_alarm",
            targetSlug = "work",
            hour = 7,
            minute = 30,
            enabled = true
        )
        val coordinator = AlarmCoordinator(
            repo, FakeScheduler(), FakeAudioController(), bridge, FakeHealthChecker(NetworkType.WIFI), this, fixedClock
        )

        val applied = coordinator.pullAndApplyRemoteCommands()
        runCurrent()

        assertEquals(1, applied)
        val updated = repo.alarms.value.first()
        assertEquals(7, updated.hour)
        assertEquals(30, updated.minute)
        assertTrue(updated.enabled)
        assertEquals(ZonedDateTime.of(2026, 12, 4, 7, 30, 0, 0, zone), bridge.lastPublishedState?.nextAlarm)
    }

    @Test
    fun `pullAndApplyRemoteCommands handles batch skip_next, rich alarm fields, and timer commands`() = runTest {
        val work = Alarm(
            id = "work",
            hour = 5,
            minute = 30,
            label = "Work",
            enabled = true,
            daysOfWeek = setOf(DayOfWeek.FRIDAY, DayOfWeek.MONDAY),
            exposeHaSensor = true
        )
        val nap = WakeTimer(
            id = "timer_nap",
            label = "Nap Time",
            durationSeconds = 1800L,
            exposeHaSensor = true
        )
        val repo = FakeRepo(listOf(work), configuredSettings, initialTimers = listOf(nap))
        val bridge = FakeHaBridge(HandshakeResult.Acked("speaker_playing"))
        bridge.pendingCommands += listOf(
            RemoteAlarmCommand(
                commandId = "c1",
                action = "upsert_alarm",
                targetSlug = "work",
                snoozeMinutes = 12,
                escalationMinutes = 5,
                audioMode = AlarmAudioMode.PHONE_LOCAL,
                skipNext = true
            ),
            RemoteAlarmCommand(
                commandId = "c2",
                action = "timer_start",
                targetSlug = "nap_time",
                durationSeconds = 900L
            )
        )
        val coordinator = AlarmCoordinator(
            repo, FakeScheduler(), FakeAudioController(), bridge, FakeHealthChecker(NetworkType.WIFI), this, fixedClock
        )

        val applied = coordinator.pullAndApplyRemoteCommands()
        runCurrent()

        assertEquals(2, applied)
        val updatedAlarm = repo.alarms.value.first()
        assertEquals(12, updatedAlarm.snoozeMinutes)
        assertEquals(5, updatedAlarm.escalationMinutes)
        assertEquals(AlarmAudioMode.PHONE_LOCAL, updatedAlarm.audioMode)
        assertNotNull(updatedAlarm.skippedTriggerEpochMillis)

        val updatedTimer = repo.timers.value.first()
        assertEquals(TimerStatus.RUNNING, updatedTimer.status)
        assertEquals(900L, updatedTimer.durationSeconds)
        assertEquals(fixedInstant.plusSeconds(900L), updatedTimer.endsAt?.toInstant())
    }

    @Test
    fun `switching HA mode clears or publishes discovery automatically`() = runTest {
        val work = Alarm(id = "work", hour = 5, minute = 30, label = "Work", haEnabled = true)
        val nap = WakeTimer(id = "timer_nap", label = "Nap Time", durationSeconds = 1800L, haEnabled = true)
        val repo = FakeRepo(listOf(work), configuredSettings.copy(publishHaDiscovery = false), initialTimers = listOf(nap))
        val bridge = FakeHaBridge(HandshakeResult.Acked("speaker_playing"))
        val coordinator = AlarmCoordinator(
            repo, FakeScheduler(), FakeAudioController(), bridge, FakeHealthChecker(NetworkType.WIFI), this, fixedClock
        )

        // Switching to MQTT Discovery Only publishes discovery immediately
        coordinator.updateSettings(repo.settings.value.copy(publishHaDiscovery = true))
        runCurrent()
        assertEquals(1, bridge.discoveryPublishCount)
        assertEquals(listOf("work"), bridge.lastExposedSlugs)

        // Switching back to HA Integration clears retained discovery topics and resets runtime state
        coordinator.updateSettings(repo.settings.value.copy(publishHaDiscovery = false))
        runCurrent()
        assertEquals(1, bridge.clearDiscoveryCount)
        assertEquals(listOf("work"), bridge.lastClearedAlarmSlugs)
        assertEquals(listOf("nap_time"), bridge.lastClearedTimerSlugs)
        assertEquals("", repo.runtimeState.value.lastPublishedDiscoveryHash)
    }

    @Test
    fun `late wake emits missed event and plays local audio immediately`() = runTest {
        val workAlarm = Alarm(id = "work", hour = 5, minute = 30, haEnabled = true)
        val repo = FakeRepo(listOf(workAlarm), configuredSettings)
        val audio = FakeAudioController()
        val bridge = FakeHaBridge(HandshakeResult.Acked("speaker_playing"))
        val coordinator = AlarmCoordinator(
            repo, FakeScheduler(), audio, bridge, FakeHealthChecker(NetworkType.WIFI), this, fixedClock
        )

        val threeMinutesAgo = fixedInstant.minusSeconds(180).toEpochMilli()
        coordinator.onAlarmFired("work", isSnooze = false, scheduledAtMillis = threeMinutesAgo)
        runCurrent()

        assertEquals(0, bridge.handshakeCount)
        assertTrue(audio.isPlaying())
        assertEquals(AlarmEventType.MISSED, bridge.publishedEvents.last().eventType)

        coordinator.dismiss()
    }

    @Test
    fun `timer start pause resume fire and dismiss lifecycle works end to end`() = runTest {
        val napTimer = WakeTimer(
            id = "timer_nap",
            label = "Nap Time",
            durationSeconds = 2 * 3600L,
            haEnabled = true,
            exposeHaSensor = true,
            audioMode = AlarmAudioMode.HA_REMOTE_WITH_FALLBACK,
            snoozeMinutes = 5,
            escalationMinutes = 3
        )
        val repo = FakeRepo(emptyList(), configuredSettings, initialTimers = listOf(napTimer))
        val scheduler = FakeScheduler()
        val audio = FakeAudioController()
        val bridge = FakeHaBridge(HandshakeResult.Acked("speaker_playing"))
        val coordinator = AlarmCoordinator(
            repo, scheduler, audio, bridge, FakeHealthChecker(NetworkType.WIFI), this, fixedClock
        )

        coordinator.startTimer("timer_nap")
        runCurrent()
        val started = repo.timers.value.first()
        assertEquals(TimerStatus.RUNNING, started.status)
        assertEquals(ZonedDateTime.ofInstant(fixedInstant, zone).plusHours(2), started.endsAt)
        assertEquals(started.endsAt, scheduler.scheduledTimers["timer_nap"])

        coordinator.pauseTimer("timer_nap")
        runCurrent()
        val paused = repo.timers.value.first()
        assertEquals(TimerStatus.PAUSED, paused.status)
        assertEquals(2 * 3600L, paused.pausedRemainingSeconds)
        assertNull(scheduler.scheduledTimers["timer_nap"])

        coordinator.resumeTimer("timer_nap")
        runCurrent()
        assertEquals(TimerStatus.RUNNING, repo.timers.value.first().status)
        assertNotNull(scheduler.scheduledTimers["timer_nap"])

        // Timer fires: resets to idle, rings through HA handshake, then escalates & dismisses.
        coordinator.onAlarmFired("timer_nap", isSnooze = false, scheduledAtMillis = fixedInstant.toEpochMilli())
        runCurrent()

        val afterFire = repo.timers.value.first()
        assertEquals(TimerStatus.IDLE, afterFire.status)
        assertNull(afterFire.endsAt)

        val session = coordinator.activeSession.value
        assertNotNull(session)
        assertEquals(RingKind.TIMER, session?.kind)
        assertEquals("Nap Time", session?.alarmLabel)
        assertEquals(AudioSource.HA_REMOTE, session?.audioSource)
        assertEquals(RingKind.TIMER, bridge.publishedEvents.first().kind)
        assertEquals(RingKind.TIMER, bridge.lastPublishedState?.activeKind)

        advanceTimeBy(3 * 60_000L + 100L)
        runCurrent()
        assertEquals(RingState.ESCALATING, coordinator.activeSession.value?.ringState)
        assertTrue(audio.isPlaying())

        coordinator.dismiss("user_swipe")
        runCurrent()
        assertNull(coordinator.activeSession.value)
        assertFalse(audio.isPlaying())
    }

    @Test
    fun `exposed timer HA sensors publish discovery, clean up on rename or delete, and enforce max 5`() = runTest {
        val timers = (1..6).map { idx ->
            WakeTimer(
                id = "timer_$idx",
                label = "Timer $idx",
                durationSeconds = idx * 600L,
                exposeHaSensor = true
            )
        }
        val repo = FakeRepo(emptyList(), configuredSettings)
        val bridge = FakeHaBridge(HandshakeResult.Acked("speaker_playing"))
        val coordinator = AlarmCoordinator(
            repo, FakeScheduler(), FakeAudioController(), bridge, FakeHealthChecker(NetworkType.WIFI), this, fixedClock
        )

        timers.forEach { coordinator.upsertTimer(it) }
        runCurrent()

        assertEquals(5, repo.timers.value.count { it.haEnabled })
        assertFalse(repo.timers.value.last().haEnabled)
        assertFalse(repo.timers.value.last().exposeHaSensor)
        assertEquals(listOf("timer_1", "timer_2", "timer_3", "timer_4", "timer_5"), bridge.lastExposedTimerSlugs)

        coordinator.upsertTimer(repo.timers.value.first().copy(label = "Nap Time"))
        runCurrent()
        assertTrue("timer_1" in bridge.lastRemovedTimerSlugs)
        assertTrue("nap_time" in bridge.lastExposedTimerSlugs)

        coordinator.deleteTimer("timer_2")
        runCurrent()
        assertTrue("timer_2" in bridge.lastRemovedTimerSlugs)
    }

    @Test
    fun `toggleSkipNext, addTimerTime, TEST_RING_ID, and backup export import work`() = runTest {
        val now = ZonedDateTime.ofInstant(fixedInstant, zone) // 2026-12-04 05:30 Friday
        val alarm = Alarm(
            id = "work",
            hour = 6,
            minute = 0,
            label = "Work",
            daysOfWeek = setOf(DayOfWeek.FRIDAY, DayOfWeek.MONDAY)
        )
        val timer = WakeTimer(
            id = "timer_nap",
            label = "Nap Time",
            durationSeconds = 1800L
        )
        val repo = FakeRepo(listOf(alarm), configuredSettings, initialTimers = listOf(timer))
        val bridge = FakeHaBridge(HandshakeResult.Acked("speaker_playing"))
        val coordinator = AlarmCoordinator(
            repo, FakeScheduler(), FakeAudioController(), bridge, FakeHealthChecker(NetworkType.WIFI), this, fixedClock
        )

        coordinator.toggleSkipNext("work")
        runCurrent()
        assertTrue(NextTriggerCalculator.isNextSkipped(repo.alarms.value.first(), now))

        coordinator.toggleSkipNext("work")
        runCurrent()
        assertFalse(NextTriggerCalculator.isNextSkipped(repo.alarms.value.first(), now))

        coordinator.startTimer("timer_nap")
        runCurrent()
        coordinator.addTimerTime("timer_nap", 300L)
        runCurrent()
        assertEquals(now.plusSeconds(2100L), repo.timers.value.first().endsAt)

        // Backup export & import resets running timers to idle while keeping alarms/settings.
        val json = coordinator.exportBackupJson()
        val importRes = coordinator.importBackupJson(json)
        runCurrent()
        assertTrue(importRes.isSuccess)
        assertEquals(TimerStatus.IDLE, repo.timers.value.first().status)
        assertEquals(1, repo.alarms.value.size)

        // Test ring uses HA handshake when broker is configured.
        coordinator.onAlarmFired(AlarmCoordinator.TEST_RING_ID, isSnooze = false, scheduledAtMillis = fixedInstant.toEpochMilli())
        runCurrent()
        assertEquals("Test Ring", coordinator.activeSession.value?.alarmLabel)
        assertEquals(AudioSource.HA_REMOTE, coordinator.activeSession.value?.audioSource)
        coordinator.dismiss("user_swipe")
    }

    @Test
    fun `alarm still rings, snoozes and dismisses when storage, scheduling and ringtone server fail`() = runTest {
        val alarm = Alarm(
            id = "work",
            hour = 5,
            minute = 30,
            haEnabled = true,
            audioMode = AlarmAudioMode.HA_REMOTE_WITH_FALLBACK
        )
        val repo = object : WakeBoxRepository by FakeRepo(listOf(alarm), configuredSettings) {
            override suspend fun saveAlarms(alarms: List<Alarm>): Unit = throw IOException("disk full")
            override suspend fun updateRuntimeState(runtimeState: RuntimeAlarmState): Unit =
                throw IOException("disk full")
        }
        var snoozedUntil: ZonedDateTime? = null
        val scheduler = object : AlarmScheduler by FakeScheduler() {
            override fun rescheduleAll(alarms: List<Alarm>, runtimeState: RuntimeAlarmState, now: ZonedDateTime): Int =
                throw SecurityException("no exact alarms")
            override fun rescheduleTimers(timers: List<WakeTimer>): Int = 0
            override fun scheduleSnooze(alarmId: String, triggerAt: ZonedDateTime) {
                snoozedUntil = triggerAt
            }
        }
        val mediaServer = object : RingtoneMediaServer {
            override fun startFor(ringtoneUri: String?): String? = throw SecurityException("uri gone")
            override fun stop() = Unit
        }
        val audio = FakeAudioController()
        val coordinator = AlarmCoordinator(
            repo, scheduler, audio, FakeHaBridge(HandshakeResult.TimedOut),
            FakeHealthChecker(NetworkType.WIFI), this, fixedClock, mediaServer
        )

        coordinator.onAlarmFired("work", isSnooze = false, scheduledAtMillis = fixedInstant.toEpochMilli())
        runCurrent()
        assertTrue(audio.isPlaying())

        coordinator.snooze()
        assertFalse(audio.isPlaying())
        assertNotNull(snoozedUntil)

        coordinator.onAlarmFired("work", isSnooze = true, scheduledAtMillis = fixedInstant.toEpochMilli())
        runCurrent()
        assertTrue(audio.isPlaying())

        coordinator.dismiss("user_swipe")
        assertFalse(audio.isPlaying())
        assertNull(coordinator.activeSession.value)
    }

    /** A bridge whose handshake hangs, like a publish on dropped Wi-Fi, until the test completes it. */
    private class StalledBridge(
        val fake: FakeHaBridge = FakeHaBridge(HandshakeResult.TimedOut)
    ) : HaBridge by fake {
        val result = CompletableDeferred<HandshakeResult>()
        override suspend fun runRingHandshake(
            settings: WakeBoxSettings,
            ringEvent: AlarmEventPayload,
            statePayload: StateSnapshotPayload,
            ackTimeoutMs: Long
        ): HandshakeResult = result.await()
    }

    private val haAlarm = Alarm(
        id = "work",
        hour = 5,
        minute = 30,
        haEnabled = true,
        audioMode = AlarmAudioMode.HA_REMOTE_WITH_FALLBACK
    )

    @Test
    fun `stalled handshake falls back on the deadline and a late failure does not repeat it`() = runTest {
        val audio = FakeAudioController()
        val bridge = StalledBridge()
        val coordinator = AlarmCoordinator(
            FakeRepo(listOf(haAlarm), configuredSettings), FakeScheduler(), audio, bridge,
            FakeHealthChecker(NetworkType.WIFI), this, fixedClock
        )
        val deadline = configuredSettings.ackTimeoutMs + AlarmCoordinator.HANDSHAKE_GRACE_MS

        coordinator.onAlarmFired("work", isSnooze = false, scheduledAtMillis = fixedInstant.toEpochMilli())
        advanceTimeBy(deadline - 1)
        runCurrent()
        assertFalse(audio.isPlaying())

        advanceTimeBy(2)
        runCurrent()
        assertTrue(audio.isPlaying())
        assertEquals(RingState.FALLBACK_RINGING, coordinator.activeSession.value?.ringState)

        bridge.result.complete(HandshakeResult.TimedOut)
        runCurrent()
        assertEquals(1, bridge.fake.publishedEvents.count { it.eventType == AlarmEventType.FALLBACK })

        coordinator.dismiss()
    }

    @Test
    fun `dismiss before the deadline keeps the phone silent`() = runTest {
        val audio = FakeAudioController()
        val bridge = StalledBridge()
        val coordinator = AlarmCoordinator(
            FakeRepo(listOf(haAlarm), configuredSettings), FakeScheduler(), audio, bridge,
            FakeHealthChecker(NetworkType.WIFI), this, fixedClock
        )

        coordinator.onAlarmFired("work", isSnooze = false, scheduledAtMillis = fixedInstant.toEpochMilli())
        runCurrent()
        coordinator.dismiss()
        advanceTimeBy(60_000L)
        runCurrent()

        assertFalse(audio.isPlaying())
        assertNull(coordinator.activeSession.value)
    }

    private class FlakyBridge(
        val fake: FakeHaBridge = FakeHaBridge(HandshakeResult.TimedOut)
    ) : HaBridge by fake {
        var online = false
        val sent = mutableListOf<AlarmEventType>()
        override suspend fun publishEventWithRetry(
            settings: WakeBoxSettings,
            event: AlarmEventPayload,
            statePayload: StateSnapshotPayload,
            retryWindowMs: Long
        ): Result<Unit> {
            if (!online) return Result.failure(IOException("offline"))
            sent += event.eventType
            return Result.success(Unit)
        }
    }

    private class FakeOutbox : EventOutbox {
        var queued: AlarmEventPayload? = null
        var queuedAt = 0L
        override fun schedule(event: AlarmEventPayload, queuedAtMillis: Long, delayMillis: Long) {
            queued = event
            queuedAt = queuedAtMillis
        }
        override fun cancel(eventId: String) {
            if (queued?.eventId == eventId) queued = null
        }
        override fun cancelAll() {
            queued = null
        }
    }

    private val localHaAlarm = Alarm(id = "work", hour = 5, minute = 30, haEnabled = true, audioMode = AlarmAudioMode.PHONE_LOCAL)

    @Test
    fun `unsent dismiss stays queued until delivered, and a sent one is dropped`() = runTest {
        val bridge = FlakyBridge()
        val outbox = FakeOutbox()
        val coordinator = AlarmCoordinator(
            FakeRepo(listOf(localHaAlarm), configuredSettings), FakeScheduler(), FakeAudioController(), bridge,
            FakeHealthChecker(NetworkType.WIFI), this, fixedClock, outbox = outbox
        )

        coordinator.onAlarmFired("work", isSnooze = false, scheduledAtMillis = fixedInstant.toEpochMilli())
        runCurrent()
        coordinator.dismiss()
        val event = outbox.queued!!
        assertEquals(AlarmEventType.DISMISS, event.eventType)
        assertFalse(coordinator.deliverQueuedEvent(event, outbox.queuedAt))

        bridge.online = true
        assertTrue(coordinator.deliverQueuedEvent(event, outbox.queuedAt))
        assertEquals(listOf(AlarmEventType.DISMISS), bridge.sent)

        coordinator.onAlarmFired("work", isSnooze = false, scheduledAtMillis = fixedInstant.toEpochMilli())
        runCurrent()
        assertNull(outbox.queued)
        coordinator.snooze()
        assertNull(outbox.queued)
    }

    @Test
    fun `dismiss with no network is queued, and old or superseded events are not sent`() = runTest {
        val bridge = FlakyBridge().apply { online = true }
        val outbox = FakeOutbox()
        val coordinator = AlarmCoordinator(
            FakeRepo(listOf(localHaAlarm), configuredSettings), FakeScheduler(), FakeAudioController(), bridge,
            FakeHealthChecker(NetworkType.NONE), this, fixedClock, outbox = outbox
        )

        coordinator.onAlarmFired("work", isSnooze = false, scheduledAtMillis = fixedInstant.toEpochMilli())
        runCurrent()
        coordinator.dismiss()
        val event = outbox.queued!!

        val tooOld = outbox.queuedAt - AlarmCoordinator.QUEUED_EVENT_MAX_AGE_MS - 1
        assertTrue(coordinator.deliverQueuedEvent(event, tooOld))

        coordinator.onAlarmFired("work", isSnooze = false, scheduledAtMillis = fixedInstant.toEpochMilli())
        runCurrent()
        assertTrue(coordinator.deliverQueuedEvent(event, outbox.queuedAt))
        assertTrue(bridge.sent.isEmpty())
        coordinator.dismiss()
    }

    @Test
    fun `command that could not be cleared is not applied twice`() = runTest {
        val repo = FakeRepo(listOf(Alarm(id = "work", hour = 6, minute = 0)), configuredSettings)
        val bridge = FakeHaBridge(HandshakeResult.TimedOut)
        val coordinator = AlarmCoordinator(
            repo, FakeScheduler(), FakeAudioController(), bridge,
            FakeHealthChecker(NetworkType.WIFI), this, fixedClock
        )
        bridge.pendingCommands += RemoteAlarmCommand(commandId = "c1", action = "toggle_alarm", targetAlarmId = "work", enabled = false)
        bridge.failClear = true

        assertEquals(1, coordinator.pullAndApplyRemoteCommands())
        coordinator.toggleAlarm("work", true)
        bridge.failClear = false

        assertEquals(0, coordinator.pullAndApplyRemoteCommands())
        assertTrue(repo.alarms.value.single().enabled)
        assertTrue(bridge.pendingCommands.isEmpty())
        assertNull(repo.runtimeState.value.appliedCommandHash)
    }

    @Test
    fun `command stays pending when it cannot be saved`() = runTest {
        val repo = object : WakeBoxRepository by FakeRepo(listOf(Alarm(id = "work", hour = 6, minute = 0)), configuredSettings) {
            override suspend fun saveAlarms(alarms: List<Alarm>): Unit = throw IOException("disk full")
        }
        val bridge = FakeHaBridge(HandshakeResult.TimedOut)
        val coordinator = AlarmCoordinator(
            repo, FakeScheduler(), FakeAudioController(), bridge,
            FakeHealthChecker(NetworkType.WIFI), this, fixedClock
        )
        bridge.pendingCommands += RemoteAlarmCommand(commandId = "c1", action = "toggle_alarm", targetAlarmId = "work", enabled = false)

        coordinator.pullAndApplyRemoteCommands()

        assertEquals(1, bridge.pendingCommands.size)
    }

    @Test
    fun `local edit made while a command is being saved keeps both changes`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val base = FakeRepo(
            listOf(Alarm(id = "a", hour = 6, minute = 0), Alarm(id = "b", hour = 7, minute = 0)),
            configuredSettings
        )
        val repo = object : WakeBoxRepository by base {
            override suspend fun saveAlarms(alarms: List<Alarm>) {
                gate.await()
                base.saveAlarms(alarms)
            }
        }
        val bridge = FakeHaBridge(HandshakeResult.TimedOut)
        val coordinator = AlarmCoordinator(
            repo, FakeScheduler(), FakeAudioController(), bridge,
            FakeHealthChecker(NetworkType.WIFI), this, fixedClock
        )
        bridge.pendingCommands += RemoteAlarmCommand(commandId = "c1", action = "toggle_alarm", targetAlarmId = "a", enabled = false)

        launch { coordinator.pullAndApplyRemoteCommands() }
        runCurrent()
        launch { coordinator.toggleAlarm("b", false) }
        runCurrent()
        gate.complete(Unit)
        runCurrent()

        assertEquals(listOf(false, false), repo.alarms.value.map { it.enabled })
    }

    @Test
    fun `alarm command prefers the target id over slug and label`() = runTest {
        val evening = Alarm(id = "b", hour = 6, minute = 0, label = "Evening")
        val morning = Alarm(id = "a", hour = 7, minute = 0, label = "Morning")
        val repo = FakeRepo(listOf(evening, morning), configuredSettings)
        val bridge = FakeHaBridge(HandshakeResult.TimedOut)
        val coordinator = AlarmCoordinator(
            repo, FakeScheduler(), FakeAudioController(), bridge,
            FakeHealthChecker(NetworkType.WIFI), this, fixedClock
        )
        bridge.pendingCommands += RemoteAlarmCommand(
            commandId = "c1",
            action = "toggle_alarm",
            targetAlarmId = "a",
            targetSlug = "evening",
            label = "Morning",
            enabled = false
        )

        assertEquals(1, coordinator.pullAndApplyRemoteCommands())

        assertEquals(listOf(true, false), repo.alarms.value.map { it.enabled })
    }

    @Test
    fun `alarm command prefers the slug over the label and never falls back to the label on a wrong slug`() = runTest {
        val morning = Alarm(id = "a", hour = 6, minute = 0, label = "Morning Alarm")
        val evening = Alarm(id = "b", hour = 7, minute = 0, label = "Evening")
        val repo = FakeRepo(listOf(morning, evening), configuredSettings)
        val bridge = FakeHaBridge(HandshakeResult.TimedOut)
        val coordinator = AlarmCoordinator(
            repo, FakeScheduler(), FakeAudioController(), bridge,
            FakeHealthChecker(NetworkType.WIFI), this, fixedClock
        )

        bridge.pendingCommands += RemoteAlarmCommand(
            commandId = "c1",
            action = "toggle_alarm",
            targetSlug = "evening",
            label = "Morning Alarm",
            enabled = false
        )
        assertEquals(1, coordinator.pullAndApplyRemoteCommands())
        assertEquals(listOf(true, false), repo.alarms.value.map { it.enabled })

        bridge.pendingCommands += RemoteAlarmCommand(
            commandId = "c2",
            action = "toggle_alarm",
            targetSlug = "bedtime",
            label = "Morning Alarm",
            enabled = false
        )
        assertEquals(1, coordinator.pullAndApplyRemoteCommands())
        assertEquals(listOf(true, false), repo.alarms.value.map { it.enabled })
    }

    @Test
    fun `alarm command falls back to a case-insensitive label match only without id or slug`() = runTest {
        val repo = FakeRepo(listOf(Alarm(id = "a", hour = 6, minute = 0, label = "Morning Alarm")), configuredSettings)
        val bridge = FakeHaBridge(HandshakeResult.TimedOut)
        val coordinator = AlarmCoordinator(
            repo, FakeScheduler(), FakeAudioController(), bridge,
            FakeHealthChecker(NetworkType.WIFI), this, fixedClock
        )
        bridge.pendingCommands += RemoteAlarmCommand(
            commandId = "c1",
            action = "toggle_alarm",
            label = "MORNING ALARM",
            enabled = false
        )

        assertEquals(1, coordinator.pullAndApplyRemoteCommands())

        assertFalse(repo.alarms.value.single().enabled)
    }

    @Test
    fun `timer command resolves the target by id first, then slug, and label only as fallback`() = runTest {
        val alpha = WakeTimer(id = "t2", label = "Alpha", durationSeconds = 900L)
        val zeta = WakeTimer(id = "t1", label = "Zeta", durationSeconds = 600L)
        val repo = FakeRepo(emptyList(), configuredSettings, initialTimers = listOf(alpha, zeta))
        val bridge = FakeHaBridge(HandshakeResult.TimedOut)
        val coordinator = AlarmCoordinator(
            repo, FakeScheduler(), FakeAudioController(), bridge,
            FakeHealthChecker(NetworkType.WIFI), this, fixedClock
        )

        bridge.pendingCommands += RemoteAlarmCommand(
            commandId = "c1",
            action = "timer_start",
            targetTimerId = "t1",
            targetSlug = "alpha",
            durationSeconds = 600L
        )
        assertEquals(1, coordinator.pullAndApplyRemoteCommands())
        assertEquals(TimerStatus.IDLE, repo.timers.value[0].status)
        assertEquals(TimerStatus.RUNNING, repo.timers.value[1].status)

        bridge.pendingCommands += RemoteAlarmCommand(
            commandId = "c2",
            action = "timer_pause",
            targetSlug = "beta",
            label = "Zeta"
        )
        assertEquals(1, coordinator.pullAndApplyRemoteCommands())
        assertEquals(TimerStatus.RUNNING, repo.timers.value[1].status)

        bridge.pendingCommands += RemoteAlarmCommand(
            commandId = "c3",
            action = "timer_pause",
            label = "ZETA"
        )
        assertEquals(1, coordinator.pullAndApplyRemoteCommands())
        assertEquals(TimerStatus.PAUSED, repo.timers.value[1].status)
    }

    @Test
    fun `upsert_alarm creates an alarm when only hour is given and the minute defaults to zero`() = runTest {
        val repo = FakeRepo(emptyList(), configuredSettings)
        val bridge = FakeHaBridge(HandshakeResult.TimedOut)
        val coordinator = AlarmCoordinator(
            repo, FakeScheduler(), FakeAudioController(), bridge,
            FakeHealthChecker(NetworkType.WIFI), this, fixedClock
        )
        bridge.pendingCommands += RemoteAlarmCommand(commandId = "c1", action = "upsert_alarm", hour = 7)

        assertEquals(1, coordinator.pullAndApplyRemoteCommands())

        val created = repo.alarms.value.single()
        assertEquals(7, created.hour)
        assertEquals(0, created.minute)
    }

    @Test
    fun `a processed command batch republishes state even when nothing changed and is not applied twice`() = runTest {
        val repo = FakeRepo(listOf(Alarm(id = "work", hour = 6, minute = 0)), configuredSettings)
        val bridge = FakeHaBridge(HandshakeResult.TimedOut)
        val coordinator = AlarmCoordinator(
            repo, FakeScheduler(), FakeAudioController(), bridge,
            FakeHealthChecker(NetworkType.WIFI), this, fixedClock
        )
        val command = RemoteAlarmCommand(
            commandId = "c1", action = "toggle_alarm", targetAlarmId = "work", enabled = true
        )
        bridge.pendingCommands += command
        bridge.failClear = true

        assertEquals(1, coordinator.pullAndApplyRemoteCommands())
        assertEquals(1, bridge.publishStateCount)
        assertTrue(repo.alarms.value.single().enabled)

        bridge.failClear = false
        assertEquals(0, coordinator.pullAndApplyRemoteCommands())
        assertEquals(1, bridge.publishStateCount)
    }

    @Test
    fun `a batch whose commands are all invalid still republishes state`() = runTest {
        val repo = FakeRepo(listOf(Alarm(id = "work", hour = 6, minute = 0)), configuredSettings)
        val bridge = FakeHaBridge(HandshakeResult.TimedOut)
        val coordinator = AlarmCoordinator(
            repo, FakeScheduler(), FakeAudioController(), bridge,
            FakeHealthChecker(NetworkType.WIFI), this, fixedClock
        )
        bridge.invalidPayload = """{"commands":[{"action":"toggle_alarm","enabled":"maybe"}]}"""

        assertEquals(0, coordinator.pullAndApplyRemoteCommands())

        assertEquals(listOf(Alarm(id = "work", hour = 6, minute = 0)), repo.alarms.value)
        assertEquals(1, bridge.publishStateCount)
    }

    @Test
    fun `rejected backup import leaves existing alarms alone`() = runTest {
        val repo = FakeRepo(listOf(Alarm(id = "keep", hour = 6, minute = 0)))
        val coordinator = AlarmCoordinator(
            repo, FakeScheduler(), FakeAudioController(), FakeHaBridge(HandshakeResult.TimedOut),
            FakeHealthChecker(NetworkType.WIFI), this, fixedClock
        )

        val res = coordinator.importBackupJson("""{"settings": {}}""")

        assertTrue(res.isFailure)
        assertEquals(listOf("keep"), repo.alarms.value.map { it.id })
    }

    private class FakeRepo(
        initialAlarms: List<Alarm>,
        initialSettings: WakeBoxSettings = WakeBoxSettings(),
        initialRuntimeState: RuntimeAlarmState = RuntimeAlarmState(),
        initialTimers: List<WakeTimer> = emptyList()
    ) : WakeBoxRepository {
        private val _alarms = MutableStateFlow(initialAlarms)
        override val alarms: StateFlow<List<Alarm>> = _alarms

        private val _settings = MutableStateFlow(initialSettings)
        override val settings: StateFlow<WakeBoxSettings> = _settings

        private val _runtime = MutableStateFlow(initialRuntimeState)
        override val runtimeState: StateFlow<RuntimeAlarmState> = _runtime

        private val _timers = MutableStateFlow(initialTimers)
        override val timers: StateFlow<List<WakeTimer>> = _timers

        override suspend fun saveAlarms(alarms: List<Alarm>) {
            _alarms.value = alarms
        }

        override suspend fun saveTimers(timers: List<WakeTimer>) {
            _timers.value = timers
        }

        override suspend fun updateSettings(settings: WakeBoxSettings) {
            _settings.value = settings
        }

        override suspend fun updateRuntimeState(runtimeState: RuntimeAlarmState) {
            _runtime.value = runtimeState
        }
    }

    private class FakeScheduler : AlarmScheduler {
        var snoozeScheduledAt: ZonedDateTime? = null
        val scheduledTimers = mutableMapOf<String, ZonedDateTime>()
        override fun scheduleAlarm(alarm: Alarm, triggerAt: ZonedDateTime) = Unit
        override fun cancelAlarm(alarmId: String) = Unit
        override fun scheduleSnooze(alarmId: String, triggerAt: ZonedDateTime) {
            snoozeScheduledAt = triggerAt
        }
        override fun cancelSnooze() {
            snoozeScheduledAt = null
        }
        override fun scheduleTimer(timerId: String, triggerAt: ZonedDateTime) {
            scheduledTimers[timerId] = triggerAt
        }
        override fun cancelTimer(timerId: String) {
            scheduledTimers.remove(timerId)
        }
        override fun rescheduleAll(alarms: List<Alarm>, runtimeState: RuntimeAlarmState, now: ZonedDateTime): Int =
            alarms.count { it.enabled }
    }

    private class FakeAudioController : AlarmAudioController {
        private var playing = false
        var escalated = false
        var vibrateOnlyCalled = false
        var lastVolumePct: Int? = null
        var lastRingtoneUri: String? = null

        override fun startLocalLoop(volumePct: Int, ringtoneUri: String?) {
            playing = true
            lastVolumePct = volumePct
            lastRingtoneUri = ringtoneUri
        }

        override fun startVibrateOnly() {
            vibrateOnlyCalled = true
            playing = false
        }

        override fun escalateVolume(escalationVolumePct: Int, ringtoneUri: String?) {
            playing = true
            escalated = true
            lastVolumePct = escalationVolumePct
            lastRingtoneUri = ringtoneUri
        }

        override fun previewRingtone(ringtoneUri: String?, volumePct: Int) = Unit
        override fun stopPreview() = Unit

        override fun stop() {
            playing = false
        }

        override fun isPlaying(): Boolean = playing
    }

    private class FakeHealthChecker(private val network: NetworkType) : PermissionHealthChecker {
        override fun permissions() = PermissionSnapshot(true, true, true, true)
        override fun networkType(): NetworkType = network
        override fun snapshot(scheduledCount: Int, nextAlarm: ZonedDateTime?, now: ZonedDateTime) =
            HealthSnapshot(now, "0.1.0", 90, true, network, permissions(), scheduledCount, nextAlarm)
    }

    private class FakeHaBridge(private val handshakeResult: HandshakeResult) : HaBridge {
        var handshakeCount = 0
        var discoveryPublishCount = 0
        var clearDiscoveryCount = 0
        var lastClearedAlarmSlugs: List<String> = emptyList()
        var lastClearedTimerSlugs: List<String> = emptyList()
        var discoveryResult: Result<Unit> = Result.success(Unit)
        var lastExposedSlugs: List<String> = emptyList()
        var lastRemovedSlugs: List<String> = emptyList()
        var lastExposedTimerSlugs: List<String> = emptyList()
        var lastRemovedTimerSlugs: List<String> = emptyList()
        var lastPublishedState: StateSnapshotPayload? = null
        var publishStateCount = 0
        val publishedEvents = mutableListOf<AlarmEventPayload>()
        val pendingCommands = mutableListOf<RemoteAlarmCommand>()

        override suspend fun publishDiscovery(
            settings: WakeBoxSettings,
            appVersion: String,
            exposedAlarms: List<ExposedAlarmSensor>,
            removedExposedSlugs: List<String>,
            exposedTimers: List<ExposedTimerSensor>,
            removedTimerSlugs: List<String>
        ): Result<Unit> {
            discoveryPublishCount++
            lastExposedSlugs = exposedAlarms.map { it.slug }
            lastRemovedSlugs = removedExposedSlugs
            lastExposedTimerSlugs = exposedTimers.map { it.slug }
            lastRemovedTimerSlugs = removedTimerSlugs
            return discoveryResult
        }

        override suspend fun clearDiscovery(
            settings: WakeBoxSettings,
            alarmSlugs: List<String>,
            timerSlugs: List<String>
        ): Result<Unit> {
            clearDiscoveryCount++
            lastClearedAlarmSlugs = alarmSlugs
            lastClearedTimerSlugs = timerSlugs
            return Result.success(Unit)
        }

        override suspend fun publishState(settings: WakeBoxSettings, state: StateSnapshotPayload): Result<Unit> {
            publishStateCount++
            lastPublishedState = state
            return Result.success(Unit)
        }
        override suspend fun publishHealth(settings: WakeBoxSettings, health: HealthSnapshot) = Result.success(Unit)
        override suspend fun runRingHandshake(
            settings: WakeBoxSettings,
            ringEvent: AlarmEventPayload,
            statePayload: StateSnapshotPayload,
            ackTimeoutMs: Long
        ): HandshakeResult {
            handshakeCount++
            publishedEvents += ringEvent
            return handshakeResult
        }

        override suspend fun publishEventWithRetry(
            settings: WakeBoxSettings,
            event: AlarmEventPayload,
            statePayload: StateSnapshotPayload,
            retryWindowMs: Long
        ): Result<Unit> {
            publishedEvents += event
            return Result.success(Unit)
        }

        override suspend fun testConnection(settings: WakeBoxSettings) = Result.success("ok")

        var failClear = false
        var invalidPayload: String? = null

        override suspend fun consumeCommands(
            settings: WakeBoxSettings,
            apply: suspend (payload: String, commands: List<RemoteAlarmCommand>) -> Unit,
            cleared: suspend () -> Unit
        ): Result<Unit> = runCatching {
            val invalid = invalidPayload
            if (invalid != null) {
                invalidPayload = null
                apply(invalid, emptyList())
                cleared()
            } else if (pendingCommands.isNotEmpty()) {
                apply(pendingCommands.toString(), pendingCommands.toList())
                if (failClear) throw IOException("connection lost")
                pendingCommands.clear()
                cleared()
            }
        }
    }

    private class FakeMediaServer(private val url: String) : RingtoneMediaServer {
        var running = false
        override fun startFor(ringtoneUri: String?): String? {
            running = true
            return url
        }

        override fun stop() {
            running = false
        }
    }
}
