# Implementation Plan: Automatic Cat Detection & Mode-Switched Point B Targeting

**Branch**: `003-cat-detection-auto-target` | **Date**: 2026-11-07 | **Spec**: [spec.md](spec.md)

**Input**: Feature specification from `/specs/003-cat-detection-auto-target/spec.md`

## Summary

Extend the controller with dual-mode **Point B** destination targeting:
1. **Default Manual Tap Mode (`PointBTargetingMode.MANUAL`)**: On app launch and whenever `"Connect BLE"` is tapped, the app starts in Manual Mode so users can tap anywhere inside the calibrated floor quad to move the robot around.
2. **Mode Switch (`TelemetryHudPanel`)**: A visible Material3 switch lets the user toggle between **Manual (Tap Floor)** and **Auto (Cat Detection)** at any time.
3. **Real-Time On-Device Cat Detection (`TfliteCatDetector` + `CameraFrameAnalyzer`)**: When in `AUTO_CAT_DETECTION` mode, a non-blocking background detector (running a bundled quantized COCO SSD MobileNet V1 TFLite model at ~5 Hz on `Dispatchers.Default`) detects cats in the overhead camera feed without slowing down the 30 FPS ArUco robot tracker.
4. **Automatic Point B Assignment & Retargeting (`ControllerViewModel`)**: Projects the detected cat's ground-contact point through the floor homography $H$ into floor coordinates $(X_{\text{cat}}, Y_{\text{cat}})$, validates that both the cat and robot are inside the calibrated floor quad, sets **Point B** to the cat's position (with a $15\text{ cm}$ jitter deadband), implies **Point A** from the robot's standing position, and drives the robot toward the cat.

## Technical Context

**Language/Version**: Kotlin 2.x (JVM target 11)  
**Primary Dependencies**: AndroidX CameraX, Jetpack Compose Material3, OpenCV Android SDK (`4.10.0`), TensorFlow Lite (`org.tensorflow:tensorflow-lite:2.16.1` with bundled quantized `ssd_mobilenet_v1.tflite` COCO model in `app/src/main/assets/`), Kotlin Coroutines & StateFlow  
**Storage**: `SharedPreferences` via `CalibrationRepository` for 4-corner homography persistence; bundled TFLite model in APK `assets/`  
**Testing**: JUnit 4 + `kotlinx-coroutines-test` (`testDebugUnitTest`)  
**Target Platform**: Android (`minSdk = 24`, `targetSdk = 37`), verified on Google Pixel 7 Pro + Apitor Robot J  
**Project Type**: Native Android mobile application (single-module `app`)  
**Performance Goals**: $\le 80\text{ ms}$ ArUco control loop latency preserved at 30 FPS; asynchronous cat detection at ~5 Hz ($\le 500\text{ ms}$ auto-target lock latency)  
**Constraints**: Preserve all Constitution safety guards (`300 ms` optical loss stop, `3.0 s` escalation, out-of-bounds immediate E-Stop, persistent `"EMERGENCY STOP"` button); default to `MANUAL` mode on `"Connect BLE"`  
**Scale/Scope**: New `PointBTargetingMode` and `DetectedCat` domain models, `CatDetector` / `TfliteCatDetector` vision components, async cat detection path in `CameraFrameAnalyzer`, mode switch & auto-targeting in `ControllerViewModel`, `TelemetryHudPanel`, and `CameraOverlayCanvas`, plus JVM unit tests

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

- **I. Real-Time Vision & Control Latency (< 80 ms)**: **PASS** — ArUco detection remains on its fast plane-0 luminance coroutine at 30 FPS; cat detection runs on a separate conflated coroutine (`isCatProcessing` atomic guard, 200 ms interval) only when `AUTO_CAT_DETECTION` is enabled, and `imageProxy.close()` remains unconditionally inside the `try-finally` block.
- **II. Multi-Threaded Isolation & Non-Blocking Concurrency**: **PASS** — Cat inference runs on `Dispatchers.Default` in an isolated coroutine job, never blocking the UI thread, CameraX thread, ArUco vision coroutine, 20 Hz PID control loop, or BLE GATT thread.
- **III. Floor-Plane Homography & Metric-Space Control**: **PASS** — The detected cat's ground contact point in image coordinates is projected through the $3 \times 3$ homography matrix $H$ into metric floor coordinates $(X_{\text{cat}}, Y_{\text{cat}})$ before setting `pointBMeters` or computing the $0.15\text{ m}$ retargeting deadband.
- **IV. Fail-Safe Hardware & Watchdog Guarantees**: **PASS** — All 300 ms / 3.0 s optical loss and boundary watchdogs remain active during cat-chasing navigation; switching back to Manual Mode immediately halts auto-navigation and zeroes motors.
- **V. Verification-First & Hardware-Decoupled Testability**: **PASS** — `CatDetector` is an interface so `ControllerViewModel` auto-targeting, mode switching, deadband filtering, and boundary rejection are 100% unit-tested on the JVM in `ControllerViewModelCatAutoTargetTest.kt`.

## Project Structure

### Documentation (this feature)

```text
specs/003-cat-detection-auto-target/
├── plan.md              # This file (/speckit-plan command output)
├── research.md          # Phase 0 output (/speckit-plan command)
├── data-model.md        # Phase 1 output (/speckit-plan command)
├── quickstart.md        # Phase 1 output (/speckit-plan command)
├── contracts/           # Phase 1 output (/speckit-plan command)
│   └── cat-detection-and-mode-switch-contract.md
└── tasks.md             # Phase 2 output (/speckit-tasks command)
```

### Source Code (repository root)

```text
app/src/main/assets/
└── ssd_mobilenet_v1.tflite

app/src/main/java/com/example/robotjcontrolerfixedcamera_as/
├── domain/
│   └── model/
│       ├── DetectedCat.kt
│       ├── PointBTargetingMode.kt
│       └── TelemetrySnapshot.kt
├── vision/
│   ├── CameraFrameAnalyzer.kt
│   ├── CatDetector.kt
│   └── TfliteCatDetector.kt
└── ui/
    ├── CameraOverlayCanvas.kt
    ├── ControllerIntent.kt
    ├── ControllerScreen.kt
    ├── ControllerViewModel.kt
    └── TelemetryHudPanel.kt

app/src/test/java/com/example/robotjcontrolerfixedcamera_as/
└── ui/
    └── ControllerViewModelCatAutoTargetTest.kt
```

**Structure Decision**: Add `DetectedCat` and `PointBTargetingMode` under `domain/model/`, `CatDetector` and `TfliteCatDetector` under `vision/` (with the quantized COCO SSD MobileNet V1 model in `app/src/main/assets/`), and integrate mode switching and visual overlays into `ui/`.

## Complexity Tracking

No Constitution violations. Asynchronous 5 Hz cat inference is strictly isolated from the 30 FPS ArUco pose tracker.
