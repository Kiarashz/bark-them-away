# Implementation Plan: Full-Screen Camera View for Floor Calibration

**Branch**: `003-fullscreen-floor-calibration` | **Date**: 2026-11-07 | **Spec**: [spec.md](spec.md)

**Input**: Feature specification from `/specs/003-fullscreen-floor-calibration/spec.md`

## Summary

Make floor boundary calibration easier and more accurate by switching to a dedicated full-screen camera view whenever `"Recalibrate Floor"` is tapped:
1. Hide the bottom `TelemetryHudPanel` while `telemetry.isRecalibrating == true` so the live CameraX `PreviewView` and `CameraOverlayCanvas` expand to fill 100% of the screen area without rebinding the camera.
2. Render a compact, floating calibration control bar (`CalibrationOverlayBar`) at the bottom of the full-screen camera view containing the instruction/validation status message (`telemetry.alertMessage`) and properly aligned `"Reset"`, `"Cancel"`, and `"Confirm Quad"` buttons.
3. Simplify the `TelemetryHudPanel` header row so it only renders `"Recalibrate Floor"` alongside the BLE connection button in normal mode, eliminating button crowding and layout misalignment.
4. Preserve consistent `FIT_CENTER` image-to-viewport coordinate mapping in `CameraOverlayCanvas` across both full-screen calibration mode and normal split-screen mode so the 4 corner handles (`P0..P3`) stay locked to the exact same physical floor landmarks after confirming calibration.

## Technical Context

**Language/Version**: Kotlin 2.x (JVM target 11)  
**Primary Dependencies**: AndroidX CameraX (`PreviewView`, `ImageAnalysis`), Jetpack Compose Material3, OpenCV Android SDK (`4.10.0`), Kotlin Coroutines & StateFlow  
**Storage**: `SharedPreferences` via `CalibrationRepository` for 4-corner homography persistence  
**Testing**: JUnit 4 + `kotlinx-coroutines-test` (`testDebugUnitTest`)  
**Target Platform**: Android (`minSdk = 24`, `targetSdk = 37`), verified on Google Pixel 7 Pro + Apitor Robot J  
**Project Type**: Native Android mobile application (single-module `app`)  
**Performance Goals**: $< 100\text{ ms}$ transition into/out of full-screen calibration (single Compose frame without CameraX rebind), 60 Hz touch handle drag responsiveness, $\le 80\text{ ms}$ vision-to-actuation latency  
**Constraints**: Preserve all Constitution safety guards (entering recalibration immediately halts active navigation and zeroes motor outputs; convex quad validation before saving; persistent `"EMERGENCY STOP"` in normal mode)  
**Scale/Scope**: Targeted updates to `ControllerScreen.kt`, `TelemetryHudPanel.kt`, `CameraOverlayCanvas.kt`, `ControllerViewModel.kt`, and unit tests

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

- **I. Real-Time Vision & Control Latency (< 80 ms)**: **PASS** — Keeping the same `PreviewView` and `CameraOverlayCanvas` instance mounted in the upper `Box(Modifier.weight(1f))` while toggling `TelemetryHudPanel` visibility avoids any CameraX `bindToLifecycle` re-initialization or frame queue disruption.
- **II. Multi-Threaded Isolation & Non-Blocking Concurrency**: **PASS** — Full-screen layout toggle and 4-corner drag gestures execute purely on the Main/UI Compose thread at 60 Hz without blocking the Camera, Vision, Control, or BLE threads.
- **III. Floor-Plane Homography & Metric-Space Control**: **PASS** — Tapping `"Recalibrate Floor"` halts active navigation safely before unlocking the 4 corner handles (`P0..P3`), validates strict convexity (`HomographyMath.isStrictlyConvexQuad`), and persists calibrated image-space corners via `CalibrationRepository`.
- **IV. Fail-Safe Hardware & Watchdog Guarantees**: **PASS** — Entering `"Recalibrate Floor"` immediately stops the 20 Hz navigation loop and sends zero motor effort (`PWM = [0, 0]`). In normal mode, the persistent red `"EMERGENCY STOP"` button and all optical/boundary watchdogs remain active.
- **V. Verification-First & Hardware-Decoupled Testability**: **PASS** — Viewport coordinate mapping math (`FIT_CENTER` image $\leftrightarrow$ screen projection across viewport resizes) and `ControllerViewModel` recalibration state transitions/confirm/cancel/reset flows are verifiable via deterministic JVM unit tests.

## Project Structure

### Documentation (this feature)

```text
specs/003-fullscreen-floor-calibration/
├── plan.md              # This file (/speckit-plan command output)
├── research.md          # Phase 0 output (/speckit-plan command)
├── data-model.md        # Phase 1 output (/speckit-plan command)
├── quickstart.md        # Phase 1 output (/speckit-plan command)
├── contracts/           # Phase 1 output (/speckit-plan command)
│   └── fullscreen-calibration-ui-contract.md
└── tasks.md             # Phase 2 output (/speckit-tasks command)
```

### Source Code (repository root)

```text
app/src/main/java/com/example/robotjcontrolerfixedcamera_as/
└── ui/
    ├── CameraOverlayCanvas.kt
    ├── ControllerScreen.kt
    ├── ControllerViewModel.kt
    └── TelemetryHudPanel.kt

app/src/test/java/com/example/robotjcontrolerfixedcamera_as/
└── ui/
    ├── CameraViewportMapperTest.kt
    └── ControllerViewModelRecalibrateTest.kt
```

**Structure Decision**: Update the existing Compose UI layer (`ControllerScreen.kt`, `TelemetryHudPanel.kt`, `CameraOverlayCanvas.kt`) in place within the single-module Android application, extracting pure viewport coordinate mapping helpers for deterministic unit testing in `CameraViewportMapperTest.kt` and verifying full-screen recalibration state flows in `ControllerViewModelRecalibrateTest.kt`.

## Complexity Tracking

No Constitution violations. Moving the calibration action buttons (`"Confirm Quad"`, `"Reset"`, `"Cancel"`) out of the crowded `TelemetryHudPanel` status row into a dedicated floating overlay bar shown only when `isRecalibrating == true` simplifies both normal-mode and calibration-mode layouts.
