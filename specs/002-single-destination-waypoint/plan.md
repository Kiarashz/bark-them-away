# Implementation Plan: Direct Tap-to-Drive Navigation After BLE Connection

**Branch**: `002-single-destination-waypoint` | **Date**: 2026-11-07 | **Spec**: [spec.md](spec.md)

**Input**: Feature specification from `/specs/002-single-destination-waypoint/spec.md`

## Summary

Streamline the robot navigation workflow into a direct, single-tap game-like interaction:
1. Remove the `"Set Point A"`, `"Set Point B"`, `"RESET"`, and `"START NAV"` buttons from `TelemetryHudPanel`.
2. Treat the navigation session as active immediately after `"Connect BLE"` succeeds (`READY_CALIBRATED`).
3. Route any screen tap on `CameraOverlayCanvas` (when not in `"Recalibrate Floor"` mode) directly to `ControllerViewModel` as a command to set **Point B** and immediately drive there from the robot's current standing position (implied **Point A**).
4. Enforce a 4-stage precondition check on every screen tap (BLE connected, robot marker visible in camera view, robot standing inside calibrated floor area, and tapped point inside calibrated floor area), displaying an explicit user-facing alert message whenever a tap is rejected.

## Technical Context

**Language/Version**: Kotlin 2.x (JVM target 11)  
**Primary Dependencies**: AndroidX CameraX, Jetpack Compose Material3, OpenCV Android SDK (`4.10.0`), Kotlin Coroutines & StateFlow, Android BLE GATT APIs  
**Storage**: `SharedPreferences` via `CalibrationRepository` for 4-corner homography persistence  
**Testing**: JUnit 4 + `kotlinx-coroutines-test` (`testDebugUnitTest`)  
**Target Platform**: Android (`minSdk = 24`, `targetSdk = 37`), verified on Google Pixel 7 Pro + Apitor Robot J  
**Project Type**: Native Android mobile application (single-module `app`)  
**Performance Goals**: $\le 80\text{ ms}$ end-to-end vision-to-actuation latency, 20 Hz closed-loop PID control, $< 100\text{ ms}$ UI feedback on invalid screen taps  
**Constraints**: Preserve all Constitution safety guards (`300 ms` optical loss stop, `3.0 s` escalation, out-of-bounds immediate E-Stop, persistent `"EMERGENCY STOP"` button)  
**Scale/Scope**:Targeted updates to `SystemStateMachine`, `ControllerIntent`, `ControllerViewModel`, `CameraOverlayCanvas`, `ControllerScreen`, `TelemetryHudPanel`, and unit test suites

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

- **I. Real-Time Vision & Control Latency (< 80 ms)**: **PASS** — CameraX `STRATEGY_KEEP_ONLY_LATEST`, zero-copy plane-0 extraction, and `try-finally` `ImageProxy`/`Mat` release are unchanged.
- **II. Multi-Threaded Isolation & Non-Blocking Concurrency**: **PASS** — Tap gestures are evaluated non-blockingly on the UI/ViewModel state flow while the 20 Hz `ClosedLoopNavigationCoordinator` continues running on `Dispatchers.Default`.
- **III. Floor-Plane Homography & Metric-Space Control**: **PASS** — Every screen tap is projected into metric floor coordinates via `HomographyMath.imageToFloor(tapPointPx, matrixH)`, and implied Point A is taken from the robot's homography-projected floor position.
- **IV. Fail-Safe Hardware & Watchdog Guarantees**: **PASS** — Rejects taps when disconnected, when the marker is missing, or when the robot/tap is out of bounds; retains the 300 ms / 3.0 s `OpticalWatchdog`, boundary cutoff, and persistent red `"EMERGENCY STOP"` button.
- **V. Verification-First & Hardware-Decoupled Testability**: **PASS** — Tap-to-drive precondition validation, implied Point A assignment, and state transitions in `ControllerViewModel` and `SystemStateMachine` will be covered by deterministic JVM unit tests before device deployment.

## Project Structure

### Documentation (this feature)

```text
specs/002-single-destination-waypoint/
├── plan.md              # This file (/speckit-plan command output)
├── research.md          # Phase 0 output (/speckit-plan command)
├── data-model.md        # Phase 1 output (/speckit-plan command)
├── quickstart.md        # Phase 1 output (/speckit-plan command)
├── contracts/           # Phase 1 output (/speckit-plan command)
│   └── tap-to-drive-ui-contract.md
└── tasks.md             # Phase 2 output (/speckit-tasks command)
```

### Source Code (repository root)

```text
app/src/main/java/com/example/robotjcontrolerfixedcamera_as/
├── domain/
│   ├── model/
│   │   └── NavigationWaypoints.kt
│   └── state/
│       └── SystemStateMachine.kt
└── ui/
    ├── CameraOverlayCanvas.kt
    ├── ControllerIntent.kt
    ├── ControllerScreen.kt
    ├── ControllerViewModel.kt
    └── TelemetryHudPanel.kt

app/src/test/java/com/example/robotjcontrolerfixedcamera_as/
├── domain/state/
│   └── SystemStateMachineTest.kt
└── ui/
    └── ControllerViewModelTapToDriveTest.kt
```

**Structure Decision**: Modify the existing `domain/state` and `ui` packages in place within the single-module Android project, adding dedicated unit test coverage in `ControllerViewModelTapToDriveTest.kt` and updating `SystemStateMachineTest.kt`.

## Complexity Tracking

No Constitution violations. Complexity is reduced by removing multi-step waypoint selection modes (`WaypointSelectionMode.POINT_A`, `WaypointSelectionMode.POINT_B`) and 4 toolbar buttons.
