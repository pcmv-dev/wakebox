# WakeBox (HA Alarm App — Android) — Project Plan

Status: idea / design only. Nothing built yet. Updated 2026-12-03.

## Build Split (AGY Backend → Claude GUI)

- **Stack:** Native Kotlin (Jetpack Compose). OS alarm plumbing (`setAlarmClock`, Direct Boot, full-screen intents, wake locks, audio routing) is handled directly without cross-platform wrapper friction.
- **Phase A — AGY (Backend & Verification):** Implements and tests the full backend (`data/`, `engine/`, `mqtt/`, `HaBridge` interface, foreground service, Direct Boot storage, `WorkManager` heartbeat, ViewModel `StateFlow` / action contracts) plus a minimal functional debug UI to verify everything end-to-end on device.
- **Phase B — Claude (GUI):** Once all backend features are implemented and verified, Claude builds the polished PhoneBox-style Compose UI in the `ui/` layer against the locked ViewModel contracts without touching OS plumbing.

## Why

The work-day wake-up routine (`automation.joel_morning_routine`) works, but it has to *guess* what the phone alarm is doing:

- `sensor.joel_next_alarm` jumps to the next real alarm the moment the alarm **rings**, and only changes again on **snooze**. A **dismiss** is invisible on it.
- Dismiss is currently inferred from the Google Clock "Firing" notification via `binary_sensor.phone_alarm_ringing` (a template sensor over `sensor.joel_active_notification_count_2`). It has about 8 s of lag and the notification list can flicker.
- Idea: replace Google Clock with our own robust alarm clock app that exposes clean sensors to Home Assistant over the LAN, and can take over alone if Home Assistant fails.

## Goals

1. Instant, reliable ring / snooze / dismiss events to Home Assistant (no scraping, no lag).
2. Expose WakeBox as a first-class alarm device in Home Assistant with clean, readable sensors (next alarm, snooze target, state, ringing status, permission/heartbeat health).
3. LAN only. No cloud or internet dependency anywhere.
4. App is self-sufficient: if Home Assistant, the broker, Wi-Fi, or the Nest is down, the app plays its own sound and still wakes me.
5. Aggressive screen takeover when ringing (like PhoneBox).
6. Home Assistant keeps owning the room experience: Nest music, lights, briefing, door ramp.

## Architecture

- **App owns the alarm:** Schedule with `AlarmManager.setAlarmClock` (the API Android and Samsung honor most reliably). Keep core engine (`data`/`engine`/`mqtt` + `HaBridge` interface) cleanly separated from the Compose `ui/` layer.
- **HA Communication (MQTT over LAN + HA MQTT Auto-Discovery — decided; see [docs/mqtt-contract.md](docs/mqtt-contract.md)):**
  - Connects to the existing HAOS Mosquitto broker (`core_mosquitto` on `10.1.1.25`; HA `HASS` integration already has `discovery: true` on the `homeassistant` prefix; credentials `MQTT_USERNAME` / `MQTT_PASSWORD` in Infisical).
  - Kept behind an `HaBridge` interface in the Kotlin backend so a custom HA integration could still be swapped in later without touching the alarm engine or Claude's GUI.
  - Publishes an atomic MQTT Device Discovery payload so HA auto-creates the **WakeBox** device and 11 entities (`next_wakeup_alarm`, `next_alarm`, `snooze_until`, `state`, `audio_source`, `snooze_count`, `active_alarm`, `ringing`, `permission_health`, `last_heartbeat`, and `alarm` event).
  - **Separate `next_wakeup_alarm` (`ha_enabled: true`) from `next_alarm` (any alarm) and `snooze_until`** so naps/ad-hoc alarms and snoozes at 5:30 never shift `input_datetime.wakeup`.
  - **Per-alarm "Trigger Home Assistant" toggle:** enabled for work wake-up alarms; disabled for naps or ad-hoc alarms.
- **ACK / NACK handshake:**
  1. App checks `network_type` via `ConnectivityManager` + LAN broker reachability (avoiding Android background location permission for Wi-Fi SSID) and fast-fails immediately to local audio if off Wi-Fi or away, avoiding a 5–10 s wait.
  2. App connects to the broker, **subscribes to the ack topic first**, then publishes `ring` with a unique `event_id`.
  3. HA checks guards (`person.joel == 'home'`, workday / `input_boolean.morning_alarm_toggle`, alarm's HA flag). If declined, HA immediately publishes a non-retained **NACK** (`{"event_id": "...", "handled": false, "reason": "..."}`) so the phone plays local audio right away instead of waiting out the timeout.
  4. If accepted, HA checks whether `dismiss` for `event_id` has already arrived, starts the Nest loop, waits until `media_player.bedroom_nest_audio_cast` actually enters `playing` (and verifies/sets a minimum audible volume), then publishes a non-retained **ACK** echoing `event_id`.
  5. No ACK within ~5–10 s (or NACK received) → app plays its own bundled copy of the calm loop locally.
  6. Escalation timer (not dismissed after a few minutes) → **always** plays/ramps local phone audio + aggressive screen takeover even if HA acked (doubles as a failsafe if Cast drops mid-ring).
  7. Dismiss and snooze publishes use QoS 1 with brief retry on a Wi-Fi blip so the Nest does not keep playing.
- **Heartbeat watchdog (replaces MQTT LWT):**
  - Do not rely on a permanently open overnight MQTT connection or MQTT Last Will & Testament (LWT either misfires or never fires without a persistent socket).
  - Instead, run a periodic `WorkManager` heartbeat (e.g., every 2–4 hours) that connects, publishes a retained JSON health payload (`timestamp`, `next_alarm`, `battery`, `exact_alarm_ok`, `fsi_ok`, `battery_opt_exempt`), and cleanly disconnects.
  - HA alerts if the heartbeat goes stale, if any Samsung permission flag flips false, or if a scheduled alarm is missed (app also triggers a local late-ring failsafe).
- **Incoming commands / two-way sync:** Sync on app start and on a schedule rather than holding an open overnight socket (or revisit via a custom HA integration if rich HA-side alarm editing is needed later).

## Android & Samsung (One UI) Requirements

- Foreground service with Android 14+ `foregroundServiceType="mediaPlayback"` plus full-screen-intent notification (`CATEGORY_ALARM`, `showWhenLocked`, `turnScreenOn`).
- Acquire a `PARTIAL_WAKE_LOCK` in the alarm `BroadcastReceiver` before starting the service so the CPU cannot sleep during handoff.
- Android 14+: check and prompt for `USE_FULL_SCREEN_INTENT` and `SCHEDULE_EXACT_ALARM`.
- Battery-optimization exemption, plus Samsung One UI **Never auto sleeping apps** and disable **"Pause app activity if unused"**.
- **Tailscale split tunneling:** Exclude `com.wakebox.app` in Tailscale **App split tunneling** so LAN MQTT (`10.1.1.25:1883`) runs directly over home Wi-Fi with zero tailnet/internet dependency (and `networkType()` checks `TRANSPORT_WIFI` before `TRANSPORT_VPN` so Wi-Fi + Tailscale reports `wifi`).
- **Direct Boot (`directBootAware="true"`):** Store alarms in Device Protected Storage (`createDeviceProtectedStorageContext()`) and handle `ACTION_LOCKED_BOOT_COMPLETED` so overnight unattended Samsung updates still ring before PIN unlock.
- **Reschedule receivers:** `ACTION_LOCKED_BOOT_COMPLETED`, `ACTION_BOOT_COMPLETED`, `ACTION_MY_PACKAGE_REPLACED` (so ADB APK updates don't wipe scheduled alarms), `ACTION_TIME_CHANGED`, and `ACTION_TIMEZONE_CHANGED` (DST transitions).
- **Audio & DND:** `AudioAttributes.USAGE_ALARM`, notification channel `setBypassDnd(true)`, and enforce a minimum alarm volume floor on fallback/escalation (saving and restoring previous volume on dismiss).
- **Ringing UX:** Swipe/slide-to-dismiss (prevent accidental sleepy dismissal) and explicit hardware button behavior (volume/power while ringing).
- Test across several nights before trusting it.

## Home Assistant Dependencies & Rollout Plan

### Live HA Dependencies to Update
- `input_datetime.wakeup` feeds **8 automations** (bedroom/bathroom pre-warm, phone charge limit, Moto Work pre-shift top-off/reboot, morning weather notify, bedtime routine, and `-3 min` bed light fade-up).
- `automation.sync_phone_next_alarm_to_work_alarm` and `automation.sync_phone_alarm_presence_to_master_alarm` currently filter `sensor.joel_next_alarm` on `Package == com.google.android.deskclock`.
- **Mode separation note:** Long-running room tasks (such as the 5-minute diffuser cycle and `-3 min` bed light fade-up) stay outside the `mode: restart` MQTT alarm handler (`automation.wakebox_alarm_ring_snooze_dismiss_handler`) so `snooze`/`dismiss` events never cancel a timed `turn_off` and strand the diffuser ON.

### Rollout Steps
1. ~~Confirm HA integration path (MQTT Auto-Discovery vs. Custom HA Integration) and define the sensor/topic/payload contract.~~ **Done** — locked MQTT Auto-Discovery and the 5-topic / 11-entity contract in [docs/mqtt-contract.md](docs/mqtt-contract.md).
2. ~~Build the HA side first: split `-3 min` pre-wake from the `ring` trigger in `automation.joel_morning_routine`, add the ACK/NACK publisher + watchdog, and re-point the `input_datetime.wakeup` / `input_boolean.morning_alarm_toggle` sync automations. Prove the HA side with HA's `mqtt.publish` (no Tasker/Google Clock scraping needed).~~ **Done** — verified all 11 MQTT Discovery entities under **WakeBox** and created `automation.wakebox_alarm_ring_snooze_dismiss_handler` (enabled, verified via silent NACK smoke test), `automation.wakebox_health_permission_watchdog` (staged disabled), and `automation.sync_wakebox_next_wakeup_alarm_to_ha` (staged disabled). Legacy Google Clock automations remain untouched until app install/cutover.
3. **AGY** builds the WakeBox Android backend (alarm engine, Direct Boot storage, foreground service, `HaBridge`/MQTT layer, ViewModel `StateFlow` contracts) + minimal test UI; verify end-to-end against HA. **Backend built & live telemetry verified on S25 Ultra (`SM_S938U1`)** — core engine, Direct Boot storage, foreground service, Paho MQTT bridge, `WorkManager` heartbeat, locked ViewModel contracts ([docs/ui-contract.md](docs/ui-contract.md)), debug UI, and JVM unit tests passing; live S25 Ultra heartbeat + all 4 permissions verified in HA over direct LAN MQTT (`10.1.1.76` → `10.1.1.25:1883`). Ready for on-device ring/lockscreen tests (`Test Local 10s` / `Test HA 10s`).
4. **Claude** builds the polished PhoneBox-style Compose GUI on top of the locked ViewModel contracts.
5. Trial period with a silent backup alarm in Google Clock ~10 minutes later — **disable or re-point the `com.google.android.deskclock` sync automations first** so the backup alarm does not overwrite `input_datetime.wakeup`. Remove the backup once WakeBox has proven itself.
6. Remove legacy detection (`binary_sensor.phone_alarm_ringing` and old next-alarm guessing).

## Current Setup This Replaces (working, temporary)

- `automation.joel_morning_routine` — main work-day wake-up (bed light fades up at wakeup −3 min, Nest loop, snooze/dismiss handling, smart lamp, Harley briefing with bathroom temp, outer-ring ceiling light, time announcements at +10/+20 min).
- `automation.morning_door_full_brightness` — bedroom door opening ramps the bedroom lights to 100%.
- `automation.sync_phone_next_alarm_to_work_alarm` — syncs `sensor.joel_next_alarm` (`com.google.android.deskclock`) to `input_datetime.wakeup`.
- `automation.sync_phone_alarm_presence_to_master_alarm` — syncs Google Clock alarm presence to `input_boolean.morning_alarm_toggle`.
- `script.morning_alarm_music` — plays `/local/morning/morning_alarm.mp3` on `media_player.bedroom_nest_audio_cast` at the speaker's own volume.
- `script.morning_ceiling_outer_ring` — Govee H60A1: segments 1–12 warm white at 1%, segment 13 (the middle lamp) off.
- Helpers/sensors: `input_boolean.morning_routine_active`, `binary_sensor.phone_alarm_ringing`.
- Days off are not covered; a separate automation is planned.

## Open Questions

- **Door-open ramp & Govee middle lamp:** Should `automation.morning_door_full_brightness` keep segment 13 off (via a segment script instead of `light.turn_on` on `light.ceiling_light`)?
- **Ringing controls & timings:** Hardware volume/power button behavior while ringing, and confirming the default snooze (`9 min`) and escalation (`3 min`) timings from [docs/mqtt-contract.md](docs/mqtt-contract.md).
