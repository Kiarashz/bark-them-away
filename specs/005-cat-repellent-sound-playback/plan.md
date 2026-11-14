# Implementation Plan: Cat-Triggered Random Repellent Sound Playback with 15-Second Holdover

**Branch**: `feature/auto-set-point-b-by-cat-detection` | **Date**: 2026-11-14 | **Spec**: [spec.md](spec.md)

**Input**: Feature specification from `/specs/005-cat-repellent-sound-playback/spec.md`

## Summary

Extend **Auto (Cat-Detection) Mode** so that whenever a cat is detected in the camera view, the app immediately plays a randomly selected repellent `.mp3` sound track loudly—operating both alongside robot movement and independently when the robot is disconnected or stationary:
1. **Bundled & Extensible Sound Assets (`app/src/main/assets/repellent_sounds/`)**: Copy `vacuum-cleaner-1.mp3` and `vacuum-cleaner-2.mp3` from `~/Downloads` into `app/src/main/assets/repellent_sounds/` so they are packaged into the APK, and dynamically discover all `.mp3` files in that asset directory at runtime so additional `.mp3` files dropped into the folder later are automatically included in random selection.
2. **Hardware-Decoupled Audio Engine (`RepellentSoundPlayer` + `AndroidRepellentSoundPlayer`)**: Play randomly selected `.mp3` tracks at maximum volume (`1.0f` player volume + full media stream boost) with continuous track-to-track random chaining when a track ends while playback remains active.
3. **Continuous Playback & 15-Second Post-Detection Holdover (`ControllerViewModel`)**: Start/refresh playback immediately whenever `detectedCat != null` in `AUTO_CAT_DETECTION` mode, sustain playback continuously while the cat remains in sight, keep playing for an additional `15,000 ms` (`15 seconds`) after the last cat detection timestamp once the cat is out of sight (resetting the 15-second timer if re-detected), and immediately stop playback on mode switch to `MANUAL`, `EmergencyStopClicked`, or `onActivityPaused()`.
4. **HUD Status Indicator (`TelemetrySnapshot` + `TelemetryHudPanel`)**: Display active repellent audio status (currently playing track name and 15-second holdover state) on the HUD panel.

## Technical Context

**Language/Version**: Kotlin 2.x (JVM target 11)  
**Primary Dependencies**: Android SDK `MediaPlayer` & `AudioManager`, AndroidX CameraX, Jetpack Compose Material3, OpenCV Android SDK (`4.10.0`), Kotlin Coroutines & StateFlow  
**Storage**: Bundled `.mp3` audio assets in `app/src/main/assets/repellent_sounds/` (`vacuum-cleaner-1.mp3`, `vacuum-cleaner-2.mp3`, plus any future `.mp3` files)  
**Testing**: JUnit 4 + `kotlinx-coroutines-test` (`testDebugUnitTest`)  
**Target Platform**: Android (`minSdk = 24`, `targetSdk = 37`), Google Pixel 7 Pro  
**Project Type**: Native Android mobile application (single-module `app`)  
**Performance Goals**: $\le 250\text{ ms}$ audio start latency upon cat detection; zero blocking on 30 FPS ArUco vision or 20 Hz PID control threads; exact `15,000 ms` post-detection holdover duration  
**Constraints**: Must work even when BLE / Robot J is disconnected; immediate audio cutoff ($\le 100\text{ ms}$) on switch to Manual Mode, Emergency Stop, or Activity pause  
**Scale/Scope**: 2 bundled `.mp3` files (`vacuum-cleaner-1.mp3`, `vacuum-cleaner-2.mp3`) in `app/src/main/assets/repellent_sounds/`, `RepellentSoundPlayer` interface and `AndroidRepellentSoundPlayer` implementation in `audio/`, holdover state machine in `ControllerViewModel`, HUD indicator in `TelemetryHudPanel`, and unit test suite `ControllerViewModelRepellentSoundTest`

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

- **I. Real-Time Vision & Control Latency (< 80 ms)**: **PASS** — Audio playback and track switching run asynchronously via lightweight `MediaPlayer` callbacks and coroutine timers without touching the CameraX frame analyzer or OpenCV `Mat` pipeline.
- **II. Multi-Threaded Isolation & Non-Blocking Concurrency**: **PASS** — `RepellentSoundPlayer` operations and the 15-second holdover coroutine timer do not block the Camera thread, Vision thread, 20 Hz Control loop, or BLE GATT thread.
- **III. Floor-Plane Homography & Metric-Space Control**: **PASS** — Existing floor-plane homography projection and waypoint logic remain unchanged.
- **IV. Fail-Safe Hardware & Watchdog Guarantees**: **PASS** — Pressing `"EMERGENCY STOP"`, switching to `MANUAL` mode, or pausing the Activity immediately halts both motor outputs and repellent audio playback.
- **V. Verification-First & Hardware-Decoupled Testability**: **PASS** — `RepellentSoundPlayer` is an interface injected into `ControllerViewModel`, allowing deterministic JVM unit testing of random track selection, continuous track chaining, 15-second post-detection holdover expiration, and re-detection timer resets using `StandardTestDispatcher` virtual time.

## Project Structure

### Documentation (this feature)

```text
specs/005-cat-repellent-sound-playback/
├── plan.md              # This file (/speckit-plan command output)
├── research.md          # Phase 0 output (/speckit-plan command)
├── data-model.md        # Phase 1 output (/speckit-plan command)
├── quickstart.md        # Phase 1 output (/speckit-plan command)
├── contracts/           # Phase 1 output (/speckit-plan command)
│   └── repellent-sound-contract.md
└── tasks.md             # Phase 2 output (/speckit-tasks command)
```

### Source Code (repository root)

```text
app/src/main/assets/
└── repellent_sounds/
    ├── vacuum-cleaner-1.mp3
    └── vacuum-cleaner-2.mp3

app/src/main/java/com/example/robotjcontrolerfixedcamera_as/
├── audio/
│   ├── AndroidRepellentSoundPlayer.kt
│   └── RepellentSoundPlayer.kt
├── domain/
│   └── model/
│       └── TelemetrySnapshot.kt
├── MainActivity.kt
└── ui/
    ├── ControllerScreen.kt
    ├── ControllerViewModel.kt
    └── TelemetryHudPanel.kt

app/src/test/java/com/example/robotjcontrolerfixedcamera_as/
└── ui/
    └── ControllerViewModelRepellentSoundTest.kt
```

**Structure Decision**: Store bundled `.mp3` files under `app/src/main/assets/repellent_sounds/` so original filenames (including hyphens like `vacuum-cleaner-1.mp3`) are preserved and new `.mp3` files added to that folder are dynamically enumerated via `AssetManager.list("repellent_sounds")`. Add `RepellentSoundPlayer` and `AndroidRepellentSoundPlayer` under a dedicated `audio/` package, and coordinate the 15-second holdover timer in `ControllerViewModel`.

## Complexity Tracking

No Constitution violations.
