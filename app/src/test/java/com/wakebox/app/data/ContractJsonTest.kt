package com.wakebox.app.data

import com.wakebox.app.model.AlarmAudioMode
import com.wakebox.app.model.AlarmEventPayload
import com.wakebox.app.model.AlarmEventType
import com.wakebox.app.model.AudioSource
import com.wakebox.app.model.ExposedAlarmSensor
import com.wakebox.app.model.ExposedTimerSensor
import com.wakebox.app.model.HealthSnapshot
import com.wakebox.app.model.NetworkType
import com.wakebox.app.model.PermissionSnapshot
import com.wakebox.app.model.RingKind
import com.wakebox.app.model.RingState
import com.wakebox.app.model.StateSnapshotPayload
import com.wakebox.app.model.TimerStatus
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class ContractJsonTest {

    private val zone = ZoneId.of("America/Chicago")

    @Test
    fun `base discovery contains 10 entities and exposed alarm discovery encodes entity payload`() {
        assertEquals(
            "custom_ha/device/wakebox_pixel_9/config",
            ContractJson.discoveryTopic("custom_ha", "pixel_9")
        )
        assertEquals(
            "custom_ha/sensor/wakebox_pixel_9/alarm_work/config",
            ContractJson.exposedAlarmDiscoveryTopic("custom_ha", "pixel_9", "work")
        )
        val json = JSONObject(
            ContractJson.encodeDiscovery(
                deviceId = "pixel_9",
                appVersion = "0.1.0",
                deviceName = "Bedroom Phone",
                entityPrefix = "bedroom_alarm",
                deviceModel = "Pixel 9"
            )
        )
        assertEquals("Bedroom Phone", json.getJSONObject("dev").getString("name"))
        assertEquals("Pixel 9", json.getJSONObject("dev").getString("model"))
        val cmps = json.getJSONObject("cmps")
        assertFalse(cmps.has("next_wakeup_alarm"))
        assertEquals(10, cmps.length())

        val expectedIds = mapOf(
            "next_alarm" to "sensor.bedroom_alarm_next_alarm",
            "snooze_until" to "sensor.bedroom_alarm_snooze_until",
            "state" to "sensor.bedroom_alarm_state",
            "audio_source" to "sensor.bedroom_alarm_audio_source",
            "snooze_count" to "sensor.bedroom_alarm_snooze_count",
            "active_alarm" to "sensor.bedroom_alarm_active_alarm",
            "ringing" to "binary_sensor.bedroom_alarm_ringing",
            "permission_health" to "binary_sensor.bedroom_alarm_permission_health",
            "last_heartbeat" to "sensor.bedroom_alarm_last_heartbeat",
            "alarm" to "event.bedroom_alarm_alarm"
        )
        for ((key, entityId) in expectedIds) {
            assertTrue("Missing component $key", cmps.has(key))
            assertEquals(entityId, cmps.getJSONObject(key).getString("default_entity_id"))
        }

        val triggerTime = ZonedDateTime.of(2026, 12, 4, 5, 30, 0, 0, zone)
        val exposedPayload = JSONObject(
            ContractJson.encodeExposedAlarmDiscovery(
                deviceId = "pixel_9",
                appVersion = "0.1.0",
                exposed = ExposedAlarmSensor(
                    slug = "work",
                    alarmId = "work",
                    label = "Work",
                    enabled = true,
                    haEnabled = true,
                    audioMode = AlarmAudioMode.HA_REMOTE_WITH_FALLBACK,
                    days = listOf("mon"),
                    nextTrigger = triggerTime
                ),
                deviceName = "Bedroom Phone",
                entityPrefix = "bedroom_alarm",
                deviceModel = "Pixel 9"
            )
        )
        assertEquals("sensor.bedroom_alarm_next_alarm_work", exposedPayload.getString("default_entity_id"))
        assertEquals("wakebox_pixel_9_alarm_work", exposedPayload.getString("unique_id"))
        assertTrue(exposedPayload.getString("value_template").contains(".get('work')"))
        assertTrue(exposedPayload.getString("json_attributes_template").contains("audio_mode"))
        assertEquals("wakebox_pixel_9", exposedPayload.getJSONObject("device").getJSONArray("identifiers").getString(0))
        assertEquals("https://github.com/pcmv-dev/wakebox", json.getJSONObject("o").getString("url"))

        val audioOptions = cmps.getJSONObject("audio_source").getJSONArray("options")
        assertEquals(listOf("none", "ha_remote", "phone_local", "both"), List(audioOptions.length()) { audioOptions.getString(it) })
    }

    @Test
    fun `state payload serializes null timestamps and exposed_alarms attributes`() {
        val now = ZonedDateTime.of(2026, 12, 3, 21, 15, 0, 0, zone)
        val trigger = ZonedDateTime.of(2026, 12, 4, 5, 30, 0, 0, zone)
        val state = StateSnapshotPayload(
            state = RingState.IDLE,
            nextAlarm = trigger,
            nextAlarmId = "work",
            nextAlarmLabel = "Work",
            nextAlarmHaEnabled = true,
            exposedAlarms = listOf(
                ExposedAlarmSensor(
                    slug = "work",
                    alarmId = "work",
                    label = "Work",
                    enabled = true,
                    haEnabled = true,
                    audioMode = AlarmAudioMode.HA_REMOTE_WITH_FALLBACK,
                    days = listOf("mon", "fri"),
                    nextTrigger = trigger
                ),
                ExposedAlarmSensor(
                    slug = "laundry",
                    alarmId = "laundry",
                    label = "Laundry",
                    enabled = false,
                    haEnabled = false,
                    audioMode = AlarmAudioMode.PHONE_LOCAL,
                    days = emptyList(),
                    nextTrigger = null
                )
            ),
            snoozeUntil = null,
            snoozeCount = 0,
            activeAlarmId = null,
            activeAlarmLabel = null,
            activeEventId = null,
            audioSource = AudioSource.NONE,
            updatedAt = now
        )
        val obj = JSONObject(ContractJson.encodeState(state))
        assertEquals(1, obj.getInt("schema_version"))
        assertEquals("idle", obj.getString("state"))
        assertFalse(obj.getBoolean("ringing"))
        assertFalse(obj.has("next_wakeup_alarm"))
        assertTrue(obj.isNull("snooze_until"))

        val exposedObj = obj.getJSONObject("exposed_alarms")
        val workObj = exposedObj.getJSONObject("work")
        assertTrue(workObj.getBoolean("enabled"))
        assertEquals("ha_remote_fallback", workObj.getString("audio_mode"))
        assertFalse(workObj.isNull("next_trigger"))

        val laundryObj = exposedObj.getJSONObject("laundry")
        assertFalse(laundryObj.getBoolean("enabled"))
        assertTrue(laundryObj.isNull("next_trigger"))
    }

    @Test
    fun `health event and ack payloads round-trip contract fields`() {
        val now = ZonedDateTime.of(2026, 12, 4, 5, 30, 0, 0, zone)
        val health = HealthSnapshot(
            timestamp = now,
            appVersion = "0.1.0",
            batteryPct = 87,
            isCharging = true,
            networkType = NetworkType.WIFI,
            permissions = PermissionSnapshot(
                exactAlarm = true,
                fullScreenIntent = true,
                notifications = true,
                batteryOptExempt = false
            ),
            scheduledCount = 1,
            nextAlarm = now
        )
        val healthObj = JSONObject(ContractJson.encodeHealth(health))
        assertFalse(healthObj.getBoolean("permissions_ok"))
        assertEquals("wifi", healthObj.getString("network_type"))
        assertFalse(healthObj.isNull("next_alarm"))
        assertFalse(healthObj.has("next_wakeup_alarm"))

        val event = AlarmEventPayload(
            eventType = AlarmEventType.RING,
            eventId = "20261204T053000-abc123",
            alarmId = "work",
            alarmLabel = "Work",
            haEnabled = true,
            audioMode = AlarmAudioMode.PHONE_LOCAL,
            scheduledAt = now,
            firedAt = now,
            snoozeUntil = null,
            snoozeCount = 0,
            mediaUrl = "http://10.1.1.76:42420/alarm_abc.mp3"
        )
        val eventObj = JSONObject(ContractJson.encodeEvent(event))
        assertEquals("ring", eventObj.getString("event_type"))
        assertEquals("phone_local", eventObj.getString("audio_mode"))
        assertFalse(eventObj.getBoolean("expects_ack"))
        assertTrue(eventObj.isNull("reason"))
        assertEquals("http://10.1.1.76:42420/alarm_abc.mp3", eventObj.getString("media_url"))

        val ack = ContractJson.decodeAck(
            """{"schema_version":1,"event_id":"20261204T053000-abc123","handled":true,"reason":"speaker_playing","responder":"wakebox_blueprint","timestamp":"2026-12-04T05:30:03-06:00"}"""
        )
        assertNotNull(ack)
        assertTrue(ack!!.handled)
        assertEquals("speaker_playing", ack.reason)

        val cmd = ContractJson.decodeCommand(
            """{"command_id":"cmd1","action":"upsert_alarm","target_slug":"work","hour":7,"minute":30,"enabled":true}"""
        )
        assertNotNull(cmd)
        assertEquals("upsert_alarm", cmd!!.action)
        assertEquals("work", cmd.targetSlug)
        assertEquals(7, cmd.hour)
        assertEquals(30, cmd.minute)
        assertEquals(true, cmd.enabled)
    }

    @Test
    fun `exposed timer discovery, state exposed_timers, and event kind serialize cleanly`() {
        val now = ZonedDateTime.of(2026, 12, 4, 14, 0, 0, 0, zone)
        val endsAt = now.plusHours(2)

        assertEquals(
            "homeassistant/sensor/wakebox_pixel_9/timer_nap_time/config",
            ContractJson.exposedTimerDiscoveryTopic("homeassistant", "pixel_9", "nap_time")
        )

        val exposedTimer = ExposedTimerSensor(
            slug = "nap_time",
            timerId = "timer_nap",
            label = "Nap Time",
            status = TimerStatus.RUNNING,
            durationSeconds = 7200L,
            remainingSeconds = 7200L,
            haEnabled = true,
            audioMode = AlarmAudioMode.HA_REMOTE_WITH_FALLBACK,
            endsAt = endsAt
        )
        val discoveryObj = JSONObject(
            ContractJson.encodeExposedTimerDiscovery(
                deviceId = "pixel_9",
                appVersion = "0.1.0",
                exposed = exposedTimer,
                deviceName = "Bedroom Phone",
                entityPrefix = "bedroom_alarm",
                deviceModel = "Pixel 9"
            )
        )
        assertEquals("sensor.bedroom_alarm_timer_nap_time", discoveryObj.getString("default_entity_id"))
        assertEquals("wakebox_pixel_9_timer_nap_time", discoveryObj.getString("unique_id"))
        assertTrue(discoveryObj.getString("value_template").contains("exposed_timers"))
        assertTrue(discoveryObj.getString("value_template").contains("nap_time"))

        val stateObj = JSONObject(
            ContractJson.encodeState(
                StateSnapshotPayload(
                    state = RingState.RINGING,
                    nextAlarm = null,
                    nextAlarmId = null,
                    nextAlarmLabel = null,
                    nextAlarmHaEnabled = null,
                    exposedTimers = listOf(exposedTimer),
                    snoozeUntil = null,
                    snoozeCount = 0,
                    activeAlarmId = "timer_nap",
                    activeAlarmLabel = "Nap Time",
                    activeEventId = "ev1",
                    activeKind = RingKind.TIMER,
                    audioSource = AudioSource.HA_REMOTE,
                    updatedAt = now
                )
            )
        )
        assertEquals("timer", stateObj.getString("active_kind"))
        val napState = stateObj.getJSONObject("exposed_timers").getJSONObject("nap_time")
        assertEquals("running", napState.getString("status"))
        assertEquals(7200L, napState.getLong("duration_s"))
        assertEquals(7200L, napState.getLong("remaining_s"))
        assertFalse(napState.isNull("ends_at"))

        val eventObj = JSONObject(
            ContractJson.encodeEvent(
                AlarmEventPayload(
                    eventType = AlarmEventType.RING,
                    eventId = "ev1",
                    alarmId = "timer_nap",
                    alarmLabel = "Nap Time",
                    haEnabled = true,
                    audioMode = AlarmAudioMode.HA_REMOTE_WITH_FALLBACK,
                    scheduledAt = endsAt,
                    firedAt = endsAt,
                    snoozeUntil = null,
                    snoozeCount = 0,
                    kind = RingKind.TIMER
                )
            )
        )
        assertEquals("timer", eventObj.getString("kind"))
    }

    @Test
    fun `decodeCommands supports single object, array, wrapper, and rich alarm and timer fields`() {
        val single = ContractJson.decodeCommands(
            """{"command_id":"c1","action":"skip_next","target_slug":"work","skip_next":true}"""
        )
        assertEquals(1, single.size)
        assertEquals("skip_next", single[0].action)
        assertEquals("work", single[0].targetSlug)
        assertEquals(true, single[0].skipNext)

        val batch = ContractJson.decodeCommands(
            """
            {
              "commands": [
                {
                  "command_id": "c2",
                  "action": "upsert_alarm",
                  "target_slug": "work",
                  "hour": 6,
                  "minute": 15,
                  "days": ["mon", "wed", 5],
                  "snooze_minutes": 10,
                  "escalation_minutes": 4,
                  "ha_enabled": true,
                  "audio_mode": "phone_local"
                },
                {
                  "command_id": "c3",
                  "action": "timer_start",
                  "target_slug": "nap_time",
                  "duration_s": 1800
                }
              ]
            }
            """.trimIndent()
        )
        assertEquals(2, batch.size)
        assertEquals(
            setOf(java.time.DayOfWeek.MONDAY, java.time.DayOfWeek.WEDNESDAY, java.time.DayOfWeek.FRIDAY),
            batch[0].days
        )
        assertEquals(10, batch[0].snoozeMinutes)
        assertEquals(4, batch[0].escalationMinutes)
        assertEquals(true, batch[0].haEnabled)
        assertEquals(AlarmAudioMode.PHONE_LOCAL, batch[0].audioMode)
        assertEquals("timer_start", batch[1].action)
        assertEquals(1800L, batch[1].durationSeconds)

        val arr = ContractJson.decodeCommands(
            """[{"action":"timer_pause","target_timer_id":"timer_1"},{"action":"timer_cancel","target_timer_id":"timer_1"}]"""
        )
        assertEquals(listOf("timer_pause", "timer_cancel"), arr.map { it.action })
    }

    @Test
    fun `decodeCommands skips only the malformed command object in a batch`() {
        val good = """{"command_id":"c1","action":"skip_next","target_slug":"work","skip_next":true}"""
        val bad = """{"command_id":"c2","action":"toggle_alarm","target_slug":"work","enabled":"maybe"}"""

        val fromArray = ContractJson.decodeCommands("[$good,$bad]")
        assertEquals(listOf("c1"), fromArray.map { it.commandId })

        val fromWrapper = ContractJson.decodeCommands("""{"commands":[$good,$bad]}""")
        assertEquals(listOf("c1"), fromWrapper.map { it.commandId })

        val singleBad = ContractJson.decodeCommands(bad)
        assertEquals(0, singleBad.size)
    }
}
