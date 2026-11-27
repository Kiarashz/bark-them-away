# Implementation Plan: ArUco Automatic Floor Calibration

**Branch**: `011-aruco-floor-autocalibration` | **Date**: 2026-11-27 | **Spec**: [spec.md](spec.md)

**Input**: Feature specification from `/specs/011-aruco-floor-autocalibration/spec.md`

## Summary

Replace manual physical-rectangle (`2.0 m × 1.5 m`) floor calibration with **ArUco `solvePnP` automatic floor-plane calibration** that computes real-world metric coordinates and headings while the overhead camera stays completely stationary (including at `0.5x` ultra-wide zoom). Using the active physical camera's Camera2 intrinsics and `1..3` stationary burst-averaged ArUco marker observations of known physical side length (`10.0 cm` default), the system solves the 3D floor plane via `Calib3d.solvePnPGeneric(SOLVEPNP_IPPE_SQUARE)` (with a pure-Kotlin solver for hardware-decoupled JVM testing), resolves multi-spot planar ambiguity, and compiles the solved floor plane directly into the existing `3×3` metric homography (`matrixH` / `inverseMatrixH`) for zero added control-loop latency. The four draggable corner handles in full-screen calibration mode are decoupled into an optional freeform convex **Safe Drive Boundary (Keep-In Zone)** enforced across tap-to-drive, auto cat targeting, and the `OpticalWatchdog` out-of-bounds emergency stop—with a live perspective-projected `0.5 m` metric verification grid and lossless v2 persistence with graceful v1 upgrade migration.

## Technical Context

**Language/Version**: Kotlin 2.2.10 (Java 11 bytecode target, Android Gradle Plugin 9.5.3)  
**Primary Dependencies**: AndroidX CameraX 1.4.1 (`camera-core`, `camera-camera2`, `camera-lifecycle`, `camera-view`), OpenCV Android SDK 4.10.0 (`org.opencv:opencv`, `Calib3d.solvePnPGeneric`), Jetpack Compose (BOM 2024.10.01, Material 3), Kotlin Coroutines 1.9.0, Google LiteRT 1.4.0  
**Storage**: Android `SharedPreferences` via `CalibrationStorage` abstraction (upgraded to schema v2 storing IEEE-754 `Double` raw bits for `matrixH`, safe boundary corners, and marker physical size; `InMemoryCalibrationStorage` for JVM tests)  
**Testing**: JUnit 4.13.2 + `kotlinx-coroutines-test` 1.9.0 (deterministic JVM unit tests for math, burst collector, persistence, and ViewModel); AndroidX JUnit/Espresso for instrumented verification  
**Target Platform**: Native Android (`minSdk = 24`, `targetSdk = 37`), stationary overhead smartphone (including logical multi-camera `0.5x` ultra-wide lenses)  
**Project Type**: Native Android mobile robotics vision-controller application  
**Performance Goals**: Live ArUco tracking `>= 30 FPS`, closed-loop control `20 Hz`, end-to-end vision-to-BLE latency `< 80 ms` (`60 ms` target), auto-calibration stability burst `< 3 s` (`~0.3 s` typical at 30 FPS), floor-plane solve `< 5 ms`, recalibration motor halt `< 100 ms`  
**Constraints**: 100% offline on-device execution; zero physical floor tape/rectangle markings; zero added per-frame runtime overhead during navigation; explicit native OpenCV `Mat` cleanup in `try-finally` blocks; `< 1 mm` metric drift when editing safe drive boundary handles  
**Scale/Scope**: Single-module Android app (`app/`); ~6 new core classes (`CameraIntrinsics`, `Camera2IntrinsicsExtractor`, `MarkerPoseEstimator`, `OpenCvMarkerPoseEstimator`, `PureKotlinPlanarPoseEstimator`, `ArUcoFloorCalibrator`, `CalibrationSampleCollector`), targeted updates to `HomographyCalibration`, `HomographyMath`, `CalibrationRepository`, `RobotPose`, `PoseSmoother`, `ControllerViewModel`, `ControllerScreen`, `CameraOverlayCanvas`, `TelemetryHudPanel`, and active docs (`docs/spec.md`, `docs/user-instruction.md`).

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

### Pre-Design & Post-Design Gate Evaluation

| Constitution Principle | Status | Compliance Design |
| :--- | :--- | :--- |
| **I. Real-Time Vision & Control Latency (`< 80 ms`)** | **PASS** | Auto-calibration runs only while `isRecalibrating == true` (motors halted). Once confirmed, the solved 3D floor plane is baked into the exact same `3×3` `matrixH` / `inverseMatrixH` used today—adding `0 ms` to 30 FPS tracking and 20 Hz PID control. `OpenCvMarkerPoseEstimator` releases every native OpenCV `Mat` inside `try-finally` blocks. |
| **II. Multi-Threaded Isolation & Non-Blocking Concurrency** | **PASS** | Camera frames remain on `CameraXAnalysisThread`, ArUco detection on `Dispatchers.Default`, calibration burst solving off the Main/UI thread, and Compose rendering at 60 Hz on MainLooper. |
| **III. Floor-Plane Homography & Metric-Space Control** | **PASS** | All navigation vectors, headings, cross-track errors, and `5 cm` arrival tolerances remain in metric floor-plane coordinates `(x, y, θ_floor)` projected through `3×3` `matrixH` (`imageToFloor` & `transformHeading`). Dynamic on-demand recalibration continues to halt active navigation safely before entering full-screen mode, and confirmed calibrations + boundary coordinates persist across restarts with explicit reset support. |
| **IV. Fail-Safe Hardware & Watchdog Guarantees** | **PASS** | Entering `"Recalibrate Floor"` immediately stops navigation and commands `PWM = [0, 0]`. `OpticalWatchdog` retains `300 ms` optical cutoff, `3.0 s` escalation, and immediate out-of-bounds `EMERGENCY_STOP` evaluated against the decoupled convex safe drive boundary (`RobotPose.isWithinBounds`). Autonomous navigation is strictly gated when uncalibrated (`isFloorCalibrated == false`). |
| **V. Verification-First & Hardware-Decoupled Testability** | **PASS** | `ArUcoFloorCalibrator`, `PureKotlinPlanarPoseEstimator`, `CalibrationSampleCollector`, `HomographyMath.isPointInsideConvexQuad`, `CalibrationRepository` (v2 + legacy v1 migration), and `ControllerViewModel` auto-calibration workflows are 100% pure Kotlin and deterministically unit-tested on the JVM prior to field runs. |

**Gate Result**: **ALL GATES PASS** (pre-research and post-Phase 1 design). No constitutional amendments or complexity waivers required.

## Project Structure

### Documentation (this feature)

```text
specs/011-aruco-floor-autocalibration/
├── plan.md                                      # This file (/speckit-plan output)
├── research.md                                  # Phase 0 research decisions
├── data-model.md                                # Phase 1 domain entities, states & v2 schema
├── quickstart.md                                # Phase 1 validation & test guide
├── contracts/
│   └── aruco-autocalibration-contract.md        # Phase 1 solver, intrinsics, storage & UI contracts
└── tasks.md                                     # Phase 2 output (/speckit-tasks - not created here)
```

### Source Code (repository root)

```text
app/src/main/java/com/example/robotjcontrolerfixedcamera_as/
├── domain/
│   └── model/
│       ├── CalibrationModels.kt                 # NEW: CalibrationMode, IntrinsicsSource, CameraIntrinsics,
│       │                                        #      ArUcoCalibrationSample, CalibrationQuality,
│       │                                        #      AutoCalibrationSessionState
│       ├── HomographyCalibration.kt             # UPDATED: decoupled safe boundary helpers, metadata fields,
│       │                                        #          withUpdatedSafeBoundary() preserving matrixH
│       └── RobotPose.kt                         # UPDATED: optional isWithinSafeBoundary flag for convex quad
├── homography/
│   ├── HomographyMath.kt                        # UPDATED: isPointInsideConvexQuad() + 3x3 matrix helpers
│   ├── MarkerPoseEstimator.kt                   # NEW: hardware-decoupled MarkerPoseEstimator interface +
│   │                                            #      PlanarPoseCandidate + PureKotlinPlanarPoseEstimator
│   ├── OpenCvMarkerPoseEstimator.kt             # NEW: OpenCV Calib3d.solvePnPGeneric(IPPE_SQUARE) with
│   │                                            #      deterministic try-finally Mat cleanup
│   ├── ArUcoFloorCalibrator.kt                  # NEW: 1..3 sample IPPE ambiguity resolution, 3D plane fit,
│   │                                            #      scale lock, and 3x3 matrixH/inverseMatrixH synthesis
│   ├── CalibrationSampleCollector.kt            # NEW: 8-frame stability burst accumulator, jitter/span/distinctness
│   └── CalibrationRepository.kt                 # UPDATED: schema v2 lossless Double persistence, markerSizeCm
│                                                #          persistence, graceful v1 legacy upgrade clearing
├── vision/
│   ├── Camera2IntrinsicsExtractor.kt            # NEW: CameraX/Camera2 physical 0.5x ultra-wide intrinsics
│   │                                            #      extractor + upright rotation transform + fallbacks
│   ├── CameraFrameAnalyzer.kt                   # UPDATED: expose raw frame size + rotationDegrees callback
│   │                                            #          for exact upright intrinsics computation
│   └── PoseSmoother.kt                          # UPDATED: pass optional boundary check into smoothed RobotPose
└── ui/
    ├── ControllerIntent.kt                      # UPDATED: MarkerSizeCmChanged, AutoCalibrateClicked,
    │                                            #          AddCalibrationSampleClicked, ConfirmAutoCalibrationClicked
    ├── ControllerViewModel.kt                   # UPDATED: calibrationSession StateFlow, burst feeding,
    │                                            #          auto-calibration solve, decoupled boundary drag,
    │                                            #          uncalibrated navigation gate, v1 legacy notice
    ├── ControllerScreen.kt                      # UPDATED: extract/supply CameraIntrinsics on camera bind/zoom,
    │                                            #          upgraded full-screen CalibrationOverlayBar
    ├── CameraOverlayCanvas.kt                   # UPDATED: real perspective-projected 0.5 m metric floor grid,
    │                                            #          captured sample markers (#1..#3), decoupled boundary labels
    └── TelemetryHudPanel.kt                     # UPDATED: boundary fault wording & calibration status cue

app/src/test/java/com/example/robotjcontrolerfixedcamera_as/
├── homography/
│   ├── ArUcoFloorCalibratorTest.kt              # NEW: synthetic oblique pinhole 1-spot & 3-spot accuracy tests
│   ├── CalibrationSampleCollectorTest.kt        # NEW: burst averaging, jitter, timeout & distinct-spot tests
│   ├── CalibrationRepositoryTest.kt             # UPDATED: schema v2 persistence & v1 legacy migration tests
│   └── HomographyMathTest.kt                    # UPDATED: isPointInsideConvexQuad & decoupled boundary tests
└── ui/
    ├── ControllerViewModelAutoCalibrateTest.kt  # NEW: end-to-end auto-calibration & decoupled boundary tests
    └── ControllerViewModelRecalibrateTest.kt    # UPDATED: aligned with ArUco auto-calibration flow

docs/
├── spec.md                                      # UPDATED: Section 2.2 ArUco auto-calibration & safe drive boundary
└── user-instruction.md                          # UPDATED: remove physical floor rectangle instructions; document
                                                 #          one-tap & 3-spot ArUco auto-calibration setup
```

**Structure Decision**: Retain the existing single-module Android Clean/MVVM package structure (`domain/model`, `homography`, `vision`, `control`, `ui`) to minimize churn and keep all pure-Kotlin geometric solvers inside `homography/` (JVM-testable) while isolating Android Camera2 and OpenCV JNI calls in `Camera2IntrinsicsExtractor.kt` and `OpenCvMarkerPoseEstimator.kt`.

## Key Architectural Details & Risk Mitigations

1. **Logical Multi-Camera `0.5x` Ultra-Wide Intrinsics Mismatch (High Risk → Mitigated)**:
   - On Pixel and similar Android devices, logical camera `LENS_INTRINSIC_CALIBRATION` reports the `1.0x` main lens even when `zoomRatio = 0.5f` routes to the physical ultra-wide sensor.
   - `Camera2IntrinsicsExtractor` explicitly inspects physical sub-cameras (`getPhysicalCameraIds()` on API 28+), selects the shortest-focal-length back sub-camera when `zoomRatio < 0.9f`, scales from `SENSOR_INFO_ACTIVE_ARRAY_SIZE` to the actual `ImageAnalysis` buffer dimensions, and rotates `(fx, fy, cx, cy)` into upright coordinates matching `CameraFrameAnalyzer`'s `rotationDegrees`.
2. **Single-Marker IPPE Tilt Ambiguity on Small Distant Tags (Medium Risk → Mitigated)**:
   - Small markers (~40–70 px) viewed nearly top-down can produce two symmetric IPPE tilt solutions.
   - Mitigated by (a) 8-frame sub-pixel corner averaging (`CalibrationSampleCollector`), (b) physical floor plausibility + reprojection ranking for 1-spot captures, and (c) exhaustive $2^N \le 8$ multi-spot coplanarity combination selection + scale lock when the operator captures 2–3 spots (`US3`).
3. **Zero Metric Drift During Safe Drive Boundary Adjustments (`SC-005` → Guaranteed by Construction)**:
   - `ArUcoFloorCalibrator` anchors the floor origin to a fixed reference point on the solved floor plane once at solve time.
   - Dragging handles calls `HomographyCalibration.withUpdatedSafeBoundary(editingCornersPx)`, which updates only `imageCornersPx` (and display span) while keeping `matrixH` and `inverseMatrixH` bitwise identical.
4. **Backwards Compatibility of Existing Navigation & Watchdog Suites**:
   - `RobotPose.isWithinSafeBoundary` defaults to `null` (falling back to `[0..1]²` when unset) and `HomographyCalibration` retains sensible defaults so existing `PidMotionControllerTest`, `OpticalWatchdogTest`, `ControllerViewModelTapToDriveTest`, and `ControllerViewModelCatAutoTargetTest` remain green with minimal targeted updates.

## Complexity Tracking

No Constitution Check violations; no extra modules, external libraries, or architectural exceptions introduced.
