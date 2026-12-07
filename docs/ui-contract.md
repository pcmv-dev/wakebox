# WakeBox UI Contract (AGY Backend → Claude GUI Handoff)

This document defines the locked boundary between the **WakeBox Kotlin backend** (built by AGY) and the **PhoneBox-style Compose GUI** (to be built by Claude in Phase B).

## 1. File Ownership Boundary

| Layer / Package | Owner | Rule |
| :--- | :--- | :--- |
| `com.wakebox.app.model` | AGY (Backend) | Domain models (`Alarm`, `AlarmAudioMode`, `WakeBoxSettings`, `RingState`, etc.). Do not alter wire names. |
| `com.wakebox.app.data` | AGY (Backend) | Direct Boot storage (`WakeBoxStore`) & MQTT JSON (`ContractJson`). |
| `com.wakebox.app.engine` | AGY (Backend) | `AlarmCoordinator`, `AlarmScheduler`, `AlarmAudioController`, `PermissionHealthChecker`. |
| `com.wakebox.app.bridge` | AGY (Backend) | `HaBridge` & `MqttHaBridge`. |
| `com.wakebox.app.service` | AGY (Backend) | `AlarmForegroundService`, `AlarmReceiver`, `SystemRescheduleReceiver`, `HeartbeatWorker`. |
| `com.wakebox.app.contract` | Locked Shared Interface | `MainUiState`, `RingingUiState`, `WakeBoxActions`, `WakeBoxViewModel`. |
| `com.wakebox.app.ui` | **Claude (GUI)** | Compose screens, theme, animations, swipe-to-dismiss UX, PhoneBox styling. |

**Key Rule:** Claude's Compose code should live inside `com.wakebox.app.ui` and consume only `WakeBoxViewModel.mainUiState`, `WakeBoxViewModel.ringingUiState`, and the `WakeBoxActions` callbacks — never calling `AlarmManager`, `MediaPlayer`, `MqttClient`, or `WakeBoxStore` directly.

---

## 2. State Flows

### 2.1 `WakeBoxViewModel.mainUiState: StateFlow<MainUiState>`

| Field | Type | Description |
| :--- | :--- | :--- |
| `alarms` | `List<AlarmUiItem>` | Sorted list of alarms + computed `nextTriggerText` (`EEE h:mm a` or `EEE HH:mm`) + `haSensorEntityId` (`sensor.<prefix>_next_alarm_<slug>` when `exposeHaSensor == true`, else `null`). Each `Alarm` carries `haEnabled` (independent HA trigger flag), `exposeHaSensor` (opt-in per-alarm sensor, capped at 5), `audioMode` (`HA_REMOTE_WITH_FALLBACK`, `PHONE_LOCAL`, `SILENT_VIBRATE_ONLY`), `ringtoneUri` (`null` = bundled/system default, `""` = silent, or content URI), and `ringtoneTitle`. |
| `timers` | `List<TimerUiItem>` | Reusable countdown timer presets (`WakeTimer` + optional `haSensorEntityId`: `sensor.<prefix>_timer_<slug>`). |
| `exposedTimerSensorCount` | `Int` | Count of timers currently exposed as dedicated HA sensors (`0..5`). |
| `nextAlarmText` | `String?` | Soonest enabled alarm of any type. |
| `exposedSensorCount` | `Int` | Count of alarms currently exposed as dedicated HA sensors (`0..5`). |
| `maxExposedSensors` | `Int` | Maximum per-alarm HA sensors allowed (`5`). |
| `snoozeUntilText` | `String?` | Non-null only when a snooze is actively pending. |
| `snoozeCount` | `Int` | Number of snoozes in the current wake cycle. |
| `ringState` | `RingState` | `IDLE`, `RINGING`, `SNOOZED`, `ESCALATING`, `FALLBACK_RINGING`. |
| `permissions` | `PermissionSnapshot` | Booleans: `exactAlarm`, `fullScreenIntent`, `notifications`, `batteryOptExempt`, plus computed `permissionsOk`. |
| `networkType` | `NetworkType` | `WIFI`, `CELLULAR`, `VPN`, `NONE`. |
| `settings` | `WakeBoxSettings` | Broker host/port, `useTls`, credentials, `discoveryPrefix`, `deviceId`, `deviceName`, `entityIdPrefix`, `allowMqttOffWifi`, `use24HourFormat` (default `false` = 12h), `showSeconds` (default `true`), `alarmVolumePct` (`10..100`), snooze/escalation defaults, hardware button mapping. |
| `lastSyncStatus` | `String` | Human-readable result of the latest MQTT publish / heartbeat. |
| `lastHeartbeatText` | `String?` | Formatted timestamp of last successful heartbeat. |
| `testConnectionStatus` | `String?` | Result string from `testMqttConnection()`. |

### 2.2 `WakeBoxViewModel.ringingUiState: StateFlow<RingingUiState>`

| Field | Type | Description |
| :--- | :--- | :--- |
| `session` | `ActiveRingingSession?` | Active ring details (`alarmId`, `alarmLabel`, `haEnabled`, `audioMode`, `ringtoneUri`, `eventId`, `ringState`, `audioSource`, `scheduledAt`, `firedAt`, `snoozeMinutes`, `escalationMinutes`, `snoozeCount`, `handshakeNote`). `null` when idle/dismissed/snoozed. |
| `isRinging` | `Boolean` | Convenience flag (`session != null`). `RingingActivity` should `finish()` once `isRinging` transitions back to `false`. |
| `use24HourFormat` | `Boolean` | Whether to format clock displays in 24-hour (`false` = 12-hour default). |
| `showSeconds` | `Boolean` | Whether to display seconds on live clock readouts (`true` by default). |
| `volumeButtonAction` | `HardwareButtonAction` | Configured volume-key behavior (`SNOOZE`, `SILENCE_LOCAL`, `IGNORE`). |
| `powerButtonAction` | `HardwareButtonAction` | Configured power-key behavior. |

---

## 3. Actions (`WakeBoxActions`)

- `upsertAlarm(alarm: Alarm)` — Create or update an alarm (pass `id = ""` for new alarms) and immediately reschedule + sync `state` to HA. `haEnabled` is independent of `audioMode` (e.g., users can run `PHONE_LOCAL` + `haEnabled = true`), though `HA_REMOTE_WITH_FALLBACK` implies `haEnabled = true`.
- `deleteAlarm(alarmId: String)` — Cancel pending `AlarmManager` intent, remove alarm, and sync `state`.
- `toggleAlarm(alarmId: String, enabled: Boolean)` — Enable/disable alarm and sync `state`.
- `upsertTimer(timer: WakeTimer, startNow: Boolean = false)` — Create or update a timer preset (pass `id = ""` for new timers), optionally starting it immediately, and sync `state`.
- `deleteTimer(timerId: String)` — Cancel pending `AlarmManager` intent, remove timer, and sync `state`.
- `startTimer(timerId: String)` / `pauseTimer(timerId: String)` / `resumeTimer(timerId: String)` / `cancelTimer(timerId: String)` — Control countdown state and sync `state`.
- `updateSettings(settings: WakeBoxSettings)` — Persist MQTT/clock/volume/timing/button settings in Direct Boot storage and sync `state`.
- `previewRingtone(ringtoneUri: String?, volumePct: Int)` — Play a one-shot preview of the selected ringtone (or bundled default if `null`) at `volumePct`.
- `stopPreview()` — Stop any active ringtone preview and restore the system alarm volume.
- `testMqttConnection()` — Test LAN connect/disconnect against `brokerHost:brokerPort` and populate `testConnectionStatus`.
- `publishDiscovery()` — Publish the atomic HA MQTT Device Discovery payload.
- `sendHeartbeatNow()` — Publish Discovery + current `health` payload immediately.
- `syncNow()` — Force `AlarmManager` reschedule + `state` publish.
- `snoozeActiveAlarm()` — Stop local audio, schedule snooze, and publish `snooze` event + `snoozed` state with retry.
- `dismissActiveAlarm()` — Stop local audio, cancel snooze, disable one-shot or reschedule repeating alarm, and publish `dismiss` event + `idle` state with retry.
- `handleHardwareButton(isPowerButton: Boolean)` — Execute mapped `HardwareButtonAction`.
- `refreshHealth()` — Re-poll Android permission & network flags on lifecycle resume.

---

## 4. Lockscreen & Ringing Screen Requirements for GUI

`RingingActivity` must preserve:
- `setShowWhenLocked(true)` and `setTurnScreenOn(true)` (API 27+, with `WindowManager.LayoutParams` fallback on API 26) and `FLAG_KEEP_SCREEN_ON`.
- **Fullscreen notification visibility handshake:**
  - Call `AlarmForegroundService.setFullscreenUiVisible(this, true)` in `onResume()` so the heads-up notification is suppressed while the fullscreen alarm UI is visible.
  - Call `AlarmForegroundService.setFullscreenUiVisible(this, false)` in `onStop()` when `!isFinishing && viewModel.ringingUiState.value.isRinging` so escaping the fullscreen screen immediately brings back the heads-up notification with Return / Snooze / Dismiss actions.
- Hardware key interception (`KEYCODE_VOLUME_UP`, `KEYCODE_VOLUME_DOWN`) delegating to `viewModel.handleHardwareButton(isPowerButton = false)`.
- Slide/swipe-to-dismiss gesture (do not replace with a bare tap button right next to Snooze, to prevent accidental sleepy dismissal).
- Auto-close when `ringingUiState.session == null` after ringing finishes.
