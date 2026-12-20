# Cue

Cue is an Android auto-clicker built around visual recognition and Android accessibility gestures. It watches a horizontal indicator bar on the screen: when an indicator of a chosen color enters the target area, Cue performs a simulated tap at a pre-calibrated coordinate. It is intended for games with horizontal timing bars, repetitive tap verification, and automated testing.

English · [简体中文](README.md) · [MIT License](LICENSE)

![Android](https://img.shields.io/badge/Android-8.0%2B-3DDC84)
![Kotlin](https://img.shields.io/badge/Kotlin-2.0.21-7F52FF)
![License](https://img.shields.io/badge/License-MIT-yellow)

## Features

- **Horizontal test bar**: a white track, a colored target zone, and an indicator that continuously sweeps left and right. Bar size, cycle duration, target-zone range, click interval, cooldown, and sensitivity are configurable.
- **Visual calibration**: capture a still frame of the current screen and work in a full-screen overlay: drag to select the detection region, tap the target color, then choose the simulated click position.
- **Multiple calibration profiles**: each profile stores its own detection ROI, HSV color range, click target, test-bar settings, and more. From the floating ball's **标定状态** (Calibration profiles) panel you can make a profile active, rename it, recalibrate it, or delete it.
- **Save as new or overwrite**: when saving a calibration you can enter a new name to create a profile or choose an existing profile to overwrite. Duplicate names are rejected.
- **Floating ball controls**: start/stop capture, start/pause test-bar scanning, save the current calibration, start calibration, and manage profiles without leaving the target app.
- **Two trigger modes**: edge trigger (fires when the indicator enters the target zone) and level trigger (fires continuously inside the zone, limited by the cooldown).
- **Built-in test pages**: a test bar and a test scene let you validate color detection and simulated taps before using Cue with a real app.
- **No root required**: gestures are sent through an accessibility service, and screen frames come from Android's screen-capture APIs.
- **Local storage**: calibration profiles are stored in SharedPreferences on the device, with versioned data migration.

## How it works

```text
Screen frames ──► CaptureService (MediaProjection + ImageReader)
                     │
                     ▼
          Detector (HSV color match inside the detection ROI)
                     │
                     ▼
        TriggerRule / CueSession (edge/level trigger + cooldown)
                     │
                     ▼
   ClickAccessibilityService (dispatchGesture at the calibrated click point)
```

Calibration prefers taking a screenshot through the accessibility service. On Android 11+ with Cue's accessibility service enabled, this avoids an extra projection prompt. When accessibility screenshots are unavailable, Cue falls back to MediaProjection. The Android system always requires the user to confirm full-screen capture when a new capture session starts.

> The app UI is currently in Simplified Chinese. Chinese menu labels are shown in backticks below with English explanations.

## Requirements

- Android 8.0 (API 26) or later
- Verified on an Android 15 (API 35) emulator
- Build requirements: JDK 17, Android SDK Platform 34, and network access for the first Gradle dependency download
- Tooling: Android Studio or the Gradle Wrapper (Gradle 8.12, Android Gradle Plugin 8.5.2, Kotlin 2.0.21)

> The current version is `0.1`. It is primarily a debug build for local testing; no production release signing is configured.

## Permissions

Open the **权限** (Permissions) panel on the main screen and grant the following:

| Permission | Purpose |
| --- | --- |
| Display over other apps (overlay) | Show the floating ball, the full-screen calibration layer, the profile panel, and the save dialog |
| Accessibility service (Cue) | Capture screenshots and dispatch simulated tap gestures to the configured coordinates |
| Notifications | Show foreground-service notifications for the capture and floating-ball services |
| Battery optimization exemption (optional) | Reduce the chance of the capture service being killed in the background |
| Screen capture consent (runtime) | Requested by the system when capture starts; choose **Entire screen** (`整个屏幕`) |

Some OEM ROMs also require enabling auto-start/background running and setting the battery policy to unrestricted for Cue.

## Quick start

1. Install and open Cue. On the **权限** (Permissions) page, enable overlay, accessibility, and notification permissions (battery exemption is recommended too).
2. Open the target game/app so the screen with the horizontal bar is visible, then tap the floating ball.
3. In the floating-ball menu, choose **标定** (Calibrate):
   1. The calibration layer shows a screenshot of the current screen. Drag to select the **detection region**.
   2. Tap the **target color** inside the region.
   3. Tap the **simulated click position**.
   4. Confirm and save. Choose an existing profile to overwrite or enter a name to create a new profile.
4. Choose **开始捕获** (Start capture) from the floating-ball menu, select **整个屏幕** (Entire screen) in the system dialog, and grant consent. If you start capture from Cue's main screen, switch back to the target app manually after granting consent. If you start it from the floating ball over the target app, you usually return to the target app automatically.
5. Keep the target app in the foreground. When the colored indicator enters the target area, Cue simulates a tap at the calibrated position. Use the floating ball to start/stop capture or start/pause scanning.
6. The **标定状态** (Calibration profiles) panel lets you quickly switch the active profile, rename it, recalibrate it, delete it, or save the current test-bar state as a new profile.

### Validate with the test bar

Open **测试条** (Test bar) from Cue's main screen:

- Adjust width/height, cycle duration, target-zone start/end, click interval, cooldown, sensitivity, and target/indicator colors.
- Tap **开始扫描** (Start scan). The indicator continuously sweeps back and forth along the white horizontal bar and, when it enters the target zone, performs a simulated tap at the click target stored in the active profile.
- You can also start or pause scanning from the floating-ball menu.
- **保存当前标定** (Save current calibration) stores the current test-bar parameters into an existing profile or a new one.

## Profiles and data

- All calibration profiles live in the app-private file `shared_prefs/cue_profiles.xml`.
- Each profile stores an ROI, HSV color range, simulated click coordinate, cooldown, sensitivity mode, and test-bar configuration.
- The data model includes a `schemaVersion` field; older configurations are migrated automatically. A blank **默认配置** (Default) profile is provided by default.
- Ephemeral state, such as the active profile ID and whether capture is running, is owned by the shared `CueSession`, so the UI and the floating-ball menu always see the same state.

## FAQ

**Q: Why do I need to switch back after starting capture?**

Capture reads the current screen. If you tap **开始捕获** on Cue's main screen, Cue is still in the foreground after consent, so Cue would capture its own UI unless you switch to the target app. Starting capture from the floating ball while the target app is visible is recommended.

**Q: Do I need to grant consent every time I start capture?**

Yes. Android's MediaProjection consent belongs to one capture session. An authorized session keeps running until you stop it; starting a new capture session requires the system dialog again. Calibration uses an accessibility screenshot when the service is available, so it does not open an extra projection prompt.

**Q: The indicator reaches the target area, but no tap happens.**

Check that the accessibility service is enabled, the active profile is configured (valid ROI and click target), capture is running, the HSV thresholds match the indicator, and no dialog or other window is covering the target app.

**Q: The calibration screenshot does not match the game screen.**

Select **Entire screen** in the system capture dialog rather than a single app window, and start calibration while the target content itself is visible. On devices or emulators with multiple displays, make sure the target window is on the screen being captured.

**Q: The floating ball is unresponsive or scanning stops unexpectedly.**

Avoid running `uiautomator` or other accessibility debugging tools at the same time; they can temporarily occupy or disconnect accessibility services and release Cue's accessibility connection. After closing them, re-enable Cue's accessibility service.

**Q: Taps land at the wrong position on an emulator.**

Recalibrate using the active profile on the display that contains the target app. Cue dispatches gestures with the `displayId` of the current window. Multi-display mappings can differ between emulators; recalibrating fixes the offset.

## Build from source

```bash
# macOS / Linux
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest

# Windows
.\gradlew.bat :app:assembleDebug
.\gradlew.bat :app:testDebugUnitTest
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

The current debug build points to `app/debug.keystore`, which is ignored by `.gitignore` and is not committed. If it does not exist after cloning, generate your own debug keystore first:

```bash
keytool -genkeypair -v -keystore app/debug.keystore -storepass android -keypass android -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Android Debug,O=Android,C=US"
```

Point `local.properties` at your local Android SDK (this file is also not committed):

```properties
sdk.dir=/path/to/Android/Sdk
```

## Project layout

```text
app/src/main/java/com/mingsiamz/cue/
├── MainActivity.kt                 Main screen
├── CueApp.kt                       Application entry point
├── CueRuntime.kt                   Runtime coordination and Intent/window bridging
├── CaptureService.kt               Foreground screen-capture service
├── Detector.kt                     HSV color detection inside the ROI
├── FloatingBallService.kt          Floating ball and floating menu
├── CalibrationOverlayController.kt Full-screen calibration overlay
├── ProfilesOverlayController.kt    Calibration-profile panel
├── SaveCalibrationOverlay.kt       Save-calibration dialog
├── TestBarActivity.kt              Test bar and sweep validation
├── TestGameActivity.kt             Test scene
├── accessibility/
│   └── ClickAccessibilityService.kt Accessibility screenshots and gesture dispatch
├── config/                         Calibration models, codec, persistence
└── session/
    └── CueSession.kt               Shared session state, trigger rules, operations

app/src/test/java/com/mingsiamz/cue/    JVM unit tests (40 tests)
docs/specs/                             Feature specifications
docs/adr/                               Architecture decision records
```

## Testing and verification

- JVM unit tests: `./gradlew :app:testDebugUnitTest`. All 40 currently pass, covering calibration codec/migration, session state, and trigger rules.
- Manual verification on an Android 15 (API 35) emulator covered the floating-ball menu, profile list/new/switch/overwrite, the full-screen calibration flow, test-bar scanning, and an accessibility tap at the calibrated coordinate.
- Design background: [calibration overlays and profiles spec](docs/specs/2026-12-20-calibration-overlay-capture-profiles.md) and [hybrid screenshot ADR](docs/adr/0001-hybrid-calibration-screenshot.md).

## Disclaimer

This project is intended for learning, automated testing, and productivity assistance only. Follow the terms of service of target apps or games and applicable laws. Use at your own risk.

## License

[MIT](LICENSE) © 2026 MingsiAmz
