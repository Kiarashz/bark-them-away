---

description: "Task list for Automatic Cat Detection & Mode-Switched Point B Targeting"
---

# Tasks: Automatic Cat Detection & Mode-Switched Point B Targeting

**Input**: Design documents from `/specs/003-cat-detection-auto-target/`

**Prerequisites**: `plan.md` (required), `spec.md` (required for user stories), `research.md`, `data-model.md`, `contracts/cat-detection-and-mode-switch-contract.md`, `quickstart.md`

**Tests**: Unit tests included per Constitution Principle V (Verification-First & Hardware-Decoupled Testability).

**Organization**: Tasks are grouped by user story (`US1`, `US2`, `US3`) to enable independent implementation and testing of each story.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., `US1`, `US2`, `US3`)
- Include exact file paths in descriptions

---

## Phase 1: Setup (Domain Models & Intent Extensions)

**Purpose**: Define `PointBTargetingMode` (`MANUAL`, `AUTO_CAT_DETECTION`), `DetectedCat` (`CatBoundingBoxPx`), and extend `TelemetrySnapshot` and `ControllerIntent`

- [ ] T001 [P] Create `PointBTargetingMode` enum (`MANUAL`, `AUTO_CAT_DETECTION`) in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/domain/model/PointBTargetingMode.kt`
- [ ] T002 [P] Create `CatBoundingBoxPx` (`left`, `top`, `right`, `bottom` clamped to `[0..frameWidthPx, 0..frameHeightPx]`, `right > left`, `bottom > top`) and `DetectedCat` data class (`boundingBoxPx`, `groundContactPx` at `x = (left + right) / 2.0, y = bottom * 0.9 + top * 0.1`, `confidence` in `[0.0f, 1.0f]` with `MIN_CAT_CONFIDENCE = 0.45f`, `timestampMs`, `frameWidthPx > 0`, `frameHeightPx > 0`, `floorPositionMeters: Point2D? = null`) in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/domain/model/DetectedCat.kt`
- [ ] T003 Extend `TelemetrySnapshot` with `targetingMode: PointBTargetingMode = PointBTargetingMode.MANUAL` and `detectedCat: DetectedCat? = null` in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/domain/model/TelemetrySnapshot.kt` and add `data class TargetingModeChanged(val mode: PointBTargetingMode) : ControllerIntent` in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/ControllerIntent.kt`

---

## Phase 2: Foundational (Vision Cat Detection Contract & Engine)

**Purpose**: Create the hardware-decoupled `CatDetector` interface and OpenCV-backed cat detection implementation

**⚠️ CRITICAL**: Must be complete before user story implementation begins

- [ ] T004 [P] Create `CatDetector` functional interface accepting upright frame luminance/pixel data, dimensions, timestamp, and excluded ArUco marker corners in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/vision/CatDetector.kt`
- [ ] T005 Implement `OpenCvCatDetector` (with bundled cascade/detector asset in `app/src/main/assets/haarcascade_frontalcatface_extended.xml` and multi-scale upright/silhouette fallback, excluding the robot's ArUco marker region) in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/vision/OpenCvCatDetector.kt`

**Checkpoint**: Domain models and `CatDetector` vision contract ready

---

## Phase 3: User Story 1 - Mode Switch Between Manual Tap Mode (Default) and Auto Cat-Detection Mode (Priority: P1) 🎯 MVP

**Goal**: Default to **Manual Mode** (`PointBTargetingMode.MANUAL`) on app launch and whenever `"Connect BLE"` is tapped; allow users to tap and play with the bot moving around in Manual Mode; and provide a HUD switch to toggle between **Manual Mode** and **Auto (Cat-Detection) Mode**.

**Independent Test**: Run `ControllerViewModelCatAutoTargetTest` via `.\gradlew.bat testDebugUnitTest`; launch the app, tap `"Connect BLE"`, verify the switch defaults to **Manual Mode**, tap the floor to move the robot around, and toggle the switch to **Auto (Cat) Mode** and back.

### Tests for User Story 1 ⚠️

> **NOTE: Write these tests FIRST, ensure they FAIL before implementation**

- [ ] T006 [P] [US1] Write unit tests verifying `targetingMode` defaults to `PointBTargetingMode.MANUAL` on launch and resets to `MANUAL` upon `ConnectBleClicked`, manual tap-to-drive works in `MANUAL` mode while ignoring cat detections, and `TargetingModeChanged` toggles between `MANUAL` and `AUTO_CAT_DETECTION` in `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/ui/ControllerViewModelCatAutoTargetTest.kt`

### Implementation for User Story 1

- [ ] T007 [P] [US1] Add the **Point B Targeting Mode** switch bar (`"Point B Mode: MANUAL (Tap Floor)"` vs. `"Point B Mode: AUTO (Cat Detection)"` with a Material3 `Switch`) to `TelemetryHudPanel` in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/TelemetryHudPanel.kt`
- [ ] T008 [US1] Implement `TargetingModeChanged` intent handling and reset `targetingMode = PointBTargetingMode.MANUAL` on `ConnectBleClicked` in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/ControllerViewModel.kt`
- [ ] T009 [US1] Wire `telemetry.targetingMode` to `CameraFrameAnalyzer.isCatDetectionEnabled` and `CameraOverlayCanvas` in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/ControllerScreen.kt`

**Checkpoint**: User Story 1 (MVP) is complete and independently testable

---

## Phase 4: User Story 2 - Automatic Point B Assignment & Navigation Upon Cat Detection (Priority: P2)

**Goal**: When switched to **Auto (Cat-Detection) Mode**, detect cats asynchronously at ~5 Hz without slowing down 30 FPS ArUco tracking, project the cat's ground contact point into floor coordinates $(X_{\text{cat}}, Y_{\text{cat}})$, automatically set **Point B** to the cat's floor position (with a $0.15\text{ m}$ jitter deadband), imply **Point A** from the robot's standing position, and drive the robot toward the cat.

**Independent Test**: Run `ControllerViewModelCatAutoTargetTest` via `.\gradlew.bat testDebugUnitTest` to verify automatic Point B placement, $15\text{ cm}$ retargeting deadband, and precondition rejection messages when BLE is disconnected or the robot/cat is out of bounds.

### Tests for User Story 2 ⚠️

- [ ] T010 [P] [US2] Add unit tests in `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/ui/ControllerViewModelCatAutoTargetTest.kt` verifying auto Point B assignment (`pointBMeters = catFloorPos`, implied `pointAMeters = robotPose.positionMeters`), immediate `NAVIGATING` transition, $0.15\text{ m}$ ($15\text{ cm}$) retargeting deadband suppression vs. retargeting when the cat moves $\ge 0.15\text{ m}$, and diagnostic `alertMessage` when BLE is disconnected, robot is missing/out of bounds, or cat is outside `[0..floorW, 0..floorH]`

### Implementation for User Story 2

- [ ] T011 [US2] Update `CameraFrameAnalyzer` to run asynchronous conflated cat detection (`minCatDetectionIntervalMs = 200L`, `isCatProcessing` atomic guard) on `Dispatchers.Default` only when `isCatDetectionEnabled == true`, passing detected cats to `onCatDetected` without blocking 30 FPS ArUco tracking in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/vision/CameraFrameAnalyzer.kt`
- [ ] T012 [US2] Implement `onCatDetectionProcessed(detectedCat: DetectedCat?)` in `ControllerViewModel` to project `groundContactPx` through `homographySolver.imageToFloor`, validate BLE connection, robot visibility/bounds, and cat floor bounds (`[0.0..floorWidthMeters, 0.0..floorHeightMeters]`), enforce the $0.15\text{ m}$ retargeting deadband (`CAT_RETARGET_DEADBAND_METERS = 0.15`), and start/update `ClosedLoopNavigationCoordinator` in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/ControllerViewModel.kt`

**Checkpoint**: User Stories 1 and 2 are complete and independently verified

---

## Phase 5: User Story 3 - Cat Detection Visual Overlay & Safe Mode Transitions (Priority: P3)

**Goal**: Render the detected cat bounding box, ground contact anchor, and `"CAT"` label on `CameraOverlayCanvas` when in `AUTO_CAT_DETECTION` mode, and ensure switching from `AUTO_CAT_DETECTION` back to `MANUAL` (or toggling `"Recalibrate Floor"` / `"EMERGENCY STOP"`) halts active auto-navigation and restores manual tap play.

**Independent Test**: Verify via unit tests and on device that switching from `AUTO_CAT_DETECTION` to `MANUAL` zeroes motors and clears auto-assigned waypoints, tapping the screen while in `AUTO_CAT_DETECTION` prompts the user to switch to Manual Mode if they want to tap manually, and the `"CAT"` bounding box renders on `CameraOverlayCanvas`.

### Implementation for User Story 3

- [ ] T013 [P] [US3] Update `CameraOverlayCanvas` to draw the detected cat bounding box (`#FF6D00`), ground contact anchor point, and `"CAT %.0f%% • (%.2fm, %.2fm)"` label when `targetingMode == PointBTargetingMode.AUTO_CAT_DETECTION` and `detectedCat != null` in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/CameraOverlayCanvas.kt`
- [ ] T014 [US3] Update `ControllerViewModel` so switching from `AUTO_CAT_DETECTION` to `MANUAL` stops `ClosedLoopNavigationCoordinator`, zeroes motors, clears `detectedCat` and `NavigationWaypoints`, and tapping the screen while in `AUTO_CAT_DETECTION` displays `"Auto (Cat) mode is active — switch to Manual mode to tap Point B on the screen."` in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/ControllerViewModel.kt`

**Checkpoint**: All 3 User Stories are complete and integrated

---

## Phase 6: Polish & Cross-Cutting Concerns

**Purpose**: Full unit test suite verification and debug APK build gate

- [ ] T015 Execute full JVM unit test suite (`.\gradlew.bat testDebugUnitTest`) and verify all unit test suites pass in `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/`
- [ ] T016 Assemble debug APK (`.\gradlew.bat assembleDebug`) and verify all acceptance criteria in `specs/003-cat-detection-auto-target/quickstart.md`

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1: `T001`–`T003`)**: No dependencies — starts immediately.
- **Foundational (Phase 2: `T004`–`T005`)**: Depends on Phase 1 completion — **BLOCKS** user stories.
- **User Story 1 (Phase 3: `T006`–`T009`, P1 🎯 MVP)**: Depends on Phase 2 completion.
- **User Story 2 (Phase 4: `T010`–`T012`, P2)**: Depends on Phase 2 completion; integrates with `ControllerViewModel` and `CameraFrameAnalyzer`.
- **User Story 3 (Phase 5: `T013`–`T014`, P3)**: `T013` (`CameraOverlayCanvas.kt`) can run in parallel with `T007` (`TelemetryHudPanel.kt`); `T014` completes `ControllerViewModel` transitions.
- **Polish (Phase 6: `T015`–`T016`)**: Depends on Phases 1–5 completion.

### Parallel Opportunities

- `T001` (`PointBTargetingMode.kt`) and `T002` (`DetectedCat.kt`) touch separate files and can run in parallel.
- `T006` (`ControllerViewModelCatAutoTargetTest.kt`), `T007` (`TelemetryHudPanel.kt`), `T011` (`CameraFrameAnalyzer.kt`), and `T013` (`CameraOverlayCanvas.kt`) touch separate files and can be implemented in parallel once `T001`–`T005` are complete.

---

## Parallel Example: User Story 1, 2 & 3 Components

```bash
# After completing Phase 1 & 2 (T001-T005), these tasks touch separate files and can run in parallel:
Task T006: "Write unit tests for mode switch and auto cat targeting in app/src/test/java/com/example/robotjcontrolerfixedcamera_as/ui/ControllerViewModelCatAutoTargetTest.kt"
Task T007: "Add Manual / Auto (Cat) mode switch to app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/TelemetryHudPanel.kt"
Task T011: "Add async 5 Hz cat detection path to app/src/main/java/com/example/robotjcontrolerfixedcamera_as/vision/CameraFrameAnalyzer.kt"
Task T013: "Render detected cat bounding box & label in app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/CameraOverlayCanvas.kt"
```

---

## Implementation Strategy

### MVP First (User Story 1)

1. Complete Phase 1 (`T001`–`T003`) and Phase 2 (`T004`–`T005`).
2. Complete Phase 3 (`T006`–`T009`), Phase 4 (`T010`–`T012`), and Phase 5 (`T013`–`T014`).
3. Validate with `.\gradlew.bat testDebugUnitTest` and `.\gradlew.bat assembleDebug` (`T015`–`T016`).
