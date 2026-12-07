# RingtoneMediaServer Crash Fix (S25 Ultra)

## Incident Summary

- **Device:** Galaxy S25 Ultra (`SM_S938U1`)
- **Crash Timestamps:**
  - `2026-12-06 23:57:45.499` (PID `9582`)
  - `2026-12-07 01:14:49.689` (PID `29555`, 461 ms after `com.wakebox.app.ACTION_ALARM_FIRED` delivery)
- **Exception:** `sun.net.ConnectionResetException: Connection reset` at `AndroidRingtoneMediaServer.copyRange` (`RingtoneMediaServer.kt:172`) on `Dispatchers.IO`.
- **Root Cause:** `launch { handleClient(client) }` inside `AndroidRingtoneMediaServer.startFor` had no exception handling. When an external cast/media client closed or reset the HTTP audio stream mid-transfer (e.g. during probe/seek or when snoozing/stopping), the `IOException` went uncaught and terminated `com.wakebox.app`.

## Fix Applied

- **File:** `app/src/main/java/com/wakebox/app/engine/RingtoneMediaServer.kt`
- Wrapped `handleClient(client)` in `try / catch`, rethrowing `CancellationException` and ignoring client socket `Exception`s so mid-stream disconnects/resets do not crash the process.
- **Verification:** `./gradlew testDebugUnitTest assembleDebug` passed (`BUILD SUCCESSFUL`).

## Next Session: Push & Release Checklist

Note: The working tree also contains unrelated in-progress changes (`SettingsScreen.kt` and `ic_github.xml`).

1. *(Optional)* Install and verify on the S25 Ultra:
   ```bash
   ./gradlew installDebug
   ```
2. Bump `versionCode` and `versionName` in `app/build.gradle.kts`.
3. Run final verification:
   ```bash
   ./gradlew testDebugUnitTest assembleDebug
   ```
4. Commit changes, push to `main`, and push a `v*` tag to trigger `.github/workflows/release.yml`.
