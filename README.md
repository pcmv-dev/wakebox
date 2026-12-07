<p align="center">
  <img src="docs/images/header.png" alt="WakeBox — Local-first Android alarm clock & timers for Home Assistant" width="840" />
</p>

<p align="center">
  <a href="https://github.com/pcmv-dev/wakebox/releases/latest"><img src="https://img.shields.io/github/v/release/pcmv-dev/wakebox?color=7AA2F7&label=Release" alt="Latest Release" /></a>
  <img src="https://img.shields.io/badge/Android-10%2B%20(API%2029%2B)-3DDC84" alt="Android 10+" />
  <a href="https://github.com/pcmv-dev/wakebox-ha"><img src="https://img.shields.io/badge/HA%20Integration-wakebox--ha-41BDF5" alt="WakeBox HA Integration" /></a>
</p>

**WakeBox** is a local-first Android alarm clock and countdown timer app built in Kotlin & Jetpack Compose that integrates natively with **Home Assistant** over LAN MQTT — without relying on cloud services or scraping Android's `next_alarm` sensor.

---

## Screenshots

| Alarms | Alarm Editor | Timers | HA Mode & Device | Health & Sync |
| :---: | :---: | :---: | :---: | :---: |
| <img src="docs/screenshots/alarms.png" width="180" alt="Alarms" /> | <img src="docs/screenshots/alarm_editor.png" width="180" alt="Alarm Editor" /> | <img src="docs/screenshots/timers.png" width="180" alt="Timers" /> | <img src="docs/screenshots/settings_device.png" width="180" alt="Settings Device & HA Mode" /> | <img src="docs/screenshots/health.png" width="180" alt="Health & Sync" /> |

---

## Why WakeBox?

- **Instant `ring` / `snooze` / `dismiss` events** over LAN MQTT (`QoS 1`, no notification scraping lag).
- **Self-sufficient failsafe:** Your phone always owns the alarm via `AlarmManager.setAlarmClock` + Direct Boot storage. If Home Assistant, Wi-Fi, Mosquitto, or your smart speaker is offline, the phone wakes you itself.
- **Three audio modes per alarm & timer:**
  - **HA Speaker + Phone Fallback:** Phone stays quiet on your nightstand while HA plays your smart speaker and sends an ACK — or immediately falls back to local phone audio if HA NACKs, times out, or Wi-Fi is down.
  - **Phone Audio:** Phone rings immediately with your chosen sound while optionally notifying HA (`Send events to Home Assistant`) so lights, blinds, or briefings still trigger with zero wait.
  - **Silent / Vibrate:** Vibrates silently on the phone while optionally firing HA events.
- **Reusable countdown timers:** Presets (e.g. *Nap Time*) that ring through the exact same HA speaker/fallback pipeline as alarms.
- **Bidirectional HA sync:** Queued edits from Home Assistant (`upsert_alarm`, `toggle_alarm`, `skip_next`, `delete_alarm`, `timer_start`/`pause`/`cancel`/`delete`) are picked up on app open and via a 15-minute `WorkManager` poll.
- **Anti-oversleep escalation:** If an alarm isn't snoozed or dismissed within the escalation window, WakeBox kicks in full local phone audio + vibration even if HA acked on a speaker.
- **Lockscreen & notification hygiene:** Full-screen alarm takeover over the lockscreen with slide-to-dismiss; suppresses the heads-up notification while the full-screen UI is active, and surfaces **Return / Snooze / Dismiss** if you exit the screen.

---

## Download

Download the latest signed APK from [GitHub Releases](https://github.com/pcmv-dev/wakebox/releases/latest) (or track releases in **Obtainium**):

- [Latest Release APK (`wakebox-latest.apk`)](https://github.com/pcmv-dev/wakebox/releases/latest/download/wakebox-latest.apk)

---

## Home Assistant Setup

WakeBox supports two Home Assistant modes (selectable right in **Settings → Device → Home Assistant Mode**):

### Option A: WakeBox HA Integration (Recommended)
Pair WakeBox with **[`pcmv-dev/wakebox-ha`](https://github.com/pcmv-dev/wakebox-ha)** (via HACS / HA Marketplace) for native editable `switch.*`, `time.*`, `button.*`, `sensor.*`, `binary_sensor.*`, and `event.*` entities with optimistic command batching and automatic cleanup when alarms are deleted.

1. Install **`pcmv-dev/wakebox-ha`** in Home Assistant and add the **WakeBox** integration using the **Device ID** shown in WakeBox **Settings → Device** (e.g. `sm_s938u1`).
2. In WakeBox **Settings → Connection**, enter your MQTT **Broker Host**, **Port** (`1883` TCP or `8883` TLS), **Username**, and **Password**, then tap **Save** → **Test connection**.
3. In WakeBox **Settings → Device**, select **WakeBox HA Integration (Recommended)** and tap **Save**.
4. Open the **Health** tab, grant all 4 Android permissions, exempt WakeBox from battery optimization, and tap **Sync now**.

### Option B: MQTT Discovery Only (No Custom Integration)
If you prefer zero custom components in Home Assistant:
1. Ensure Home Assistant's **MQTT** integration has discovery enabled.
2. In WakeBox **Settings → Device**, select **MQTT Discovery Only** and tap **Save**.
3. Optionally import [`ha-blueprint/wakebox_alarm_handler.yaml`](ha-blueprint/wakebox_alarm_handler.yaml) to wire up `ring`, `snooze`, and `dismiss` actions (speakers, lights, TTS briefings) visually without writing YAML.

---

## Building from Source

```bash
# Requires Android SDK (API 34) and JDK 17
./gradlew testDebugUnitTest assembleDebug
```

Debug APK output: `app/build/outputs/apk/debug/app-debug.apk`.

### Customizing the Default Bundled Ringtone
By default, WakeBox uses Android's built-in alarm ringtone when no sound is picked. If you want a custom bundled default compiled into the APK, drop an MP3/OGG at `app/src/main/res/raw/morning_alarm.mp3` (gitignored) before building.

---

## Documentation
- [WakeBox HA Integration (`wakebox-ha`)](https://github.com/pcmv-dev/wakebox-ha)
- [Development Workflow](docs/dev-workflow.md)
- [MQTT & HA Discovery Contract](docs/mqtt-contract.md)
- [UI & ViewModel Contract](docs/ui-contract.md)
