# WakeBox Development Workflow

## Prerequisites

- **JDK 17** (AGP 8.5.2 / Kotlin 1.9.24 require JDK 17; if your system `java` is newer, set `JAVA_HOME` to JDK 17 when running `./gradlew`)
- **Android SDK (API 34)** configured in `local.properties` (`sdk.dir=...`)
- **Android CLI** (`android`) for managing AVDs, installing, and inspecting UI

---

## Local Build & Test

```bash
# Run unit tests
./gradlew testDebugUnitTest

# Build debug APK
./gradlew assembleDebug

# Install debug build on connected device or running emulator
./gradlew installDebug
```

---

## Emulator vs. Real-Device Testing

Use a hybrid loop depending on what you are changing:

1. **PC Emulator (`medium_phone`) — Fast UI Iteration**
   ```bash
   android emulator start medium_phone
   ./gradlew installDebug
   ```
   Best for Jetpack Compose layouts, Material 3 theming, dark mode, and navigation flows.

2. **Physical Android Device — Alarm & Home Assistant Reliability**
   Alarms, lockscreen takeover, Doze mode, OEM battery restrictions, audio routing, and LAN MQTT calls to Home Assistant behave differently on real hardware. Always verify alarm firing, snooze/dismiss, and HA speaker fallback on a physical phone before cutting a release.

---

## UI Prototyping with Google Stitch (`stitch.google.com`)

- Use **Stitch** to explore screen concepts, Material 3 color palettes, and layout variations (e.g., alarm list, active ringing screen, Home Assistant settings).
- Treat Stitch output as a **visual design reference** and translate it into Jetpack Compose components wired to the existing state/events defined in [UI & ViewModel Contract](ui-contract.md).

---

## Publishing a Release (GitHub Releases)

Releases are built, signed, and published automatically by [`.github/workflows/release.yml`](../.github/workflows/release.yml) when a `v*` tag is pushed.

1. Update `versionCode` and `versionName` in `app/build.gradle.kts` (e.g. `versionCode = 2`, `versionName = "0.2.0"`).
2. Commit and push to `main`, and verify the `CI` workflow passes.
3. Create and push the matching tag:
   ```bash
   git tag v0.2.0
   git push origin v0.2.0
   ```
4. GitHub Actions will run `./gradlew testDebugUnitTest assembleRelease`, sign the APK using repository secrets (`WAKEBOX_KEYSTORE_BASE64`, `WAKEBOX_KEYSTORE_PASSWORD`, `WAKEBOX_KEY_ALIAS`, `WAKEBOX_KEY_PASSWORD`), and publish a GitHub Release with:
   - `wakebox-v0.2.0.apk`
   - `wakebox-latest.apk` (stable URL: `releases/latest/download/wakebox-latest.apk`)
