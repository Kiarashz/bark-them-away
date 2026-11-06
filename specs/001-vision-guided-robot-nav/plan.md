# Implementation Plan: Vision-Guided Robotics Controller

**Branch**: `001-vision-guided-robot-nav` | **Date**: 2026-11-06 | **Spec**: [spec.md](file:///C:/Users/kiara/AndroidStudioProjects/RobotJcontrolerfixedcameraAS/specs/001-vision-guided-robot-nav/spec.md)

**Input**: Feature specification from `/specs/001-vision-guided-robot-nav/spec.md`

## Summary

Build a native Android vision-guided robotics controller application that tracks an ArUco fiducial marker mounted on an Apitor Robot J using a stationary overhead smartphone camera, projects 2D image coordinates and heading vectors through a calibrated $3 \times 3$ floor-plane homography matrix into metric ground coordinates, and executes a 20 Hz closed-loop PID / Pure Pursuit motion controller transmitting differential PWM motor commands over BLE GATT (`WRITE_TYPE_NO_RESPONSE`) with an end-to-end latency under 80 ms.

To ensure continuous safety and testability, implementation is organized into **5 vertical, independently testable slices** (`P1` BLE Link, Manual Drive & E-Stop $\to$ `P2` Live Camera & ArUco Pose Overlay $\to$ `P3` Interactive 4-Point Floor Homography & On-Demand Recalibration $\to$ `P4` Closed-Loop Waypoint Navigation & Telemetry HUD $\to$ `P5` 300 ms Optical Watchdog, Boundary Protection & Thermal Adaptation), backed by hardware-decoupled JVM unit tests for all math, control, serialization, and state machine logic.

## Technical Context

**Language/Version**: Kotlin 2.0+ targeting Java 11 bytecode (`compileSdk = 37`, `minSdk = 24`, `targetSdk = 37`)

**Primary Dependencies**:
- AndroidX Core KTX, AppCompat, Lifecycle Runtime & ViewModel KTX
- Jetpack Compose (Material 3, UI, Canvas Overlay, Activity Compose)
- AndroidX CameraX (`camera-core`, `camera-camera2`, `camera-lifecycle`, `camera-view`)
- OpenCV Android SDK (`org.opencv:opencv:4.10.0`) + pure-Kotlin projective math engine (`HomographyMath`) for JVM-testable homography transformations
- Kotlin Coroutines (`kotlinx-coroutines-core`, `kotlinx-coroutines-android`, `kotlinx-coroutines-test`)

**Storage**: Android `SharedPreferences` encapsulated behind `CalibrationRepository` for persisting the 4-point floor homography quad and metric dimensions across app restarts.

**Testing**: JUnit 4 (`junit:4.13.2`) + `kotlinx-coroutines-test` for deterministic JVM unit tests; AndroidX Espresso / JUnit Ext for instrumented integration tests.

**Target Platform**: Native Android (API 24+ minimum, API 29+ for `PowerManager.OnThermalStatusChangedListener`, targeting API 37).

**Project Type**: Native Android Mobile Application (`mobile-app` / vision-guided hardware controller).

**Performance Goals**:
- Camera frame capture & Y-plane buffer extraction: $\ge 30\text{ FPS}$ ($\le 15\text{ ms}$)
- ArUco marker detection & sub-pixel corner refinement: $\ge 30\text{ FPS}$ ($\le 25\text{ ms}$)
- Homography projection & PID/Pure Pursuit control tick: $20\text{ Hz}$ fixed rate ($\le 5\text{ ms}$)
- BLE GATT unacknowledged packet serialization & write: $10\text{–}20\text{ Hz}$ ($\le 20\text{ ms}$)
- UI & Telemetry HUD rendering: $60\text{ Hz}$ VSYNC

**Constraints**:
- Total end-to-end latency (frame capture to BLE write): $\le 80\text{ ms}$ ($60\text{ ms}$ nominal target)
- Optical loss watchdog cutoff: $\le 300\text{ ms} \pm 20\text{ ms}$ to transmit `PWM = [0, 0]` (`TRACKING_LOST`)
- Permanent occlusion escalation: $3.0\text{ s}$ to transition to `EMERGENCY_STOP`
- Explicit deterministic release of every `ImageProxy` and OpenCV `Mat` in `try-finally` blocks

**Scale/Scope**: Single-activity Jetpack Compose Android application structured into 7 modular packages (`domain`, `ble`, `vision`, `homography`, `control`, `thermal`, `ui`) controlling 1 physical Apitor Robot J within a calibrated indoor floor arena.

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Constitution Principle | Pre-Research Gate | Post-Design Evaluation |
|---|---|---|
| **I. Real-Time Vision & Control Latency (< 80 ms)** | ✅ **PASS**: CameraX `STRATEGY_KEEP_ONLY_LATEST`, direct Y-plane grayscale extraction without `Bitmap` allocation, and `try-finally` native resource cleanup (`imageProxy.close()`, `mat.release()`). | ✅ **PASS**: Enforced in `CameraFrameAnalyzer` and `OpenCvArUcoDetector` contracts ([pipeline-and-ui-contract.md](file:///C:/Users/kiara/AndroidStudioProjects/RobotJcontrolerfixedcameraAS/specs/001-vision-guided-robot-nav/contracts/pipeline-and-ui-contract.md)). |
| **II. Multi-Threaded Isolation & Non-Blocking Concurrency** | ✅ **PASS**: 5 isolated contexts (Main 60 Hz, CameraX Executor 30 FPS, Vision `Dispatchers.Default` 30 FPS, Control 20 Hz ticker, Single-thread BLE I/O with `Channel.CONFLATED` and `WRITE_TYPE_NO_RESPONSE`). | ✅ **PASS**: Thread boundaries and conflated queue contracts defined in [ble-protocol-contract.md](file:///C:/Users/kiara/AndroidStudioProjects/RobotJcontrolerfixedcameraAS/specs/001-vision-guided-robot-nav/contracts/ble-protocol-contract.md) and [pipeline-and-ui-contract.md](file:///C:/Users/kiara/AndroidStudioProjects/RobotJcontrolerfixedcameraAS/specs/001-vision-guided-robot-nav/contracts/pipeline-and-ui-contract.md). |
| **III. Floor-Plane Homography & Metric-Space Control** | ✅ **PASS**: Both centroid $(u, v)$ and forward heading vector projected through $3 \times 3$ matrix $H$ into ground coordinates $(x, y, \theta_{\text{floor}})$; on-demand recalibration supported whenever not driving (or pausing navigation first). | ✅ **PASS**: Modeled in `HomographyCalibration`, `RobotPose`, and `HomographySolver` ([data-model.md](file:///C:/Users/kiara/AndroidStudioProjects/RobotJcontrolerfixedcameraAS/specs/001-vision-guided-robot-nav/data-model.md)). |
| **IV. Fail-Safe Hardware & Watchdog Guarantees (NON-NEGOTIABLE)** | ✅ **PASS**: Atomic `StateFlow<SystemState>` state machine, 300 ms optical watchdog (`TRACKING_LOST` + `[0, 0]`), 3.0 s escalation (`EMERGENCY_STOP`), out-of-bounds halt, GATT disconnect halt, and persistent red E-Stop button ($3\times$ `[0, 0]` burst). | ✅ **PASS**: Full transition table and guards specified in [data-model.md](file:///C:/Users/kiara/AndroidStudioProjects/RobotJcontrolerfixedcameraAS/specs/001-vision-guided-robot-nav/data-model.md). |
| **V. Verification-First & Hardware-Decoupled Testability** | ✅ **PASS**: Pure Kotlin domain models, `HomographyMath`, `PidMotionController`, `BlePacketSerializer`, and `SystemStateMachine` decoupled from Android/JNI classes for fast JVM unit testing. | ✅ **PASS**: Verification suite specified in [quickstart.md](file:///C:/Users/kiara/AndroidStudioProjects/RobotJcontrolerfixedcameraAS/specs/001-vision-guided-robot-nav/quickstart.md). |

## Project Structure

### Documentation (this feature)

```text
specs/001-vision-guided-robot-nav/
├── plan.md              # This file (/speckit-plan command output)
├── research.md          # Phase 0 output (/speckit-plan command)
├── data-model.md        # Phase 1 output (/speckit-plan command)
├── quickstart.md        # Phase 1 output (/speckit-plan command)
├── contracts/           # Phase 1 output (/speckit-plan command)
│   ├── ble-protocol-contract.md
│   └── pipeline-and-ui-contract.md
└── tasks.md             # Phase 2 output (/speckit-tasks command)
```

### Source Code (repository root)

```text
app/
├── build.gradle.kts
└── src/
    ├── main/
    │   ├── AndroidManifest.xml
    │   └── java/com/example/robotjcontrolerfixedcamera_as/
    │       ├── MainActivity.kt
    │       ├── domain/
    │       │   ├── model/
    │       │   │   ├── Point2D.kt
    │       │   │   ├── DetectedMarker.kt
    │       │   │   ├── HomographyCalibration.kt
    │       │   │   ├── RobotPose.kt
    │       │   │   ├── NavigationWaypoints.kt
    │       │   │   ├── PidControllerConfig.kt
    │       │   │   ├── MotorCommand.kt
    │       │   │   ├── SystemState.kt
    │       │   │   └── TelemetrySnapshot.kt
    │       │   └── state/
    │       │       └── SystemStateMachine.kt
    │       ├── ble/
    │       │   ├── BlePacketSerializer.kt
    │       │   ├── BleRateLimitedQueue.kt
    │       │   ├── BleTransportDriver.kt
    │       │   └── AndroidBleGattDriver.kt
    │       ├── vision/
    │       │   ├── MarkerDetector.kt
    │       │   ├── ArUcoPoseExtractor.kt
    │       │   ├── PoseSmoother.kt
    │       │   ├── OpenCvArUcoDetector.kt
    │       │   └── CameraFrameAnalyzer.kt
    │       ├── homography/
    │       │   ├── HomographySolver.kt
    │       │   ├── HomographyMath.kt
    │       │   └── CalibrationRepository.kt
    │       ├── control/
    │       │   ├── PidMotionController.kt
    │       │   ├── OpticalWatchdog.kt
    │       │   └── ClosedLoopNavigationCoordinator.kt
    │       ├── thermal/
    │       │   └── ThermalAdaptationManager.kt
    │       └── ui/
    │           ├── ControllerIntent.kt
    │           ├── ControllerViewModel.kt
    │           ├── ControllerScreen.kt
    │           ├── CameraOverlayCanvas.kt
    │           └── TelemetryHudPanel.kt
    └── test/
        └── java/com/example/robotjcontrolerfixedcamera_as/
            ├── ble/
            │   ├── BlePacketSerializerTest.kt
            │   └── BleRateLimitedQueueTest.kt
            ├── vision/
            │   ├── ArUcoPoseExtractorTest.kt
            │   └── PoseSmootherTest.kt
            ├── homography/
            │   ├── HomographyMathTest.kt
            │   └── CalibrationRepositoryTest.kt
            ├── control/
            │   ├── PidMotionControllerTest.kt
            │   ├── OpticalWatchdogTest.kt
            │   └── SystemStateMachineTest.kt
            └── thermal/
                └── ThermalAdaptationManagerTest.kt
```

**Structure Decision**: Single-module Android application (`:app`) organized by cohesive functional domain packages (`domain`, `ble`, `vision`, `homography`, `control`, `thermal`, `ui`) with hardware/framework adapters separated behind clean interfaces (`BleTransportDriver`, `MarkerDetector`, `HomographySolver`, `CalibrationRepository`) so that every mathematical, protocol, and control invariant is verifiable in `app/src/test` via standard JVM unit tests.

## Complexity Tracking

> No Constitution Check violations exist; all 5 Core Principles are satisfied without exceptions.
