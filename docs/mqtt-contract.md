# WakeBox MQTT & Home Assistant Discovery Contract

Status: locked specification (v1). Last updated: 2026-12-03.

## 1. Overview & Connection

- **Broker:** Any LAN or TLS-enabled MQTT broker (e.g. HAOS `core_mosquitto` on `tcp://<broker_host>:1883` or `ssl://<broker_host>:8883`).
- **Authentication:** Configured in WakeBox **Settings** (never hardcoded in source files or documentation).
- **Target Home Assistant:** Core `2026.x+` with MQTT Discovery enabled (configurable `discovery_prefix`, default `homeassistant`).
- **Namespace:** `wakebox/<device_id>/...`
  - `<device_id>` defaults to a sanitized slug of the phone model (`Build.MODEL`) on fresh installs and can be customized in **Settings**.
- **Timestamp format:** ISO-8601 with explicit local offset (e.g., `2026-12-04T05:30:00-06:00`) or JSON `null` when unset.
- **Connection lifecycle:** Short-lived connections only — no permanent overnight TCP socket and no MQTT Last Will & Testament (LWT).
  - Normal state/health updates: connect → publish (`QoS=1`) → clean disconnect.
  - Active ring handshake: connect → subscribe to `ack` → publish `ring` → await ACK/NACK or timeout → disconnect cleanly.

---

## 2. Topic Map

| Topic | Direction | Retain | QoS | Purpose |
| :--- | :--- | :---: | :---: | :--- |
| `<discovery_prefix>/device/wakebox_<device_id>/config` | App → HA | `true` | `1` | Atomic HA MQTT Device Discovery payload (creates device + 10 static entities) |
| `<discovery_prefix>/sensor/wakebox_<device_id>/alarm_<slug>/config` | App → HA | `true` | `1` | Per-alarm opt-in HA sensor discovery (up to 5); empty payload (`""`) deletes entity on alarm delete/rename |
| `<discovery_prefix>/sensor/wakebox_<device_id>/timer_<slug>/config` | App → HA | `true` | `1` | Per-timer opt-in HA sensor discovery (up to 5); empty payload (`""`) deletes entity on timer delete/rename |
| `wakebox/<device_id>/state` | App → HA | `true` | `1` | Canonical alarm state snapshot (`idle`, `ringing`, `snoozed`, etc.) |
| `wakebox/<device_id>/health` | App → HA | `true` | `1` | Periodic `WorkManager` heartbeat & permission health snapshot |
| `wakebox/<device_id>/event` | App → HA | `false` | `1` | Real-time lifecycle events (`ring`, `snooze`, `dismiss`, `escalate`, `fallback`, `missed`) |
| `wakebox/<device_id>/ack` | HA → App | `false` | `1` | Real-time ACK/NACK from HA correlated by `event_id` |
| `wakebox/<device_id>/cmd` | HA → App | `true` | `1` | Retained 2-way command(s) (single object, JSON array, or `{"commands": [...]}`) for alarms (`upsert_alarm`, `toggle_alarm`, `skip_next`, `delete_alarm`) and timers (`timer_start`, `timer_pause`, `timer_cancel`, `timer_delete`), consumed on app open or 15-min `WorkManager` poll (zero idle socket) and cleared only after the change is saved. The broker keeps just the latest retained message, so send several changes as one array. Target resolution (alarms and timers): `target_alarm_id`/`target_timer_id` first, then `target_slug`; `label` (case-insensitive) matches only when neither id nor slug is present. `upsert_alarm` creation requires only `hour`; a missing `minute` defaults to `0` |

---

## 3. Payload Schemas & Examples

### 3.1 `state` (`wakebox/joel_phone/state`)

Published (`retain=true`, `QoS=1`) whenever an alarm is created/edited/toggled/deleted, or on any state transition (`ring`, `snooze`, `dismiss`, `escalate`, `fallback`).

- `schema_version`: integer (`1`)
- `state`: `"idle" | "ringing" | "snoozed" | "escalating" | "fallback_ringing"`
- `ringing`: boolean (`true` for `ringing`, `escalating`, `fallback_ringing`; `false` otherwise)
- `next_alarm`: ISO-8601 string or `null` — soonest enabled base alarm of *any* type (`ha_enabled` true or false). **Never shifted by snooze.**
- `next_alarm_id`: string or `null`
- `next_alarm_label`: string or `null`
- `next_alarm_ha_enabled`: boolean or `null`
- `exposed_alarms`: object keyed by sanitized alarm slug (up to `5` alarms where `ha_enabled == true`):
  - `next_trigger`: ISO-8601 string or `null` (`null` / HA `unknown` when that alarm is disabled; never shifted by snooze)
  - `label`: original alarm label
  - `enabled`: boolean
  - `ha_enabled`: boolean
  - `audio_mode`: `"ha_remote_fallback" | "phone_local" | "silent_vibrate"`
  - `days`: array of 3-letter lowercase weekdays (`["mon", "tue", ...]`, empty for one-shot)
- `exposed_timers`: object keyed by sanitized timer slug (up to `5` timers where `ha_enabled == true`):
  - `ends_at`: ISO-8601 string or `null` (`null` / HA `unknown` when idle or paused)
  - `label`: original timer label
  - `status`: `"idle" | "running" | "paused"`
  - `duration_s`: configured duration in seconds
  - `remaining_s`: remaining seconds when running/paused, or `null` when idle
  - `ha_enabled`: boolean
  - `audio_mode`: `"ha_remote_fallback" | "phone_local" | "silent_vibrate"`
- `snooze_until`: ISO-8601 string or `null`
- `snooze_count`: integer (resets to `0` on dismiss)
- `active_alarm_id`: string or `null`
- `active_alarm_label`: string or `null`
- `active_event_id`: string or `null`
- `active_kind`: `"alarm" | "timer"` or `null`
- `audio_source`: `"none" | "ha_remote" | "phone_local" | "both"`
- `updated_at`: ISO-8601 string

Example (`idle` with a 05:30 work alarm scheduled and exposed):

```json
{
  "schema_version": 1,
  "state": "idle",
  "ringing": false,
  "next_alarm": "2026-12-04T05:30:00-06:00",
  "next_alarm_id": "alarm_work_0530",
  "next_alarm_label": "Work",
  "next_alarm_ha_enabled": true,
  "exposed_alarms": {
    "work": {
      "next_trigger": "2026-12-04T05:30:00-06:00",
      "label": "Work",
      "enabled": true,
      "ha_enabled": true,
      "audio_mode": "ha_remote_fallback",
      "days": ["mon", "tue", "wed", "thu", "fri"]
    }
  },
  "snooze_until": null,
  "snooze_count": 0,
  "active_alarm_id": null,
  "active_alarm_label": null,
  "active_event_id": null,
  "audio_source": "none",
  "updated_at": "2026-12-03T21:15:00-06:00"
}
```

### 3.2 `health` (`wakebox/joel_phone/health`)

Published (`retain=true`, `QoS=1`) by `WorkManager` every `HEARTBEAT_INTERVAL_HOURS` (and on app open/settings change).

- `schema_version`: integer (`1`)
- `timestamp`: ISO-8601 string
- `app_version`: string
- `battery_pct`: integer (`0–100`)
- `is_charging`: boolean
- `network_type`: `"wifi" | "cellular" | "vpn" | "none"` — determined via `ConnectivityManager` transport capabilities + LAN broker reachability so the app **never requires Android background location permission** to read a Wi-Fi SSID.
- `permissions_ok`: boolean — logical AND of all four flags in `permissions`.
- `permissions`:
  - `exact_alarm`: boolean (`AlarmManager.canScheduleExactAlarms()`)
  - `full_screen_intent`: boolean (`NotificationManager.canUseFullScreenIntent()`)
  - `notifications`: boolean (`NotificationManagerCompat.areNotificationsEnabled()`)
  - `battery_opt_exempt`: boolean (`PowerManager.isIgnoringBatteryOptimizations()`)
- `scheduled_count`: integer (total enabled alarms currently registered in `AlarmManager`)
- `next_alarm`: ISO-8601 string or `null`

Example:

```json
{
  "schema_version": 1,
  "timestamp": "2026-12-04T03:00:00-06:00",
  "app_version": "0.1.0",
  "battery_pct": 87,
  "is_charging": true,
  "network_type": "wifi",
  "permissions_ok": true,
  "permissions": {
    "exact_alarm": true,
    "full_screen_intent": true,
    "notifications": true,
    "battery_opt_exempt": true
  },
  "scheduled_count": 1,
  "next_alarm": "2026-12-04T05:30:00-06:00"
}
```

### 3.3 `event` (`wakebox/joel_phone/event`)

Published (`retain=false`, `QoS=1`) on real-time transitions. Uses `event_type` to match Home Assistant's MQTT `event` platform schema directly.

- `schema_version`: integer (`1`)
- `event_type`: `"ring" | "snooze" | "dismiss" | "escalate" | "fallback" | "missed"`
- `event_id`: unique string per ring cycle (e.g., `20261204T053000-a1b2c3`)
- `kind`: `"alarm" | "timer"`
- `alarm_id`: string
- `alarm_label`: string
- `ha_enabled`: boolean
- `audio_mode`: `"ha_remote_fallback" | "phone_local" | "silent_vibrate"`
- `expects_ack`: boolean (`true` only when `ha_enabled == true` and `audio_mode == "ha_remote_fallback"`)
- `scheduled_at`: ISO-8601 string or `null`
- `fired_at`: ISO-8601 string
- `snooze_until`: ISO-8601 string or `null`
- `snooze_count`: integer
- `reason`: string or `null` — e.g. `"user_swipe"`, `"auto_timeout"`, `"ack_timeout"`, `"nack_received"`, `"broker_unreachable"`, `"off_wifi"`, `"late_wake"`
- `media_url`: string or `null` — ephemeral LAN HTTP URL (`http://<phone-ip>:<port>/alarm_<token>.mp3`) active while ringing on Wi-Fi when a custom or bundled audio file is available, allowing HA speakers to stream the phone's chosen sound directly.

Example (`ring`):

```json
{
  "schema_version": 1,
  "event_type": "ring",
  "event_id": "20261204T053000-a1b2c3",
  "alarm_id": "alarm_work_0530",
  "alarm_label": "Work",
  "ha_enabled": true,
  "audio_mode": "ha_remote_fallback",
  "expects_ack": true,
  "scheduled_at": "2026-12-04T05:30:00-06:00",
  "fired_at": "2026-12-04T05:30:00-06:00",
  "snooze_until": null,
  "snooze_count": 0,
  "reason": null,
  "media_url": "http://10.1.1.76:42420/alarm_9f8e7d6c5b.mp3"
}
```

### 3.4 `ack` (`wakebox/joel_phone/ack`)

Published by Home Assistant (`retain=false`, `QoS=1`) in response to a `ring` event. App correlates strictly by `event_id` and ignores any mismatched or stale messages.

- `schema_version`: integer (`1`)
- `event_id`: echoed from `ring` event
- `handled`: boolean (`true` = ACK, `false` = NACK)
- `reason`:
  - When `handled: true`: `"nest_playing"`
  - When `handled: false`: `"not_home" | "not_workday" | "alarm_toggle_off" | "ha_disabled_on_alarm" | "nest_failed" | "already_dismissed"`
- `responder`: `"ha_morning_routine"`
- `timestamp`: ISO-8601 string

Example ACK:

```json
{
  "schema_version": 1,
  "event_id": "20261204T053000-a1b2c3",
  "handled": true,
  "reason": "nest_playing",
  "responder": "ha_morning_routine",
  "timestamp": "2026-12-04T05:30:03-06:00"
}
```

Example NACK (immediate local playback on phone):

```json
{
  "schema_version": 1,
  "event_id": "20261204T053000-a1b2c3",
  "handled": false,
  "reason": "not_home",
  "responder": "ha_morning_routine",
  "timestamp": "2026-12-04T05:30:00-06:00"
}
```

---

## 4. Home Assistant MQTT Device Discovery

Publishing an atomic payload to `homeassistant/device/wakebox_joel_phone/config` (`retain=true`, `QoS=1`) creates the **WakeBox** device (`identifiers: ["wakebox_joel_phone"]`) and its 10 static entities below. Up to 5 opt-in per-alarm sensors are published on individual MQTT Entity Discovery topics (`homeassistant/sensor/wakebox_joel_phone/alarm_<slug>/config`, `retain=true`, `QoS=1`) referencing the same `device.identifiers`. When an exposed alarm is deleted, renamed, or its HA sensor toggle is turned off, WakeBox publishes an empty retained payload (`""`) to the old entity's discovery topic so Home Assistant cleanly deletes that entity; when an exposed alarm is merely toggled off, its `next_trigger` becomes `null` so the HA entity resets to `unknown` without breaking automations. WakeBox tracks a SHA-256 fingerprint and the active slug set in Direct Boot storage so offline edits synchronize automatically on reconnect.

### Discovered Entity Map

| Topic / Key | Resulting HA `entity_id` | Platform | Source Topic |
| :--- | :--- | :--- | :--- |
| `cmps.next_alarm` | `sensor.wakebox_next_alarm` | `sensor` (`timestamp`) | `wakebox/joel_phone/state` |
| `cmps.snooze_until` | `sensor.wakebox_snooze_until` | `sensor` (`timestamp`) | `wakebox/joel_phone/state` |
| `cmps.state` | `sensor.wakebox_state` | `sensor` (`enum`) | `wakebox/joel_phone/state` |
| `cmps.audio_source` | `sensor.wakebox_audio_source` | `sensor` (`enum`) | `wakebox/joel_phone/state` |
| `cmps.snooze_count` | `sensor.wakebox_snooze_count` | `sensor` (`measurement`) | `wakebox/joel_phone/state` |
| `cmps.active_alarm` | `sensor.wakebox_active_alarm` | `sensor` | `wakebox/joel_phone/state` |
| `cmps.ringing` | `binary_sensor.wakebox_ringing` | `binary_sensor` | `wakebox/joel_phone/state` |
| `cmps.permission_health` | `binary_sensor.wakebox_permission_health` | `binary_sensor` (`problem`, diagnostic) | `wakebox/joel_phone/health` |
| `cmps.last_heartbeat` | `sensor.wakebox_last_heartbeat` | `sensor` (`timestamp`, diagnostic) | `wakebox/joel_phone/health` |
| `cmps.alarm` | `event.wakebox_alarm` | `event` | `wakebox/joel_phone/event` |
| `.../alarm_<slug>/config` *(max 5)* | `sensor.wakebox_next_alarm_<slug>` | `sensor` (`timestamp`) | `wakebox/joel_phone/state` |
| `.../timer_<slug>/config` *(max 5)* | `sensor.wakebox_timer_<slug>` | `sensor` (`timestamp`) | `wakebox/joel_phone/state` |

### Base Device Discovery Payload (`homeassistant/device/wakebox_joel_phone/config`)

```json
{
  "dev": {
    "identifiers": ["wakebox_joel_phone"],
    "name": "WakeBox",
    "manufacturer": "WakeBox",
    "model": "WakeBox Android",
    "sw_version": "0.1.0"
  },
  "o": {
    "name": "WakeBox",
    "sw": "0.1.0",
    "url": "https://github.com/pcmv-dev/wakebox"
  },
  "cmps": {
    "next_alarm": {
      "p": "sensor",
      "name": "Next Alarm",
      "default_entity_id": "sensor.wakebox_next_alarm",
      "unique_id": "wakebox_joel_phone_next_alarm",
      "device_class": "timestamp",
      "icon": "mdi:alarm",
      "state_topic": "wakebox/joel_phone/state",
      "value_template": "{{ value_json.next_alarm if value_json.next_alarm else none }}",
      "json_attributes_topic": "wakebox/joel_phone/state",
      "json_attributes_template": "{{ {'alarm_id': value_json.next_alarm_id, 'label': value_json.next_alarm_label, 'ha_enabled': value_json.next_alarm_ha_enabled} | tojson }}"
    },
    "snooze_until": {
      "p": "sensor",
      "name": "Snooze Until",
      "default_entity_id": "sensor.wakebox_snooze_until",
      "unique_id": "wakebox_joel_phone_snooze_until",
      "device_class": "timestamp",
      "icon": "mdi:alarm-snooze",
      "state_topic": "wakebox/joel_phone/state",
      "value_template": "{{ value_json.snooze_until if value_json.snooze_until else none }}"
    },
    "state": {
      "p": "sensor",
      "name": "State",
      "default_entity_id": "sensor.wakebox_state",
      "unique_id": "wakebox_joel_phone_state",
      "device_class": "enum",
      "options": ["idle", "ringing", "snoozed", "escalating", "fallback_ringing"],
      "icon": "mdi:state-machine",
      "state_topic": "wakebox/joel_phone/state",
      "value_template": "{{ value_json.state }}"
    },
    "audio_source": {
      "p": "sensor",
      "name": "Audio Source",
      "default_entity_id": "sensor.wakebox_audio_source",
      "unique_id": "wakebox_joel_phone_audio_source",
      "device_class": "enum",
      "options": ["none", "ha_remote", "phone_local", "both"],
      "icon": "mdi:speaker-wireless",
      "state_topic": "wakebox/joel_phone/state",
      "value_template": "{{ value_json.audio_source }}"
    },
    "snooze_count": {
      "p": "sensor",
      "name": "Snooze Count",
      "default_entity_id": "sensor.wakebox_snooze_count",
      "unique_id": "wakebox_joel_phone_snooze_count",
      "state_class": "measurement",
      "icon": "mdi:counter",
      "state_topic": "wakebox/joel_phone/state",
      "value_template": "{{ value_json.snooze_count }}"
    },
    "active_alarm": {
      "p": "sensor",
      "name": "Active Alarm",
      "default_entity_id": "sensor.wakebox_active_alarm",
      "unique_id": "wakebox_joel_phone_active_alarm",
      "icon": "mdi:label-outline",
      "state_topic": "wakebox/joel_phone/state",
      "value_template": "{{ value_json.active_alarm_label if value_json.active_alarm_label else 'none' }}"
    },
    "ringing": {
      "p": "binary_sensor",
      "name": "Ringing",
      "default_entity_id": "binary_sensor.wakebox_ringing",
      "unique_id": "wakebox_joel_phone_ringing",
      "icon": "mdi:bell-ring",
      "state_topic": "wakebox/joel_phone/state",
      "value_template": "{{ 'ON' if value_json.ringing else 'OFF' }}"
    },
    "permission_health": {
      "p": "binary_sensor",
      "name": "Permission Problem",
      "default_entity_id": "binary_sensor.wakebox_permission_health",
      "unique_id": "wakebox_joel_phone_permission_health",
      "device_class": "problem",
      "entity_category": "diagnostic",
      "state_topic": "wakebox/joel_phone/health",
      "value_template": "{{ 'OFF' if value_json.permissions_ok else 'ON' }}",
      "json_attributes_topic": "wakebox/joel_phone/health",
      "json_attributes_template": "{{ value_json.permissions | tojson }}"
    },
    "last_heartbeat": {
      "p": "sensor",
      "name": "Last Heartbeat",
      "default_entity_id": "sensor.wakebox_last_heartbeat",
      "unique_id": "wakebox_joel_phone_last_heartbeat",
      "device_class": "timestamp",
      "entity_category": "diagnostic",
      "icon": "mdi:heart-pulse",
      "state_topic": "wakebox/joel_phone/health",
      "value_template": "{{ value_json.timestamp }}",
      "json_attributes_topic": "wakebox/joel_phone/health",
      "json_attributes_template": "{{ {'battery_pct': value_json.battery_pct, 'is_charging': value_json.is_charging, 'network_type': value_json.network_type, 'app_version': value_json.app_version, 'scheduled_count': value_json.scheduled_count} | tojson }}"
    },
    "alarm": {
      "p": "event",
      "name": "Alarm Event",
      "default_entity_id": "event.wakebox_alarm",
      "unique_id": "wakebox_joel_phone_alarm_event",
      "icon": "mdi:alarm-light",
      "state_topic": "wakebox/joel_phone/event",
      "event_types": ["ring", "snooze", "dismiss", "escalate", "fallback", "missed"]
    }
  }
}
```

### Opt-In Per-Alarm Discovery Payload (`homeassistant/sensor/wakebox_joel_phone/alarm_work/config`)

```json
{
  "name": "Next Alarm (Work)",
  "default_entity_id": "sensor.wakebox_next_alarm_work",
  "unique_id": "wakebox_joel_phone_alarm_work",
  "device_class": "timestamp",
  "icon": "mdi:alarm-check",
  "state_topic": "wakebox/joel_phone/state",
  "value_template": "{{ (value_json.get('exposed_alarms', {}).get('work') or {}).get('next_trigger') or none }}",
  "json_attributes_topic": "wakebox/joel_phone/state",
  "json_attributes_template": "{% set a = value_json.get('exposed_alarms', {}).get('work') or {} %}{{ {'label': a.get('label'), 'enabled': a.get('enabled'), 'ha_enabled': a.get('ha_enabled'), 'audio_mode': a.get('audio_mode'), 'days': a.get('days', [])} | tojson }}",
  "device": {
    "identifiers": ["wakebox_joel_phone"],
    "name": "WakeBox",
    "manufacturer": "WakeBox",
    "model": "WakeBox Android",
    "sw_version": "0.1.0"
  },
  "origin": {
    "name": "WakeBox",
    "sw": "0.1.0",
    "url": "https://github.com/pcmv-dev/wakebox"
  }
}
```

### Opt-In Per-Timer Discovery Payload (`homeassistant/sensor/wakebox_joel_phone/timer_nap_time/config`)

```json
{
  "name": "Timer (Nap Time)",
  "default_entity_id": "sensor.wakebox_timer_nap_time",
  "unique_id": "wakebox_joel_phone_timer_nap_time",
  "device_class": "timestamp",
  "icon": "mdi:timer-outline",
  "state_topic": "wakebox/joel_phone/state",
  "value_template": "{{ (value_json.get('exposed_timers', {}).get('nap_time') or {}).get('ends_at') or none }}",
  "json_attributes_topic": "wakebox/joel_phone/state",
  "json_attributes_template": "{% set t = value_json.get('exposed_timers', {}).get('nap_time') or {} %}{{ {'label': t.get('label'), 'status': t.get('status'), 'duration_s': t.get('duration_s'), 'remaining_s': t.get('remaining_s'), 'ha_enabled': t.get('ha_enabled'), 'audio_mode': t.get('audio_mode')} | tojson }}",
  "device": {
    "identifiers": ["wakebox_joel_phone"],
    "name": "WakeBox",
    "manufacturer": "WakeBox",
    "model": "WakeBox Android",
    "sw_version": "0.1.0"
  },
  "origin": {
    "name": "WakeBox",
    "sw": "0.1.0",
    "url": "https://github.com/pcmv-dev/wakebox"
  }
}
```

---

## 5. Handshake Sequence & Timing Constants

```mermaid
sequenceDiagram
    participant Phone as WakeBox App (Phone)
    participant Broker as Mosquitto (10.1.1.25)
    participant HA as Home Assistant
    participant Nest as Bedroom Nest Audio

    Note over Phone: Alarm fires (PARTIAL_WAKE_LOCK + FSI)
    alt Off Wi-Fi / ha_enabled == false
        Phone->>Phone: Fast-fail immediately to local audio
    else LAN Wi-Fi eligible & ha_enabled == true
        Phone->>Broker: Connect + SUBSCRIBE wakebox/joel_phone/ack
        Phone->>Broker: PUBLISH event=ring (event_id) + state=ringing
        Broker->>HA: Deliver event=ring
        alt Guards fail (not home / off day / toggle off)
            HA->>Broker: PUBLISH ack (handled=false, reason=...)
            Broker->>Phone: Deliver NACK
            Phone->>Phone: Immediate fallback to local audio
        else Guards pass
            HA->>Nest: Start morning_alarm_music loop
            alt Nest reaches playing <= 6s (and not already dismissed)
                HA->>Broker: PUBLISH ack (handled=true, reason=nest_playing)
                Broker->>Phone: Deliver ACK
                Note over Phone: Keep screen takeover active, stay silent unless escalated
            else Nest fails / times out at 6s
                HA->>Broker: PUBLISH ack (handled=false, reason=nest_failed)
                Phone->>Phone: Fallback to local audio (latest by 8s ACK timeout)
            end
        end
    end

    Note over Phone,Nest: After DEFAULT_ESCALATION_MINUTES without dismiss
    Phone->>Phone: Always engage/ramp local phone audio + publish event=escalate
    Note over Phone,Nest: User swipes Dismiss (even during Nest buffering)
    Phone->>Broker: PUBLISH event=dismiss (QoS 1, retry up to 10s) + state=idle
    HA->>Nest: Stop playback, run morning briefing
```

### Default Timing & Retry Constants

| Constant | Default | Notes |
| :--- | :--- | :--- |
| `MQTT_CONNECT_TIMEOUT_MS` | `2500` | Fast-fail if broker unreachable on LAN |
| `ACK_WAIT_TIMEOUT_MS` | `8000` | Covers 2–5 s Google Cast wake/buffer + margin |
| `HANDSHAKE_DEADLINE_MS` | `ACK_WAIT_TIMEOUT_MS` + `2000` | Counted from the start of the ring; local audio starts by then even if the network stalls |
| `MQTT_OPERATION_TIMEOUT_MS` | `2000` | Limit on each publish / subscribe |
| `HA_CAST_PLAYING_TIMEOUT_S` | `6` | HA aborts Cast wait & sends NACK `nest_failed` at 6 s so phone falls back cleanly before 8 s |
| `DISMISS_PUBLISH_RETRY_MS` | `10000` | Retry QoS 1 dismiss/snooze publish on a brief Wi-Fi blip |
| `QUEUED_EVENT_MAX_AGE_MS` | `600000` | An unsent `dismiss` / `snooze` is retried in the background for up to 10 min, unless a new ring starts. Delivery is at-least-once: HA should ignore a repeated `event_id` + `event_type` |
| `HEARTBEAT_INTERVAL_HOURS` | `2` | `WorkManager` periodic health publish (HA alerts if stale > 6 h or `permission_health` turns `on`) |
| `COMMAND_POLL_INTERVAL_MINUTES` | `15` | `WorkManager` (`NetworkType.CONNECTED`) periodic `cmd` poll |
| `DEFAULT_SNOOZE_MINUTES` | `9` | Configurable per alarm or globally |
| `DEFAULT_ESCALATION_MINUTES` | `3` | Always engages/ramps local phone audio + screen takeover even if HA acked |
| `LATE_WAKE_THRESHOLD_MINUTES` | `2` | If alarm fires > 2 min late, emit `missed` event + ring locally immediately |

---

## 6. Home Assistant Side Wiring Preview (Rollout Step 2)

> Not yet applied to live HA — listed here as the exact wiring plan for Rollout Step 2.

1. **`automation.sync_phone_next_alarm_to_work_alarm`:**
   - Replace `sensor.joel_next_alarm` (`com.google.android.deskclock`) trigger with the user's chosen exposed alarm sensor (for example, `sensor.wakebox_next_alarm_work`).
   - Updates `input_datetime.wakeup` with local `HH:MM:SS`. Because exposed alarm sensors exclude snoozes and unrelated alarms, `input_datetime.wakeup` never shifts on snooze or afternoon naps.
2. **`automation.sync_phone_alarm_presence_to_master_alarm`:**
   - Trigger on that exposed alarm sensor becoming valid vs. `unknown`/`unavailable` to manage `input_boolean.morning_alarm_toggle`.
3. **`automation.joel_morning_routine`:**
   - Keep `input_datetime.wakeup - 3 min` as the **pre-wake** trigger (stop sleep sound + fade up bed light).
   - Add MQTT trigger on `wakebox/joel_phone/event` for `ring`, `snooze`, and `dismiss`:
     - On `ring`: check `person.joel == 'home'`, `calendar.work_schedule == 'on'`, `input_boolean.morning_alarm_toggle == 'on'`, and `trigger.payload_json.ha_enabled == true`. If any fail → immediately publish NACK to `wakebox/joel_phone/ack`. If all pass → check `dismiss` wasn't already received for `event_id`, start `script.morning_alarm_music`, wait up to 6 s for `media_player.bedroom_nest_audio_cast` state `playing`, and publish ACK (`handled: true`) or NACK (`nest_failed`).
     - On `snooze`: pause/stop Nest playback, wait for next `ring` event.
     - On `dismiss`: stop Nest playback, run smart lamp + Harley briefing + outer-ring ceiling light.
4. **Watchdog automation:**
   - Alert Joel if `sensor.wakebox_last_heartbeat` is older than 6 hours (while at home) or if `binary_sensor.wakebox_permission_health` turns `on`.

### Rollout Step 2 Smoke Test (via HA `mqtt.publish`)

Once the HA automations are wired, prove the entire HA side before writing Android code:
1. Publish the Discovery JSON (Section 4) to `homeassistant/device/wakebox_joel_phone/config` (`retain: true`). Verify the **WakeBox** device and all entities appear in HA.
2. Publish the `state` JSON (Section 3.1) to `wakebox/joel_phone/state` (`retain: true`) and confirm `sensor.wakebox_next_alarm_work` updates cleanly.
3. Publish a test `ring` payload (Section 3.3) to `wakebox/joel_phone/event` and confirm `wakebox/joel_phone/ack` receives the expected ACK or NACK with matching `event_id`.
4. Publish a test `dismiss` payload with the same `event_id` and confirm the Nest stops and the briefing runs.
