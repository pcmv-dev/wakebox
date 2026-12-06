# WakeBox

**WakeBox** is a local-first Android alarm clock built in Kotlin/Jetpack Compose that integrates natively with **Home Assistant** over MQTT Auto-Discovery — without relying on cloud services or scraping Android's `next_alarm` sensor.

## Why WakeBox?

- **Instant `ring` / `snooze` / `dismiss` events** over LAN MQTT (`QoS 1`, no 8-second notification scraping lag).
- **Self-sufficient failsafe:** Your phone always owns the alarm via `AlarmManager.setAlarmClock` + Direct Boot storage. If Home Assistant, Wi-Fi, Mosquitto, or your smart speaker is offline, the phone wakes you itself.
- **Three audio modes per alarm + independent HA toggle:**
  - **HA Speaker + Phone Fallback:** Phone stays quiet on your nightstand while HA plays your smart speaker and sends an ACK — or immediately falls back to local phone audio if HA NACKs, times out, or Wi-Fi is down.
  - **Phone Audio:** Phone rings immediately with your chosen sound while optionally notifying HA (`Send Events to Home Assistant`) so lights, blinds, or briefings still trigger with zero wait.
  - **Silent / Vibrate:** Vibrates silently on the phone while optionally firing HA events.
- **Anti-oversleep escalation:** If an alarm isn't snoozed or dismissed within the escalation window, WakeBox kicks in full local phone audio + vibration even if HA acked on a speaker.
- **Lockscreen & notification hygiene:** Full-screen alarm takeover over the lockscreen with slide-to-dismiss; suppresses the heads-up notification while the full-screen UI is active, and surfaces **Return / Snooze / Dismiss** if you exit the screen.

---

## Download

Download the latest signed APK from [GitHub Releases](https://github.com/pcmv-dev/wakebox/releases/latest):

- [Latest Release APK (`wakebox-latest.apk`)](https://github.com/pcmv-dev/wakebox/releases/latest/download/wakebox-latest.apk)

---

## Home Assistant Setup

### 1. Prerequisites
- Home Assistant with the **MQTT** integration enabled (`discovery: true`).
- An MQTT broker (e.g., Mosquitto add-on/App).

### 2. Configure WakeBox on Android
Open **Settings** in WakeBox:
1. Enter your **Broker Host**, **Port** (`1883` for TCP, `8883` for TLS), **Username**, and **Password**.
   - Toggle **Use TLS (`ssl://`)** if your broker requires encrypted connections.
   - Toggle **Allow MQTT off Wi-Fi** if you connect over VPN/cellular.
   - *(Tailscale / VPN users)*: If your VPN routes your home subnet, exclude WakeBox in your VPN's **App split tunneling** so it talks directly to your LAN broker.
2. Review **Device ID** (auto-generated from your phone's model on fresh installs, e.g. `sm_s938u1` or `pixel_9`), **Discovery Prefix** (`homeassistant`), **HA Device Name** (`WakeBox`), and **Entity ID Prefix** (`wakebox`). Make sure any Home Assistant Blueprint or automation uses the exact **Device ID** shown here.
3. Tap **Save Settings** → **Test Connection**.
4. Open the **Health** tab, grant all 4 Android permissions, mark WakeBox unrestricted in your OEM battery settings, and tap **Send Heartbeat** (which also publishes MQTT Discovery).

Home Assistant will auto-create a **WakeBox** device with 10 base entities (`next_alarm`, `snooze_until`, `state`, `audio_source`, `snooze_count`, `active_alarm`, `ringing`, diagnostic `permission_health`, `last_heartbeat`, and `alarm` event), plus up to 5 optional per-alarm sensors (`sensor.<prefix>_next_alarm_<slug>`) for alarms you opt in with **Expose as HA Sensor**.

### 3. Import the Blueprint (Optional)
Import [`ha-blueprint/wakebox_alarm_handler.yaml`](ha-blueprint/wakebox_alarm_handler.yaml) into Home Assistant to wire up `ring`, `snooze`, and `dismiss` actions (speakers, lights, TTS briefings) in one place without writing any YAML:
1. Set **WakeBox Device ID** to the exact **Device ID** shown in WakeBox **Settings** (e.g. `sm_s938u1`).
2. To upload an alarm sound into Home Assistant, open **Media** in the HA sidebar → **My Media** → **Manage** → **Add media** (upload your `.mp3`).
3. In the Blueprint, click **Pick Media** under **Alarm Sound (Media Picker)** to select your speaker and that uploaded audio file visually (no manual `/local/` URLs needed).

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
- [Development Workflow](docs/dev-workflow.md)
- [MQTT & HA Discovery Contract](docs/mqtt-contract.md)
- [UI & ViewModel Contract](docs/ui-contract.md)
