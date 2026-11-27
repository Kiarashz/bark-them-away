---

description: "Actionable, dependency-ordered task list for ArUco Automatic Floor Calibration"
---

# Tasks: ArUco Automatic Floor Calibration

**Input**: Design documents from `/specs/011-aruco-floor-autocalibration/`

**Prerequisites**: `plan.md` (required), `spec.md` (required for user stories), `research.md`, `data-model.md`, `contracts/aruco-autocalibration-contract.md`, `quickstart.md`

**Tests**: Deterministic JVM unit tests are included per project Constitution Principle V (Verification-First & Hardware-Decoupled Testability) and `quickstart.md`.

**Organization**: Tasks are grouped by user story (`US1`–`US4`) to enable independent implementation, verification, and incremental delivery.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies on incomplete tasks)
- **[Story]**: Which user story this task belongs to (`[US1]`, `[US2]`, `[US3]`, `[US4]`)
- Exact repository-relative file paths are included in every task description.

## Path Conventions

- Android main source: `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/`
- JVM unit tests: `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/`
- Active documentation: `docs/`

---

## Phase 1: Setup (Shared Infrastructure)

**Purpose**: Verify baseline test suite and build toolchain before modifying calibration subsystems

- [X] T001 Verify baseline JVM unit tests and debug APK build pass cleanly via `.\gradlew.bat testDebugUnitTest assembleDebug` in repository root `build.gradle.kts`
- [X] T002 [P] Confirm CameraX Camera2 interop (`androidx.camera.camera2.interop.Camera2CameraInfo`) and OpenCV `org.opencv.calib3d.Calib3d.solvePnPGeneric` (`SOLVEPNP_IPPE_SQUARE`) availability in `app/build.gradle.kts`

---

## Phase 2: Foundational (Blocking Prerequisites)

**Purpose**: Core domain models, pure-Kotlin convex-quad math, and UI intent contracts required by all user stories

**⚠️ CRITICAL**: No user story work can begin until this phase is complete

- [X] T003 [P] Create `CalibrationModels.kt` defining `CalibrationMode` (`ARUCO_AUTO`, `UNCALIBRATED_DEFAULT`, `LEGACY_RECTANGLE`), `IntrinsicsSource` (`FACTORY_CALIBRATED`, `SENSOR_GEOMETRY_ESTIMATE`, `DEFAULT_FOV_ESTIMATE`), `CameraIntrinsics` (enforcing `fx > 0.0`, `fy > 0.0`, `0.0 < cx < frameWidthPx`, `0.0 < cy < frameHeightPx`, `distortionCoeffs` size `0` or `5`, `frameWidthPx > 0`, `frameHeightPx > 0`, `isEstimated`, and `scaledToFrame()`), `ArUcoCalibrationSample` (enforcing `markerId >= 0`, 4 clockwise convex corners with max span `>= 20.0 px`, `markerSizeMeters in 0.02..1.00`, `frameCount >= 1`, `maxCornerJitterPx in 0.0..4.0`), `CalibrationQuality` (`HIGH`, `MEDIUM`, `LOW`), and `AutoCalibrationSessionState` in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/domain/model/CalibrationModels.kt`
- [X] T004 [P] Add pure-Kotlin `isPointInsideConvexQuad(point: Point2D, quadCorners: List<Point2D>): Boolean` (same-sign edge cross-product test with `-1e-9` boundary tolerance) and `3×3` matrix multiplication helper in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/homography/HomographyMath.kt`
- [X] T005 [P] Add optional `val isWithinSafeBoundary: Boolean? = null` to `RobotPose` (so `isWithinBounds` returns `isWithinSafeBoundary ?: (normalizedPosition.x in 0.0..1.0 && normalizedPosition.y in 0.0..1.0)`) in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/domain/model/RobotPose.kt` and update `smoothPose` to support an optional boundary check predicate in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/vision/PoseSmoother.kt`
- [X] T006 Update `HomographyCalibration` with `calibrationMode`, `markerSizeCm` (`2.0..100.0`, default `10.0`), `sampleCount` (`0..3`), `reprojectionErrorPx` (`>= 0.0`), `quality`, `calibratedFrameWidthPx`, `calibratedFrameHeightPx`, `isConfirmedAutoCalibrated`, `safeBoundaryCornersMeters`, `isImagePointInSafeBoundary()`, `isFloorPointInSafeBoundary()`, and `withUpdatedSafeBoundary(newCornersPx)` (validating strict convexity and area `>= 1000.0 px²` while preserving bitwise-identical `matrixH` and `inverseMatrixH`) in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/domain/model/HomographyCalibration.kt` (depends on T003, T004)
- [X] T007 [P] Add `MarkerSizeCmChanged(inputText: String)`, `AutoCalibrateClicked`, `AddCalibrationSampleClicked`, and `ConfirmAutoCalibrationClicked` intents in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/ControllerIntent.kt`

**Checkpoint**: Foundation ready — all domain models, convex containment helpers, and intent contracts compile cleanly

---

## Phase 3: User Story 1 - One-Tap Automatic Floor Calibration Using the ArUco Marker (Priority: P1) 🎯 MVP

**Goal**: Enable stationary overhead one-tap ArUco floor calibration (including `0.5x` ultra-wide view) from a single known-size printed ArUco marker without any physical floor rectangle markings, rendering a perspective-aligned `0.5 m` metric verification grid over the live camera preview.

**Independent Test**: Mount camera stationary overhead with an ArUco marker of known physical side length on the floor (zero floor tape), open full-screen calibration, confirm marker size (`10.0 cm` default), tap `"Auto-Calibrate"`, verify the `0.5 m` metric grid aligns with floor geometry, confirm calibration, and verify `1.0 m` robot travel measures accurately within `±8%`.

### Implementation for User Story 1

- [X] T008 [P] [US1] Create `MarkerPoseEstimator` functional interface, `PlanarPoseCandidate(rotationMatrix3x3, translationMeters, reprojectionErrorPx)`, and deterministic JVM `PureKotlinPlanarPoseEstimator` (extracting rigid 6-DOF pose `R in SO(3), t` from `K^-1 * H_marker` with orthonormalization and Gauss-Newton corner reprojection refinement, sorted by ascending `reprojectionErrorPx`) in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/homography/MarkerPoseEstimator.kt`
- [X] T009 [P] [US1] Implement `OpenCvMarkerPoseEstimator` wrapping `Calib3d.solvePnPGeneric(..., Calib3d.SOLVEPNP_IPPE_SQUARE)` with camera matrix `K` and `distortionCoeffs`, converting Rodrigues `rvec` to row-major `3×3` rotation matrices, computing RMS corner reprojection error, and releasing every OpenCV `Mat`/`MatOfPoint2f`/`MatOfPoint3f`/`MatOfDouble` inside `try-finally` blocks in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/homography/OpenCvMarkerPoseEstimator.kt`
- [X] T010 [P] [US1] Implement `CalibrationSampleCollector` (pure Kotlin accumulator for `TARGET_BURST_FRAMES = 8` consecutive detections within `CAPTURE_TIMEOUT_MS = 3_000L`, enforcing consistent `markerId`, min marker span `>= 20.0 px`, max corner jitter `<= 4.0 px` from running mean, returning `BurstCaptureUpdate.InProgress` / `Completed` / `Failed` with averaged sub-pixel corners) in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/homography/CalibrationSampleCollector.kt`
- [X] T011 [US1] Implement `ArUcoFloorCalibrator` (`AutoCalibrationSolveResult.Success` / `Failure`) supporting single-spot floor-plane solving: selecting physically plausible pose (`t_z > 0.15 m`, `|n_z| >= 0.20`, `reprojectionErrorPx <= 6.0`), building camera-aligned orthonormal floor basis `(e_x, e_y)` and locked floor origin `O_floor` (independent of safe boundary handles), synthesizing `matrixH = (K * [e_x, e_y, O_floor])^-1` and `inverseMatrixH`, computing safe boundary bounding dimensions, and assigning `CalibrationQuality` (`HIGH`/`MEDIUM`/`LOW`) in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/homography/ArUcoFloorCalibrator.kt` (depends on T006, T008)
- [X] T012 [P] [US1] Implement `Camera2IntrinsicsExtractor` using CameraX `Camera2CameraInfo` and Android `CameraManager` to select the physical ultra-wide back sub-camera (`getPhysicalCameraIds()` shortest focal length when `activeZoomRatio < 0.9f`), read `LENS_INTRINSIC_CALIBRATION` + `LENS_DISTORTION` scaled from `SENSOR_INFO_ACTIVE_ARRAY_SIZE` to raw `ImageAnalysis` dimensions, rotate `(fx, fy, cx, cy)` into upright `0/90/180/270` coordinates, and fall back gracefully to `SENSOR_GEOMETRY_ESTIMATE` (`LENS_INFO_AVAILABLE_FOCAL_LENGTHS` + `SENSOR_INFO_PHYSICAL_SIZE`) or `DEFAULT_FOV_ESTIMATE` (`100°` ultra-wide / `68°` wide) in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/vision/Camera2IntrinsicsExtractor.kt`
- [X] T013 [US1] Update `CameraFrameAnalyzer` to report raw sensor frame dimensions (`rawWidth`, `rawHeight`) and `normalizedRotationDegrees` alongside processed frames via an optional `onCameraGeometryChanged` callback in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/vision/CameraFrameAnalyzer.kt`
- [X] T014 [US1] Wire `calibrationSession: StateFlow<AutoCalibrationSessionState>`, `onCameraIntrinsicsUpdated(CameraIntrinsics)`, marker size input validation (`2.0..100.0 cm`, default `10.0 cm`), burst capture feeding in `onVisionFrameProcessed`, single-spot auto-calibration solve via injectable `ArUcoFloorCalibrator`, and `ConfirmAutoCalibrationClicked` handling in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/ControllerViewModel.kt` (depends on T007, T010, T011)
- [X] T015 [US1] Replace the synthetic 1/3 lerp grid in `CameraOverlayCanvas` with a real perspective-projected `0.5 m` metric floor reference grid computed via `HomographyMath.floorToImage(Point2D(xM, yM), inverseMatrixH)` clipped to the visible camera frame whenever `isRecalibrating && candidateCalibration != null`, rendered strictly through `CameraViewportMapper` in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/CameraOverlayCanvas.kt`
- [X] T016 [US1] Wire `Camera2IntrinsicsExtractor` (re-extracting on camera bind, zoom change, and raw geometry/rotation updates) and `OpenCvMarkerPoseEstimator` in `ControllerScreen`, and upgrade `CalibrationOverlayBar` with live ArUco tag detection badge, `"Marker (cm)"` numeric input with inline validation, `"Auto-Calibrate"` primary button, burst capture progress, quality/zone dimension status, and `"Confirm"` button in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/ControllerScreen.kt` (depends on T012, T013, T014, T015)

### Unit Tests for User Story 1

- [X] T017 [P] [US1] Write unit tests for `CalibrationSampleCollector` verifying 8-frame sub-pixel corner averaging, corner jitter `> 4.0 px` burst failure, `3_000 ms` timeout failure, marker ID change handling, and `< 20.0 px` span rejection in `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/homography/CalibrationSampleCollectorTest.kt`
- [X] T018 [P] [US1] Write unit tests for single-spot `ArUcoFloorCalibrator` + `PureKotlinPlanarPoseEstimator` projecting synthetic square markers from oblique overhead pinhole cameras (`0°`, `20°`, `35°`, `45°` tilt) and asserting `1.0 m` metric distance recovery within `< ±2%` (noiseless) and `< ±8%` (with `±0.5 px` corner noise), heading accuracy, and rejection of inverted/grazing/high-error poses in `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/homography/ArUcoFloorCalibratorTest.kt`

**Checkpoint**: User Story 1 (MVP) is complete and independently testable — stationary one-tap ArUco auto-calibration works end-to-end with a live `0.5 m` metric floor grid and zero physical floor markings.

---

## Phase 4: User Story 2 - Decoupled Freeform Safe Drive Boundary (Keep-In Zone) (Priority: P2)

**Goal**: Decouple the four draggable corner handles from metric floor calibration so operators can freely fence off walls and furniture with any convex quadrilateral while producing `0%` (`< 1 mm`) drift in metric coordinates, enforcing tap-to-drive, auto cat-target, and `OpticalWatchdog` out-of-bounds emergency stop against that exact convex boundary.

**Independent Test**: Complete auto-calibration, drag boundary handles inward into an irregular convex quadrilateral, verify metric distances between fixed floor points change by `< 1 mm`, verify taps and cat detections outside the boundary are rejected, and verify robot crossing outside the boundary triggers immediate `EMERGENCY_STOP`.

### Implementation for User Story 2

- [X] T019 [US2] Update `ControllerViewModel` so `handleUpdateCalibrationHandle` updates only `safeBoundaryCornersPx` via `HomographyCalibration.withUpdatedSafeBoundary()` (never recomputing or mutating `matrixH`/`inverseMatrixH`), populates `RobotPose.isWithinSafeBoundary` via `activeCal.isFloorPointInSafeBoundary(filteredPos)`, validates tap-to-drive (`handleScreenTappedForWaypoint`) and auto cat targeting (`onCatDetectionProcessed`) against the convex safe drive boundary, and rejects non-convex or `< 1000.0 px²` boundaries on confirm in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/ControllerViewModel.kt`
- [X] T020 [P] [US2] Update `CameraOverlayCanvas` to label safe drive boundary handles `B0..B3` with true auto-calibrated metric floor coordinates `(x.xxm, y.yym)` (or `B0..B3` prior to auto-calibration), render invalid non-convex quads in red, and keep the `0.5 m` metric floor grid visually anchored while handles are dragged in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/CameraOverlayCanvas.kt`
- [X] T021 [P] [US2] Update out-of-bounds warning text from `[0..1]²` floor quad to `"safe drive boundary"` in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/TelemetryHudPanel.kt` and `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/control/OpticalWatchdog.kt`

### Unit Tests for User Story 2

- [X] T022 [P] [US2] Add unit tests in `HomographyMathTest` covering `isPointInsideConvexQuad` (interior, edge, vertex, exterior, irregular convex polygons) and `HomographyCalibration.withUpdatedSafeBoundary` verifying bitwise-identical `matrixH`/`inverseMatrixH` (`< 1e-9 m` drift) when handles move in `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/homography/HomographyMathTest.kt`
- [X] T023 [US2] Create `ControllerViewModelAutoCalibrateTest` testing decoupled safe boundary dragging with `0.0 mm` metric drift, irregular convex quad tap-to-drive acceptance/rejection, auto cat-target boundary filtering, non-convex/tiny boundary confirmation rejection, and `OpticalWatchdog` out-of-bounds `EMERGENCY_STOP` when exiting an irregular safe boundary in `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/ui/ControllerViewModelAutoCalibrateTest.kt`

**Checkpoint**: User Stories 1 and 2 work together cleanly — metric floor scale and freeform safe drive boundary are completely decoupled and verified.

---

## Phase 5: User Story 3 - Optional Multi-Spot Calibration Refinement (Priority: P2)

**Goal**: Allow operators to confirm immediately after `1` sample or optionally move the robot/marker to `2nd` and `3rd` distinct floor spots and tap `"Add Sample"` to eliminate single-marker planar tilt ambiguity and achieve `±5%` metric accuracy across wide rooms.

**Independent Test**: Capture 1 sample (verifying `"Confirm"` is enabled immediately), move marker to 2 additional spaced spots tapping `"Add Sample"` (`1/3 -> 2/3 -> 3/3`), verify duplicate-spot capture is rejected without losing prior samples, and verify refined 3-spot calibration achieves `< ±5%` error over a `1.0 m` span.

### Implementation for User Story 3

- [X] T024 [US3] Extend `ArUcoFloorCalibrator` to solve `2..3` samples jointly by evaluating all `<= 2^N` (`<= 8`) IPPE pose candidate combinations, scoring 3D coplanarity + normal consistency + reprojection error, fitting the optimal 3D floor plane via closed-form `3×3` covariance Jacobi eigendecomposition across all `4N` 3D marker corners, and applying closed-form scale lock so mean projected marker edge length equals `markerSizeMeters` in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/homography/ArUcoFloorCalibrator.kt`
- [X] T025 [US3] Add distinct-spot centroid guard (`>= 0.12 * hypot(frameWidthPx, frameHeightPx)` from every prior captured sample) in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/homography/CalibrationSampleCollector.kt` and wire `AddCalibrationSampleClicked` (`1/3`, `2/3`, `3/3`, preserving existing samples if a duplicate spot is rejected) in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/ControllerViewModel.kt`
- [X] T026 [P] [US3] Update `CalibrationOverlayBar` in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/ControllerScreen.kt` to transition primary capture action from `"Auto-Calibrate"` to `"Add Sample (N/3)"` (and `"Max 3/3"` at 3 samples) with quality/sample counter badge, and render numbered sample spot markers (`#1`, `#2`, `#3`) in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/CameraOverlayCanvas.kt`

### Unit Tests for User Story 3

- [X] T027 [P] [US3] Add unit tests in `ArUcoFloorCalibratorTest` verifying 2-spot and 3-spot IPPE planar-flip ambiguity resolution and `< ±5%` `1.0 m` distance accuracy under noisy wide-angle oblique projections in `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/homography/ArUcoFloorCalibratorTest.kt`, and add `12%` frame-diagonal distinct-spot rejection tests in `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/homography/CalibrationSampleCollectorTest.kt`
- [X] T028 [US3] Add multi-spot ViewModel tests (`1/3` confirm enabled, `2/3` and `3/3` refinement updating candidate calibration and sample count, duplicate-spot warning preserving prior samples, and `3/3` cap) in `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/ui/ControllerViewModelAutoCalibrateTest.kt`

**Checkpoint**: User Stories 1, 2, and 3 are all independently functional and verified — both 1-tap instant calibration and 3-spot high-accuracy refinement are complete.

---

## Phase 6: User Story 4 - Persistence, On-Demand Recalibration, Safety Halt, and Documentation Alignment (Priority: P3)

**Goal**: Persist auto-calibration (lossless `matrixH`, marker size, safe drive boundary) in schema v2 across app restarts, handle legacy v1 rectangle upgrades gracefully without crashing, enforce `< 100 ms` motor halt on recalibration entry and uncalibrated navigation gating, and align all active documentation.

**Independent Test**: Confirm auto-calibration, relaunch app to verify exact restoration of metric transform, marker size, and safe drive boundary; enter `"Recalibrate Floor"` during active navigation to verify immediate `[0, 0]` motor halt; verify legacy v1 data clears gracefully with an upgrade prompt; verify active docs contain zero physical-rectangle setup instructions.

### Implementation for User Story 4

- [X] T029 [US4] Upgrade `CalibrationStorage`, `StoredCalibrationData`, `InMemoryCalibrationStorage`, `SharedPreferencesCalibrationStorage`, and `CalibrationRepository` to `SCHEMA_VERSION = 2` storing IEEE-754 `Double.toRawBits()` for `matrixH[0..8]`, safe drive boundary corners, `sampleCount`, `reprojectionErrorPx`, `quality`, `calibratedFrameWidthPx`/`calibratedFrameHeightPx`, independently persisted `markerSizeCm` across resets, and `loadCalibrationWithMigrationStatus()` that safely detects and clears legacy v1 (`schema_version < 2`) rectangle calibrations without crashing in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/homography/CalibrationRepository.kt`
- [X] T030 [US4] Wire v2 save/restore, legacy v1 upgrade prompt banner, `isFloorCalibrated` navigation gate (blocking manual tap-to-drive and auto cat targeting when uncalibrated while preserving diagnostic manual sliders and cat repellent audio), immediate `[0, 0]` motor halt on `"Recalibrate Floor"`, `"Reset"` clearing captured samples and restoring default inset boundary handles while retaining `markerSizeCm`, and `"Cancel"` restoring `preEditCalibration` in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/ControllerViewModel.kt` (depends on T029)
- [X] T031 [P] [US4] Update `CalibrationRepositoryTest` to verify schema v2 lossless `Double` `matrixH` round-trip restoration, `markerSizeCm` persistence across `resetCalibration()`, and graceful v1 legacy rectangle migration detection & clearing in `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/homography/CalibrationRepositoryTest.kt`
- [X] T032 [P] [US4] Update `ControllerViewModelRecalibrateTest` and expand `ControllerViewModelAutoCalibrateTest` to verify v2 restart persistence, legacy v1 upgrade prompt, uncalibrated navigation gate, `< 100 ms` motor halt while `NAVIGATING`/`TRACKING_LOST`, `"Reset"` sample clearing, and `"Cancel"` restoration in `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/ui/ControllerViewModelRecalibrateTest.kt` and `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/ui/ControllerViewModelAutoCalibrateTest.kt`
- [X] T033 [P] [US4] Update Section 2.2 (Floor-Plane Calibration), Section 2.6 (UI/UX Overlay), Section 5.2 (Recalibration), and Section 5.5 (Out-of-Bounds Detection) to document ArUco `solvePnP` auto-calibration and decoupled safe drive boundaries in `docs/spec.md`
- [X] T034 [P] [US4] Rewrite Section 2 calibration steps to remove physical floor rectangle measuring/taping instructions and document stationary ArUco Auto-Calibration (marker side length input, one-tap capture, `0.5 m` verification grid, optional 3-spot refinement, and freeform safe drive boundary adjustment) in `docs/user-instruction.md`, and add an assumption supersession note in `specs/003-fullscreen-floor-calibration/spec.md`

**Checkpoint**: All four user stories (`US1`–`US4`) are complete, persistent, safe, and documented.

---

## Phase 7: Polish & Cross-Cutting Concerns

**Purpose**: Native memory audit, full regression test verification, and quickstart validation

- [X] T035 Audit native OpenCV `Mat` cleanup (`try-finally` `release()`) in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/homography/OpenCvMarkerPoseEstimator.kt` and verify existing regression tests (`ControllerViewModelTapToDriveTest.kt`, `ControllerViewModelCatAutoTargetTest.kt`, `ControllerViewModelRepellentSoundTest.kt`, `OpticalWatchdogTest.kt`, `CameraViewportMapperTest.kt`) pass with the updated calibration model and `isFloorCalibrated` gate in `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/`
- [X] T036 Run full Gradle unit test suite and debug APK build (`.\gradlew.bat testDebugUnitTest assembleDebug`) from repository root and resolve any compiler warnings or test failures
- [X] T037 Verify all automated checkpoints and manual validation checklists in `specs/011-aruco-floor-autocalibration/quickstart.md` match the implemented behavior and inspect `git status` / `git diff --stat` for cleanliness

---

## Dependencies & Execution Order

### Phase Dependencies

- **Phase 1 (Setup)**: No dependencies — starts immediately.
- **Phase 2 (Foundational)**: Depends on Phase 1 — BLOCKS all user stories (`US1`–`US4`).
- **Phase 3 (`US1` — P1 MVP)**: Depends on Phase 2 (`T003`–`T007`).
- **Phase 4 (`US2` — P2)**: Depends on Phase 2 and integrates cleanly with `US1` (`T014`, `T015`).
- **Phase 5 (`US3` — P2)**: Depends on `US1` core solver (`T010`, `T011`, `T014`, `T016`); can run in parallel with `US2` (`T019`–`T023`) except where both touch `ControllerViewModel.kt` / `CameraOverlayCanvas.kt`.
- **Phase 6 (`US4` — P3)**: Persistence (`T029`, `T031`) and documentation (`T033`, `T034`) can proceed in parallel once Phase 2 is done; ViewModel integration (`T030`, `T032`) follows `T014`/`T019`/`T025`.
- **Phase 7 (Polish)**: Depends on Phases 3–6 completing.

### User Story Dependencies

- **User Story 1 (P1 — MVP)**: Independent after Phase 2; delivers full stationary one-tap ArUco auto-calibration and `0.5 m` metric grid.
- **User Story 2 (P2)**: Builds on `HomographyCalibration` (`T006`) and `US1` ViewModel/Canvas to enforce decoupled convex safe drive boundaries with zero metric drift.
- **User Story 3 (P2)**: Extends `US1` `ArUcoFloorCalibrator` and `CalibrationSampleCollector` with `2..3` spot refinement and IPPE ambiguity resolution.
- **User Story 4 (P3)**: Persists `US1`–`US3` outputs in schema v2, handles v1 legacy upgrades cleanly, enforces uncalibrated gating, and aligns docs.

### Parallel Opportunities

- **Phase 2**: `T003`, `T004`, `T005`, `T007` touch distinct files and run in parallel before `T006`.
- **Phase 3 (`US1`)**: `T008`, `T009`, `T010`, `T012` run in parallel; `T017` and `T018` run in parallel.
- **Phase 4 (`US2`)**: `T020`, `T021`, `T022` run in parallel once `T019` defines the ViewModel boundary contract.
- **Phase 5 (`US3`)**: `T026` and `T027` run in parallel after `T024`/`T025`.
- **Phase 6 (`US4`)**: `T031`, `T033`, `T034` run in parallel alongside `T030`/`T032`.

---

## Parallel Example: User Story 1

```text
# Batch 1 (parallel core math & Camera2 modules — distinct files):
- T008 [P] [US1] MarkerPoseEstimator.kt (interface + PureKotlinPlanarPoseEstimator)
- T009 [P] [US1] OpenCvMarkerPoseEstimator.kt (Calib3d.solvePnPGeneric IPPE_SQUARE)
- T010 [P] [US1] CalibrationSampleCollector.kt (8-frame burst collector)
- T012 [P] [US1] Camera2IntrinsicsExtractor.kt (0.5x physical sub-camera intrinsics)

# Batch 2 (parallel solver tests — distinct files):
- T017 [P] [US1] CalibrationSampleCollectorTest.kt
- T018 [P] [US1] ArUcoFloorCalibratorTest.kt
```

---

## Implementation Strategy

### MVP First (User Story 1 Only)

1. Complete Phase 1 (Setup) and Phase 2 (Foundational).
2. Complete Phase 3 (`US1`: `T008`–`T018`).
3. **STOP & VALIDATE**: Run `.\gradlew.bat testDebugUnitTest assembleDebug` and verify one-tap stationary ArUco auto-calibration + `0.5 m` metric floor grid works on-device without any floor rectangle.

### Incremental Delivery

1. Setup + Foundational (`T001`–`T007`) → Core domain & convex-quad foundation ready.
2. Add `US1` (`T008`–`T018`) → One-tap ArUco auto-calibration MVP.
3. Add `US2` (`T019`–`T023`) → Decoupled freeform safe drive boundary + zero-drift guarantee + watchdog enforcement.
4. Add `US3` (`T024`–`T028`) → Optional 2–3 spot refinement eliminating IPPE tilt ambiguity.
5. Add `US4` (`T029`–`T034`) → Lossless v2 persistence, safe legacy v1 upgrade migration, uncalibrated navigation gating, and aligned documentation.
6. Polish (`T035`–`T037`) → Native memory audit, full regression green, and quickstart verification.

---

## Notes

- `[P]` tasks operate on independent files with no blocking dependencies on unfinished peer tasks.
- Every task includes exact repository file paths and quotes all numeric/validation constraints verbatim from `data-model.md` and `contracts/aruco-autocalibration-contract.md`.
- Maintain Constitution Principle I (`try-finally` OpenCV `Mat.release()` and `< 80 ms` latency) and Principle IV (`< 100 ms` motor halt on recalibration entry, `300 ms` optical watchdog, immediate out-of-bounds `EMERGENCY_STOP`) at every phase.
