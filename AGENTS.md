# AGENTS.md

Guidance for coding agents working in the **WakeBox** repository.

## Build & Test

- Always use the Gradle wrapper (`./gradlew`), never a global `gradle` binary.
- This project targets **JDK 17** (`compileSdk = 34`, AGP `8.5.2`, Kotlin `1.9.24`). If the host default `java` is newer than JDK 21, run Gradle with `JAVA_HOME` pointing to JDK 17.
- Before finishing code changes, run:
  ```bash
  ./gradlew testDebugUnitTest assembleDebug
  ```

## Key Contracts & Docs

- [MQTT & HA Discovery Contract](docs/mqtt-contract.md) — MQTT topics, payloads, QoS, and Home Assistant Discovery schema.
- [UI & ViewModel Contract](docs/ui-contract.md) — Screen states, user actions, and ViewModel boundaries.
- [Development Workflow](docs/dev-workflow.md) — Emulator usage, Stitch prototyping, and release process.

## Testing Rules

- Use the Android emulator (`android emulator start medium_phone`) for UI/layout checks.
- Verify alarm scheduling (`AlarmManager.setAlarmClock`), lockscreen takeover, audio routing, and LAN MQTT/Home Assistant behavior on a physical Android device when those paths change.

## Repo & Release Hygiene

- Never commit keystores (`*.jks`, `*.keystore`), `local.properties`, or `app/src/main/res/raw/morning_alarm.mp3`.
- To cut a release, bump `versionCode` and `versionName` in `app/build.gradle.kts`, push to `main`, and push a `v*` tag to trigger `.github/workflows/release.yml`.
