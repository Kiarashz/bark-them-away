---

description: "Actionable, dependency-ordered task list for Vision-Guided Robotics Controller"
---

# Tasks: Vision-Guided Robotics Controller

**Input**: Design documents from `/specs/001-vision-guided-robot-nav/`

**Prerequisites**: [plan.md](file:///C:/Users/kiara/AndroidStudioProjects/RobotJcontrolerfixedcameraAS/specs/001-vision-guided-robot-nav/plan.md) (required), [spec.md](file:///C:/Users/kiara/AndroidStudioProjects/RobotJcontrolerfixedcameraAS/specs/001-vision-guided-robot-nav/spec.md) (required for user stories), [research.md](file:///C:/Users/kiara/AndroidStudioProjects/RobotJcontrolerfixedcameraAS/specs/001-vision-guided-robot-nav/research.md), [data-model.md](file:///C:/Users/kiara/AndroidStudioProjects/RobotJcontrolerfixedcameraAS/specs/001-vision-guided-robot-nav/data-model.md), [contracts/](file:///C:/Users/kiara/AndroidStudioProjects/RobotJcontrolerfixedcameraAS/specs/001-vision-guided-robot-nav/contracts/)

**Tests**: Hardware-decoupled JVM unit tests are included in every user story phase per Constitution Principle V ("Verification-First & Hardware-Decoupled Testability") and `spec.md` acceptance criteria.

**Organization**: Tasks are grouped by vertical user story (`US1` → `US5`) to enable independent implementation, testing, and incremental demonstration of each slice.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies on incomplete tasks)
- **[Story]**: Which user story this task belongs to (`[US1]`, `[US2]`, `[US3]`, `[US4]`, `[US5]`)
- Exact repository-relative file paths are included in every task description

---

## Phase 1: Setup (Shared Infrastructure)

**Purpose**: Configure Android Gradle dependencies, manifest permissions, and modular package directories

- [X] T001 Configure version catalog entries for Jetpack Compose, CameraX (`1.4.1`), OpenCV Android (`4.10.0`), Lifecycle ViewModel/Runtime KTX, and Kotlin Coroutines (`kotlinx-coroutines-android`, `kotlinx-coroutines-test`) in `gradle/libs.versions.toml`
- [X] T002 Enable Jetpack Compose build features and declare runtime and unit test dependencies in `app/build.gradle.kts`
- [X] T003 [P] Declare permissions (`CAMERA`, `BLUETOOTH_SCAN`, `BLUETOOTH_CONNECT`, `ACCESS_FINE_LOCATION`), hardware feature declarations, and `MainActivity` activity entry in `app/src/main/AndroidManifest.xml`
- [X] T004 [P] Create modular package directories (`domain/model`, `domain/state`, `ble`, `vision`, `homography`, `control`, `thermal`, `ui`) under `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/` and `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/`

---

## Phase 2: Foundational (Blocking Prerequisites)

**Purpose**: Core domain value objects, UI intent contracts, and the atomic `SystemStateMachine` required by all vertical slices

**⚠️ CRITICAL**: No user story work can begin until this phase is complete

- [X] T005 [P] Create `Point2D` value object with `x: Double`, `y: Double`, `distanceTo(other: Point2D): Double`, and `angleTo(other: Point2D): Double` in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/domain/model/Point2D.kt`
- [X] T006 [P] Create `SystemState` enum with values `DISCONNECTED`, `CONNECTING`, `IDLE_UNSET`, `READY_CALIBRATED`, `NAVIGATING`, `TRACKING_LOST`, `ARRIVED`, `EMERGENCY_STOP` in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/domain/model/SystemState.kt`
- [X] T007 [P] Create `MotorCommand` model with `leftPwm: Int` ("Clamped left motor effort ∈ [-100, +100]"), `rightPwm: Int` ("Clamped right motor effort ∈ [-100, +100]"), and `timestampMs: Long` in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/domain/model/MotorCommand.kt`
- [X] T008 [P] Create `TelemetrySnapshot` immutable UI state model with `systemState: SystemState`, `bleDeviceName: String?`, `robotPose: RobotPose?`, `headingErrorDeg: Double`, `crossTrackErrorMeters: Double`, `distanceToTargetMeters: Double?`, `lastMotorCommand: MotorCommand`, `visionFps: Double`, `endToEndLatencyMs: Long`, `isRecalibrating: Boolean`, `thermalStatusLevel: Int`, and `alertMessage: String?` in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/domain/model/TelemetrySnapshot.kt`
- [X] T009 [P] Create `ControllerIntent` sealed interface defining operator UI intents (`ConnectBleClicked`, `DisconnectBleClicked`, `ManualDriveChanged`, `ToggleRecalibrateClicked`, `UpdateCalibrationHandle`, `ConfirmCalibrationClicked`, `ResetCalibrationClicked`, `SetWaypointModeSelected`, `ScreenTappedForWaypoint`, `StartNavigationClicked`, `PauseNavigationClicked`, `ResetNavigationClicked`, `EmergencyStopClicked`, `AcknowledgeEmergencyStopClicked`) in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/ControllerIntent.kt`
- [X] T010 Write JVM unit tests for `SystemStateMachine` transition table and safety guard rejections in `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/control/SystemStateMachineTest.kt`
- [X] T011 Implement atomic `StateFlow`-driven `SystemStateMachine` enforcing all state transition guards and safety overrides in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/domain/state/SystemStateMachine.kt`

**Checkpoint**: Foundation ready — `SystemStateMachine` and core models verified via unit tests; user story implementation can now proceed

---

## Phase 3: User Story 1 - Robot Connection, Manual Drive & Emergency Stop (Priority: P1) 🎯 MVP

**Goal**: Discover and connect to the Apitor Robot J over BLE GATT, serialize and dispatch rate-limited (20 Hz max) differential motor commands, provide manual drive diagnostic sliders, and enforce immediate Emergency Stop ($3\times$ `[0, 0]` burst) and disconnect failsafes.

**Independent Test**: Run `BlePacketSerializerTest` and `BleRateLimitedQueueTest` via `./gradlew testDebugUnitTest`; launch app, connect to robot (or mock driver), move manual left/right motor sliders, and tap **EMERGENCY STOP** to verify immediate `[0, 0]` $3\times$ transmission and modal lock.

### Tests for User Story 1 ⚠️

> **NOTE: Write these tests FIRST, ensure they FAIL before implementation**

- [X] T012 [P] [US1] Write unit tests for 5-byte Apitor BLE packet serialization (`[0xAB, 0xCD, leftInt8, rightInt8, xorChecksum]`) and reference test vectors (`[0,0]`, `[+70,+70]`, `[-50,+50]`) in `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/ble/BlePacketSerializerTest.kt`
- [X] T013 [P] [US1] Write unit tests for 20 Hz (50 ms) conflated single-element overwrite queue and $3\times$ `[0, 0]` Emergency Stop burst in `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/ble/BleRateLimitedQueueTest.kt`

### Implementation for User Story 1

- [X] T014 [P] [US1] Implement `BlePacketSerializer` formatting `toPacketBytes(): ByteArray` with `byteArrayOf(0xAB.toByte(), 0xCD.toByte(), leftPwm.toByte(), rightPwm.toByte(), checksumByte)` where `checksumByte = (0xAB xor 0xCD xor (leftPwm and 0xFF) xor (rightPwm and 0xFF)).toByte()` in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ble/BlePacketSerializer.kt`
- [X] T015 [P] [US1] Define `BleTransportDriver` interface and `BleConnectionStatus` state model in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ble/BleTransportDriver.kt`
- [X] T016 [US1] Implement `BleRateLimitedQueue` with single-element overwrite (`Channel.CONFLATED`), 50 ms minimum dispatch interval (20 Hz max), and unthrottled $3\times$ `[0, 0]` Emergency Stop burst in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ble/BleRateLimitedQueue.kt`
- [X] T017 [US1] Implement `AndroidBleGattDriver` with device name prefix filtering (`"Apitor"`, `"Robot J"`, `"RobotJ"`), 10,000 ms connection timeout, `WRITE_TYPE_NO_RESPONSE` GATT characteristic writes, and auto-reconnect on disconnect in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ble/AndroidBleGattDriver.kt`
- [X] T018 [US1] Implement `ControllerViewModel` Slice 1 state management (`ConnectBleClicked`, `DisconnectBleClicked`, `ManualDriveChanged`, `EmergencyStopClicked`, `AcknowledgeEmergencyStopClicked`) in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/ControllerViewModel.kt`
- [X] T019 [P] [US1] Implement `TelemetryHudPanel` with BLE connection status badge, manual left/right motor diagnostic sliders, motor PWM indicators, persistent red **EMERGENCY STOP** button, and E-Stop lock modal in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/TelemetryHudPanel.kt`
- [X] T020 [US1] Implement `ControllerScreen` scaffold and runtime BLE/Camera permission launchers in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/ControllerScreen.kt` and `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/MainActivity.kt`

**Checkpoint**: User Story 1 (MVP) is complete and independently testable — wireless motor actuation and Emergency Stop safeguards are operational

---

## Phase 4: User Story 2 - Live Overhead Visual Tracking & Pose Overlay (Priority: P2)

**Goal**: Stream live overhead video via CameraX at $\ge 30\text{ FPS}$ (`STRATEGY_KEEP_ONLY_LATEST`), extract Y-plane grayscale bytes without intermediate `Bitmap` allocation, detect ArUco markers with sub-pixel refinement (`< 25 ms`), apply EMA pose smoothing, and render the live bounding box, marker ID, centroid, and heading vector overlay.

**Independent Test**: Run `ArUcoPoseExtractorTest` and `PoseSmootherTest` via `./gradlew testDebugUnitTest`; launch app, point camera at an ArUco marker (`DICT_4X4_50`), and verify smooth bounding-box and heading arrow tracking at $\ge 30\text{ FPS}$.

### Tests for User Story 2 ⚠️

> **NOTE: Write these tests FIRST, ensure they FAIL before implementation**

- [X] T021 [P] [US2] Write unit tests for 4-corner marker centroid calculation and top-edge heading angle $\theta_{\text{px}} = \text{atan2}(c_1.y - c_0.y, c_1.x - c_0.x) \in [-\pi, \pi]$ in `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/vision/ArUcoPoseExtractorTest.kt`
- [X] T022 [P] [US2] Write unit tests for 2D position and circular wrap-around angle Exponential Moving Average (EMA) smoothing in `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/vision/PoseSmootherTest.kt`

### Implementation for User Story 2

- [X] T023 [P] [US2] Create `DetectedMarker` model with `id: Int`, `cornersPx: List<Point2D>` ("Exactly 4 sub-pixel refined corner coordinates [c0, c1, c2, c3] in clockwise order starting from top-left"), `centroidPx: Point2D`, `headingRadPx: Double` ("Orientation angle θ_px = atan2(c1.y - c0.y, c1.x - c0.x) ∈ [-π, π]"), `timestampMs: Long`, and `detectionLatencyMs: Long` in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/domain/model/DetectedMarker.kt`
- [X] T024 [P] [US2] Define `MarkerDetector` interface and implement `ArUcoPoseExtractor` in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/vision/MarkerDetector.kt` and `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/vision/ArUcoPoseExtractor.kt`
- [X] T025 [P] [US2] Implement `PoseSmoother` for circular angle and coordinate EMA filtering in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/vision/PoseSmoother.kt`
- [X] T026 [US2] Implement `OpenCvArUcoDetector` supporting `DICT_4X4_50` and `DICT_6X6_250` with `CornerRefineMethod.CORNER_REFINE_SUBPIX` and `try-finally` `mat.release()` memory management in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/vision/OpenCvArUcoDetector.kt`
- [X] T027 [US2] Implement `CameraFrameAnalyzer` using CameraX `STRATEGY_KEEP_ONLY_LATEST`, zero-copy `YUV_420_888` plane-0 grayscale extraction, `Dispatchers.Default` vision processing, rolling FPS counter, and `try-finally` `imageProxy.close()` in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/vision/CameraFrameAnalyzer.kt`
- [X] T028 [P] [US2] Implement `CameraOverlayCanvas` rendering the detected ArUco marker bounding box, tag ID text label, center point dot, and forward heading arrow in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/CameraOverlayCanvas.kt`
- [X] T029 [US2] Integrate live CameraX `PreviewView` with ultra-wide `0.5x` zoom (`setZoomRatio(0.5f)`), `CameraFrameAnalyzer`, `CameraOverlayCanvas`, and vision FPS telemetry into `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/ControllerViewModel.kt` and `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/ControllerScreen.kt`

**Checkpoint**: User Stories 1 AND 2 are functional — live 30 FPS overhead fiducial tracking and visual pose overlays are active alongside BLE controls

---

## Phase 5: User Story 3 - Interactive Floor Calibration & On-Demand Recalibration (Priority: P3)

**Goal**: Provide 4 draggable floor calibration handles on the live camera preview, compute the $3 \times 3$ homography matrix $H$ and its inverse $H^{-1}$, project marker centroid $(u, v)$ and heading vectors into metric ground coordinates $(x, y, \theta_{\text{floor}})$, persist calibration across app restarts, and support on-demand **Recalibrate Floor** at any time.

**Independent Test**: Run `HomographyMathTest` and `CalibrationRepositoryTest` via `./gradlew testDebugUnitTest`; drag the 4 corner handles on the camera view, confirm calibration, verify ground coordinates $(x, y)$ and floor heading $\theta_{\text{floor}}$ update accurately, restart app to verify persistence, and tap **Recalibrate Floor** to adjust handles dynamically.

### Tests for User Story 3 ⚠️

> **NOTE: Write these tests FIRST, ensure they FAIL before implementation**

- [ ] T030 [P] [US3] Write unit tests for $3 \times 3$ homography matrix $H$ computation, forward/inverse point projection, ground heading vector projection $\theta_{\text{floor}}$, quad convexity validation, and dynamic recalibration in `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/homography/HomographyMathTest.kt`
- [ ] T031 [P] [US3] Write unit tests for saving, restoring, and resetting calibration corner handles and floor dimensions in `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/homography/CalibrationRepositoryTest.kt`

### Implementation for User Story 3

- [ ] T032 [P] [US3] Create `HomographyCalibration` model with `imageCornersPx: List<Point2D>`, `floorWidthMeters: Double` ("default 2.0 m; must be > 0.1"), `floorHeightMeters: Double` ("default 1.5 m; must be > 0.1"), `matrixH: DoubleArray`, and `inverseMatrixH: DoubleArray`, enforcing `imageCornersPx.size == 4` and "Polygon formed by [p0, p1, p2, p3] MUST be strictly convex and non-degenerate (det(H) != 0)" in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/domain/model/HomographyCalibration.kt`
- [ ] T033 [P] [US3] Create `RobotPose` model with `positionMeters: Point2D`, `normalizedPosition: Point2D` ("Normalized floor coordinates (x / W, y / H) where inside calibrated bounds corresponds to [0.0, 1.0] × [0.0, 1.0]"), `headingRadFloor: Double` ("Smoothed ground-plane heading angle θ_floor ∈ [-π, π], computed by projecting both centroidPx and centroidPx + (cos(headingRadPx), sin(headingRadPx)) through H"), `rawCentroidPx: Point2D`, `rawCornersPx: List<Point2D>`, `markerId: Int`, `isWithinBounds: Boolean` ("true iff normalizedPosition.x in 0.0..1.0 && normalizedPosition.y in 0.0..1.0"), and `timestampMs: Long` in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/domain/model/RobotPose.kt`
- [ ] T034 [US3] Define `HomographySolver` interface and implement `HomographyMath` (8-DOF projective linear solver, `imageToFloor`, `floorToImage`, and two-point forward vector `transformHeading`) in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/homography/HomographySolver.kt` and `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/homography/HomographyMath.kt`
- [ ] T035 [US3] Implement `CalibrationRepository` with `SharedPreferences` storage and default inset corner reset (`[0.15, 0.15]` to `[0.85, 0.85]`) in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/homography/CalibrationRepository.kt`
- [ ] T036 [P] [US3] Add interactive 4-corner draggable calibration handles (`p0..p3`) and calibrated floor quadrilateral rendering to `CameraOverlayCanvas` in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/CameraOverlayCanvas.kt`
- [ ] T037 [US3] Wire `ToggleRecalibrateClicked` (pausing navigation first if active), `UpdateCalibrationHandle`, `ConfirmCalibrationClicked`, `ResetCalibrationClicked`, and ground-projected `RobotPose` telemetry into `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/ControllerViewModel.kt` and `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/TelemetryHudPanel.kt`

**Checkpoint**: User Stories 1, 2, AND 3 are functional — camera pixel coordinates and headings are projected into calibrated metric floor space with persistent, on-demand recalibration

---

## Phase 6: User Story 4 - Autonomous Point-to-Point Waypoint Navigation (Priority: P4)

**Goal**: Enable setting Waypoints A (Start) and B (Target) on the calibrated floor, execute the 20 Hz closed-loop PID + Cross-Track motion controller with turn deceleration, pivot-in-place for $|\Delta \theta| > 90^\circ$, integral anti-windup ($\pm 30\%$), and approach ramp deceleration, stop within $R_{\text{target}} = 0.05\text{ m}$ for 3 consecutive ticks (`ARRIVED`), and display full navigation telemetry and path vectors.

**Independent Test**: Run `PidMotionControllerTest` via `./gradlew testDebugUnitTest`; set Point A and Point B on the calibrated floor preview, tap **START NAV**, and verify that differential motor outputs steer the robot along $AB$ and transition to `ARRIVED` within $5\text{ cm}$ of Point B.

### Tests for User Story 4 ⚠️

> **NOTE: Write these tests FIRST, ensure they FAIL before implementation**

- [ ] T038 [P] [US4] Write unit tests for PID + Cross-Track steering $\omega(t)$, integral anti-windup clamping ($\pm 30\%$), pivot-in-place turn mode ($|\Delta \theta| > 90^\circ$ until $\le 20^\circ$), approach deceleration ramp, differential PWM clamping `[-100, +100]`, and 3-tick `ARRIVED` confirmation in `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/control/PidMotionControllerTest.kt`

### Implementation for User Story 4

- [ ] T039 [P] [US4] Create `NavigationWaypoints` model with `pointAMeters: Point2D?`, `pointBMeters: Point2D?`, `toleranceRadiusMeters: Double` ("Arrival threshold R_target (default 0.05 m / 5 cm; configurable 0.02..0.50 m)"), `rampDistanceMeters: Double` ("Approach deceleration ramp radius D_ramp (default 0.30 m)"), and `isComplete` ("Both pointAMeters and pointBMeters are non-null and lie within [0, W] × [0, H]") in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/domain/model/NavigationWaypoints.kt`
- [ ] T040 [P] [US4] Create `PidControllerConfig` model with `kp: Double = 45.0`, `ki: Double = 2.0`, `kd: Double = 8.0`, `kCrossTrack: Double = 25.0`, `maxIntegralEffort: Double = 30.0` ("Anti-windup clamp ceiling (default 30.0 PWM units)"), `cruiseSpeedPwm: Int = 70` ("Base forward effort percentage V_cruise (default 70, range 20..100)"), `turnSlowdownFactor: Double = 0.8`, `pivotEnterThresholdRad: Double = Math.PI / 2` ("Heading error above which robot pivots in place (90° = π/2)"), and `pivotExitThresholdRad: Double = Math.PI / 9` ("Heading error below which robot resumes forward motion (20° = π/9)") in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/domain/model/PidControllerConfig.kt`
- [ ] T041 [US4] Implement `PidMotionController` computing normalized ground-plane heading error $\Delta \theta \in [-\pi, \pi]$, perpendicular cross-track distance $e(t)$ to segment $AB$, pivot-in-place hysteresis, speed scaling profile, and clamped `MotorCommand` in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/control/PidMotionController.kt`
- [ ] T042 [US4] Implement `ClosedLoopNavigationCoordinator` running the fixed-rate 20 Hz (50 ms) control ticker coroutine, 3-consecutive-tick `ARRIVED` verification, arrival chime playback, and end-to-end latency tracking in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/control/ClosedLoopNavigationCoordinator.kt`
- [ ] T043 [P] [US4] Render green Point A marker, red Point B marker with arrival tolerance circle, and live Robot $\to$ Point B path vector line on `CameraOverlayCanvas` in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/CameraOverlayCanvas.kt`
- [ ] T044 [US4] Wire `SetWaypointModeSelected`, `ScreenTappedForWaypoint`, `StartNavigationClicked`, `PauseNavigationClicked`, `ResetNavigationClicked`, and live navigation telemetry (`headingErrorDeg`, `crossTrackErrorMeters`, `distanceToTargetMeters`, `endToEndLatencyMs`) in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/ControllerViewModel.kt` and `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/TelemetryHudPanel.kt`

**Checkpoint**: User Stories 1–4 are complete — end-to-end autonomous point-to-point navigation from Point A to Point B is operational

---

## Phase 7: User Story 5 - Optical Loss Watchdog, Boundary Protection & Thermal Resilience (Priority: P5)

**Goal**: Harden autonomous operation with a 300 ms optical occlusion watchdog (`TRACKING_LOST` + immediate `PWM=[0,0]`), automatic resumption if re-acquired within 3.0 s, escalation to `EMERGENCY_STOP` after 3.0 s or upon exiting normalized floor bounds $[0.0, 1.0]^2$, and dynamic thermal throttling adaptation (`OnThermalStatusChangedListener`).

**Independent Test**: Run `OpticalWatchdogTest` and `ThermalAdaptationManagerTest` via `./gradlew testDebugUnitTest`; during active navigation, cover the robot's ArUco marker for 1 s (verify stop within 300 ms and auto-resume) and for $> 3.0\text{ s}$ (verify transition to `EMERGENCY_STOP`).

### Tests for User Story 5 ⚠️

> **NOTE: Write these tests FIRST, ensure they FAIL before implementation**

- [ ] T045 [P] [US5] Write unit tests for 300 ms optical loss cutoff (`NAVIGATING` $\to$ `TRACKING_LOST` + `PWM=[0,0]`), $\le 3.0\text{ s}$ pose recovery (`TRACKING_LOST` $\to$ `NAVIGATING`), $> 3.0\text{ s}$ escalation (`TRACKING_LOST` $\to$ `EMERGENCY_STOP`), and out-of-bounds immediate stop in `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/control/OpticalWatchdogTest.kt`
- [ ] T046 [P] [US5] Write unit tests for thermal state mitigation (`THERMAL_STATUS_SEVERE` / `THERMAL_STATUS_CRITICAL` triggering 720p downscale, ROI crop around last known robot pose, and 15 FPS frame throttle) in `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/thermal/ThermalAdaptationManagerTest.kt`

### Implementation for User Story 5

- [ ] T047 [US5] Implement `OpticalWatchdog` evaluating frame age against the 300 ms loss threshold, 3,000 ms escalation timeout, and `RobotPose.isWithinBounds` normalized $[0.0, 1.0] \times [0.0, 1.0]$ boundary check in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/control/OpticalWatchdog.kt`
- [ ] T048 [US5] Implement `ThermalAdaptationManager` registering `PowerManager.OnThermalStatusChangedListener` (API 29+), computing dynamic ROI/FPS/resolution policy, and releasing CPU wake locks on activity pause/stop in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/thermal/ThermalAdaptationManager.kt`
- [ ] T049 [US5] Integrate `OpticalWatchdog` and `ThermalAdaptationManager` into `ClosedLoopNavigationCoordinator`, `CameraFrameAnalyzer`, and `ControllerViewModel` in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/control/ClosedLoopNavigationCoordinator.kt`, `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/vision/CameraFrameAnalyzer.kt`, and `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/ControllerViewModel.kt`
- [ ] T050 [US5] Add `TRACKING_LOST` recovery countdown banner, out-of-bounds fault alert, and thermal throttling badge to `TelemetryHudPanel` in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/TelemetryHudPanel.kt`

**Checkpoint**: All 5 User Stories are complete and hardened for real-world indoor operation

---

## Phase 8: Polish & Cross-Cutting Concerns

**Purpose**: Release optimization rules, full unit test verification, and debug APK compilation gate

- [ ] T051 [P] Add R8/ProGuard keep rules for OpenCV native JNI bindings in `app/src/main/keepRules/rules.keep`
- [ ] T052 Execute full JVM unit test suite (`.\gradlew.bat testDebugUnitTest`) and verify all 9 unit test suites pass in `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/`
- [ ] T053 Assemble debug APK (`.\gradlew.bat assembleDebug`) and verify all acceptance criteria in `specs/001-vision-guided-robot-nav/quickstart.md`

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1: `T001`–`T004`)**: No dependencies — starts immediately.
- **Foundational (Phase 2: `T005`–`T011`)**: Depends on Phase 1 completion — **BLOCKS** all user stories.
- **User Story 1 (Phase 3: `T012`–`T020`, P1 🎯 MVP)**: Depends on Phase 2 completion. Establishes BLE actuation, manual drive, and E-Stop UI scaffold.
- **User Story 2 (Phase 4: `T021`–`T029`, P2)**: Depends on Phase 2 completion (core vision/detection tasks `T021`–`T027` can run in parallel with `US1`; UI integration `T028`–`T029` layers onto `ControllerScreen`).
- **User Story 3 (Phase 5: `T030`–`T037`, P3)**: Depends on Phase 2 completion (`HomographyMath` and `CalibrationRepository` `T030`–`T035` can run in parallel with `US1`/`US2`; UI overlay integration `T036`–`T037` builds on `US2`).
- **User Story 4 (Phase 6: `T038`–`T044`, P4)**: Depends on `US1` (BLE actuation), `US2` (marker pose tracking), and `US3` (ground-plane homography projection), though `PidMotionController` (`T038`–`T041`) is pure math and can be unit-tested right after Phase 2.
- **User Story 5 (Phase 7: `T045`–`T050`, P5)**: Depends on `US4` (`ClosedLoopNavigationCoordinator`) for full integration, while `OpticalWatchdog` (`T045`, `T047`) and `ThermalAdaptationManager` (`T046`, `T048`) can be unit-tested independently after Phase 2.
- **Polish (Phase 8: `T051`–`T053`)**: Depends on Phases 1–7 completion.

### Parallel Opportunities

- **Phase 1**: `T003` (`AndroidManifest.xml`) and `T004` (directory creation) run in parallel after `T001`–`T002`.
- **Phase 2**: Value models `T005`, `T006`, `T007`, `T008`, and `T009` all touch separate files and can be implemented in parallel.
- **Within User Story Phases**: All unit test tasks (`T012`/`T013`, `T021`/`T022`, `T030`/`T031`, `T038`, `T045`/`T046`) and domain model tasks (`T023`, `T032`/`T033`, `T039`/`T040`) are marked `[P]` and can be executed concurrently before wiring into `ControllerViewModel`.

---

## Parallel Example: User Story 1 (MVP)

```bash
# 1. Launch User Story 1 unit tests in parallel:
Task T012: "Write unit tests for 5-byte Apitor BLE packet serialization in app/src/test/java/com/example/robotjcontrolerfixedcamera_as/ble/BlePacketSerializerTest.kt"
Task T013: "Write unit tests for 20 Hz conflated single-element overwrite queue in app/src/test/java/com/example/robotjcontrolerfixedcamera_as/ble/BleRateLimitedQueueTest.kt"

# 2. Launch independent BLE components in parallel:
Task T014: "Implement BlePacketSerializer in app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ble/BlePacketSerializer.kt"
Task T015: "Define BleTransportDriver interface in app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ble/BleTransportDriver.kt"
Task T019: "Implement TelemetryHudPanel in app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/TelemetryHudPanel.kt"
```

---

## Implementation Strategy

### MVP First (User Story 1 Only)

1. Complete **Phase 1: Setup** (`T001`–`T004`)
2. Complete **Phase 2: Foundational** (`T005`–`T011`)
3. Complete **Phase 3: User Story 1** (`T012`–`T020`)
4. **STOP and VALIDATE**: Run `./gradlew testDebugUnitTest` and verify BLE connection, manual drive sliders, and Emergency Stop on hardware/simulator.

### Incremental Vertical Slice Delivery

1. **Foundation (`T001`–`T011`)** $\to$ Core models & `SystemStateMachine` ready.
2. **Slice 1 / P1 (`T012`–`T020`)** $\to$ Safe BLE motor actuation, manual control & E-Stop verified.
3. **Slice 2 / P2 (`T021`–`T029`)** $\to$ 30 FPS overhead camera feed & ArUco pose tracking overlay verified.
4. **Slice 3 / P3 (`T030`–`T037`)** $\to$ 4-point floor homography calibration & on-demand recalibration verified.
5. **Slice 4 / P4 (`T038`–`T044`)** $\to$ Autonomous Point A $\to$ Point B closed-loop PID navigation verified.
6. **Slice 5 / P5 (`T045`–`T050`)** $\to$ 300 ms optical watchdog, boundary stop & thermal resilience verified.
7. **Polish (`T051`–`T053`)** $\to$ Full test suite & APK build verified.
