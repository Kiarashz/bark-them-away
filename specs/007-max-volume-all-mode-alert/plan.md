# Implementation Plan: Maximum Volume Repellent Sound Playback Across Both Manual and Auto Modes

**Branch**: `feature/play-loud-alert` | **Date**: 2026-11-16 | **Spec**: [spec.md](spec.md)

**Input**: Feature specification from `/specs/007-max-volume-all-mode-alert/spec.md`

## Summary

Update the cat-repellent acoustic deterrent and cat detection pipeline so that:
1. **Guaranteed 100% Maximum Volume on Cat Detection (`RepellentSoundPlayer` + `AndroidRepellentSoundPlayer`)**: Explicitly unmute and set the device's `AudioManager.STREAM_MUSIC` volume to 100% (`getStreamMaxVolume(AudioManager.STREAM_MUSIC)`) and request audio focus (`AUDIOFOCUS_GAIN_TRANSIENT` / `USAGE_MEDIA`) alongside `MediaPlayer.setVolume(1.0f, 1.0f)` every time a repellent `.mp3` track starts or chains on cat detection (`FR-001`, `SC-001`).
2. **Continuous Cat Detection & Alert Sound in Both Manual and Auto Modes (`CameraFrameAnalyzer`, `ControllerScreen`, `ControllerViewModel`)**: Enable overhead cat detection whenever the camera is active and not recalibrating (`!telemetry.isRecalibrating`), regardless of whether `PointBTargetingMode` is `MANUAL` or `AUTO_CAT_DETECTION` (`FR-002`).
3. **Mode-Decoupled Acoustic Alert vs. Mode-Gated Robot Movement (`ControllerViewModel`)**:
   - In **both `MANUAL` and `AUTO_CAT_DETECTION` modes**, detecting a cat (`detectedCat != null` when not in `EMERGENCY_STOP` or `isRecalibrating`) immediately sets volume to 100%, selects a random `.mp3` track from `assets/repellent_sounds/`, maintains continuous random track chaining while the cat is in sight, and sustains the 15-second post-detection holdover timer (`FR-003`, `FR-005`, `FR-006`).
   - In **`MANUAL` mode**, cat detection NEVER sets or overwrites `Point B` and NEVER triggers autonomous robot movement; robot movement occurs strictly via manual user screen taps inside the calibrated floor quad (`FR-004`, `SC-002`).
   - In **`AUTO_CAT_DETECTION` mode**, cat detection inside the calibrated floor quad BOTH plays the 100%-volume random `.mp3` alert AND automatically sets `Point B` to the cat's floor coordinates and drives the robot toward the cat (`FR-005`, `SC-003`).
   - Toggling the mode switch between `MANUAL` and `AUTO_CAT_DETECTION` does **not** stop active repellent sound playback or cancel the 15-second holdover timer (`FR-006`, `SC-004`).
4. **Overlay & HUD Cat Alert Feedback in Both Modes (`CameraOverlayCanvas` + `TelemetryHudPanel`)**: Render the detected cat bounding box/label and the active repellent track status (`🔊 <trackName>`) in both `MANUAL` and `AUTO_CAT_DETECTION` modes (`FR-008`).

## Technical Context

**Language/Version**: Kotlin 2.x (JVM target 11)  
**Primary Dependencies**: Android SDK `MediaPlayer`, `AudioManager`, & `AudioFocusRequest`, AndroidX CameraX, Google ML Kit Object Detection & Tracking (`vision:17.0.2`), Jetpack Compose Material3, OpenCV Android SDK (`4.10.0`), Kotlin Coroutines & StateFlow  
**Storage**: Bundled `.mp3` audio assets in `app/src/main/assets/repellent_sounds/` (`fireworks-close-1.mp3`, `vacuum-cleaner-1.mp3`, `vacuum-cleaner-2.mp3`, plus any future `.mp3` files)  
**Testing**: JUnit 4 + `kotlinx-coroutines-test` (`testDebugUnitTest`)  
**Target Platform**: Android (`minSdk = 24`, `targetSdk = 37`), Google Pixel 7 Pro  
**Project Type**: Native Android mobile application (single-module `app`)  
**Performance Goals**: $\le 250\text{ ms}$ audio start & 100% volume enforcement upon cat detection; $\ge 15\text{ FPS}$ ArUco + ML cat detection vision rate; $< 80\text{ ms}$ ArUco control loop latency; exact `15,000 ms` post-detection holdover  
**Constraints**: Must work in both `MANUAL` and `AUTO_CAT_DETECTION` modes, with or without BLE connected; in `MANUAL` mode, robot motion is exclusively triggered by user taps inside the calibrated floor area; immediate audio cutoff ($\le 100\text{ ms}$) on Emergency Stop, Recalibrate Floor, or Activity pause  
**Scale/Scope**: Updates to `RepellentSoundPlayer`, `AndroidRepellentSoundPlayer`, `CameraFrameAnalyzer`, `ControllerScreen`, `ControllerViewModel`, `CameraOverlayCanvas`, `TelemetryHudPanel`, and unit test suites (`ControllerViewModelRepellentSoundTest`, `ControllerViewModelCatAutoTargetTest`)

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

- **I. Real-Time Vision & Control Latency (< 80 ms)**: **PASS** — Asynchronous conflated ~5 Hz ML cat detection and `MediaPlayer`/`AudioManager` calls run off the 30 FPS ArUco frame analyzer critical path and deterministic `imageProxy.close()` inside `try-finally` remains untouched.
- **II. Multi-Threaded Isolation & Non-Blocking Concurrency**: **PASS** — Vision, Control (20 Hz), BLE GATT, UI, and Audio playback remain strictly isolated. Running cat detection at ~5 Hz in `MANUAL` mode uses the existing conflated `isCatProcessing` coroutine guard so ArUco tracking and tap-to-drive control are never blocked.
- **III. Floor-Plane Homography & Metric-Space Control**: **PASS** — Both manual tap-to-drive in `MANUAL` mode and automatic cat targeting in `AUTO_CAT_DETECTION` mode project coordinates through the $3 \times 3$ floor homography matrix $H$ and enforce `[0..W, 0..H]` floor boundary checks.
- **IV. Fail-Safe Hardware & Watchdog Guarantees**: **PASS** — In `MANUAL` mode, cat detection is strictly prevented from issuing motor commands or altering `NavigationWaypoints`. Pressing `"EMERGENCY STOP"`, entering `"Recalibrate Floor"`, or pausing the Activity immediately halts motors and stops repellent audio.
- **V. Verification-First & Hardware-Decoupled Testability**: **PASS** — `RepellentSoundPlayer` exposes verifiable volume enforcement and playback contracts tested deterministically via `ControllerViewModelRepellentSoundTest` and `ControllerViewModelCatAutoTargetTest`.

## Project Structure

### Documentation (this feature)

```text
specs/007-max-volume-all-mode-alert/
├── plan.md              # This file (/speckit-plan command output)
├── research.md          # Phase 0 output (/speckit-plan command)
├── data-model.md        # Phase 1 output (/speckit-plan command)
├── quickstart.md        # Phase 1 output (/speckit-plan command)
├── contracts/           # Phase 1 output (/speckit-plan command)
│   └── max-volume-all-mode-alert-contract.md
└── tasks.md             # Phase 2 output (/speckit-tasks command - NOT created by /speckit-plan)
```

### Source Code (repository root)

```text
app/src/main/assets/
└── repellent_sounds/
    ├── fireworks-close-1.mp3
    ├── vacuum-cleaner-1.mp3
    └── vacuum-cleaner-2.mp3

app/src/main/java/com/example/robotjcontrolerfixedcamera_as/
├── audio/
│   ├── AndroidRepellentSoundPlayer.kt
│   └── RepellentSoundPlayer.kt
├── ui/
│   ├── CameraOverlayCanvas.kt
│   ├── ControllerScreen.kt
│   ├── ControllerViewModel.kt
│   └── TelemetryHudPanel.kt
└── vision/
    └── CameraFrameAnalyzer.kt

app/src/test/java/com/example/robotjcontrolerfixedcamera_as/
└── ui/
    ├── ControllerViewModelCatAutoTargetTest.kt
    └── ControllerViewModelRepellentSoundTest.kt
```

**Structure Decision**: Refine the existing single-module Android architecture (`audio/`, `ui/`, `vision/`) by decoupling cat detection and 100%-volume repellent audio playback from `PointBTargetingMode`, while keeping automatic `Point B` waypoint assignment strictly gated on `PointBTargetingMode.AUTO_CAT_DETECTION`.

## Complexity Tracking

No Constitution violations.
