---

description: "Task list for Direct Tap-to-Drive Navigation After BLE Connection"
---

# Tasks: Direct Tap-to-Drive Navigation After BLE Connection

**Input**: Design documents from `/specs/002-single-destination-waypoint/`

**Prerequisites**: `plan.md` (required), `spec.md` (required for user stories), `research.md`, `data-model.md`, `contracts/tap-to-drive-ui-contract.md`, `quickstart.md`

**Tests**: Unit tests included per Constitution Principle V (Verification-First & Hardware-Decoupled Testability).

**Organization**: Tasks are grouped by user story (`US1`, `US2`, `US3`) to enable independent implementation and testing of each story.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., `US1`, `US2`, `US3`)
- Include exact file paths in descriptions

---

## Phase 1: Setup (Intent Simplification)

**Purpose**: Remove obsolete multi-step waypoint mode enums and button intents from the UI contract

- [X] T001 Remove `WaypointSelectionMode` (`NONE`, `POINT_A`, `POINT_B`) and obsolete navigation button intents (`SetWaypointModeSelected`, `StartNavigationClicked`, `PauseNavigationClicked`, `ResetNavigationClicked`) in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/ControllerIntent.kt`

---

## Phase 2: Foundational (State Machine Tap-to-Drive Support)

**Purpose**: Ensure `SystemStateMachine` supports immediate `READY_CALIBRATED` readiness upon BLE connection and direct tap-to-drive transitions into `NAVIGATING` from `READY_CALIBRATED`, `IDLE_UNSET`, `ARRIVED`, and `NAVIGATING`

**⚠️ CRITICAL**: Must be complete before user story implementation begins

- [X] T002 [P] Update state machine unit tests to verify direct tap-to-drive transitions into `NAVIGATING` (including retargeting from `ARRIVED` and `NAVIGATING`) in `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/control/SystemStateMachineTest.kt`
- [X] T003 Update `SystemStateMachine.onStartNavigationRequested` to allow direct transitions into `NAVIGATING` from `READY_CALIBRATED`, `IDLE_UNSET`, `ARRIVED`, and `NAVIGATING` when `isHomographyValid`, `areWaypointsInBounds`, and `isPoseVisible` are true in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/domain/state/SystemStateMachine.kt`

**Checkpoint**: State machine ready for direct tap-to-drive workflow

---

## Phase 3: User Story 1 - Direct Tap-to-Drive After Connecting BLE (Priority: P1) 🎯 MVP

**Goal**: Remove `"Set Point A"`, `"Set Point B"`, `"RESET"`, and `"START NAV"` buttons; treat the session as active once `"Connect BLE"` succeeds; and make any valid floor tap on the camera screen immediately set **Point B**, imply **Point A** from the robot's standing position, and drive the robot to **Point B**.

**Independent Test**: Run `ControllerViewModelTapToDriveTest` via `.\gradlew.bat testDebugUnitTest`; launch the app, verify the 4 waypoint/navigation buttons are removed, connect BLE, and tap inside the calibrated floor quad to immediately drive the robot to **Point B**.

### Tests for User Story 1 ⚠️

> **NOTE: Write these tests FIRST, ensure they FAIL before implementation**

- [X] T004 [P] [US1] Write unit tests for session activation on `"Connect BLE"`, implied `pointAMeters` snapshot from `RobotPose.positionMeters`, immediate `NAVIGATING` start on valid `ScreenTappedForWaypoint`, and mid-transit/post-arrival retargeting in `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/ui/ControllerViewModelTapToDriveTest.kt`

### Implementation for User Story 1

- [X] T005 [P] [US1] Remove `"Set Point A"`, `"Set Point B"`, `"START NAV"` / `"PAUSE"`, and `"RESET"` toolbar buttons from `TelemetryHudPanel` while preserving `"EMERGENCY STOP"`, `"Connect BLE"` / `"Disconnect"`, `"Recalibrate Floor"`, telemetry readouts, and manual drive sliders in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/TelemetryHudPanel.kt`
- [X] T006 [US1] Update `ControllerViewModel` to remove `waypointSelectionMode`, enter active session (`READY_CALIBRATED`) upon `"Connect BLE"` connection, and process valid `ScreenTappedForWaypoint` taps by setting implied `pointAMeters = currentPose.positionMeters` and `pointBMeters = projectedMeters` (`toleranceRadiusMeters = 0.10`) and immediately starting `ClosedLoopNavigationCoordinator` in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/ControllerViewModel.kt`
- [X] T007 [US1] Update `ControllerScreen` to remove `waypointSelectionMode` state collection and pass simplified parameters to `CameraOverlayCanvas` and `TelemetryHudPanel` in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/ControllerScreen.kt`

**Checkpoint**: User Story 1 (MVP) is complete and independently testable

---

## Phase 4: User Story 2 - Clear Feedback When Screen Tap Cannot Set Destination (Priority: P2)

**Goal**: Reject screen taps and display specific, human-readable diagnostic messages whenever BLE is not connected, the robot's ArUco marker is not found in the camera view, the robot is outside the calibrated floor area, or the tapped destination is outside the calibrated floor area.

**Independent Test**: Run `ControllerViewModelTapToDriveTest` via `.\gradlew.bat testDebugUnitTest` to verify all 4 rejection conditions (`REJECTED_NOT_CONNECTED`, `REJECTED_ROBOT_NOT_FOUND`, `REJECTED_ROBOT_OUT_OF_BOUNDS`, `REJECTED_TAP_OUT_OF_BOUNDS`) leave motors at `[0, 0]` and populate descriptive `alertMessage` text.

### Tests for User Story 2 ⚠️

- [X] T008 [P] [US2] Add unit tests in `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/ui/ControllerViewModelTapToDriveTest.kt` verifying tap rejection and diagnostic `alertMessage` strings when (1) BLE is disconnected, (2) robot marker is not found (`detectedMarker == null` or `robotPose == null`), (3) robot is out of bounds (`!robotPose.isWithinBounds` where `normalizedPosition` $\notin [0.0, 1.0]^2$), and (4) tapped destination projects outside `[0.0..floorWidthMeters, 0.0..floorHeightMeters]`

### Implementation for User Story 2

- [X] T009 [US2] Implement the ordered 4-stage tap validation pipeline (`REJECTED_NOT_CONNECTED`, `REJECTED_EMERGENCY_STOP`, `REJECTED_ROBOT_NOT_FOUND`, `REJECTED_ROBOT_OUT_OF_BOUNDS`, `REJECTED_TAP_OUT_OF_BOUNDS`) and user-facing `alertMessage` feedback in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/ControllerViewModel.kt`

**Checkpoint**: User Stories 1 and 2 are complete and independently verified

---

## Phase 5: User Story 3 - Visual Trajectory Feedback & Coexistence with Calibration and Safety Controls (Priority: P3)

**Goal**: Make single-tap Point B selection always active on `CameraOverlayCanvas` when `isRecalibrating == false` while keeping 4-corner handle drag gestures exclusive when `isRecalibrating == true`, render the Point B reticle and implied path lines cleanly, and ensure `"Recalibrate Floor"` and `"EMERGENCY STOP"` safely halt and clear active tap-to-drive navigation.

**Independent Test**: Verify on device and via unit tests that tapping the overlay when `isRecalibrating == false` dispatches `ScreenTappedForWaypoint`, toggling `"Recalibrate Floor"` halts active navigation and switches to corner-drag mode without triggering Point B taps, and `"EMERGENCY STOP"` immediately halts and clears waypoints.

### Implementation for User Story 3

- [X] T010 [P] [US3] Update `CameraOverlayCanvas` to attach `detectTapGestures` unconditionally whenever `isRecalibrating == false` (removing `waypointSelectionMode` checks), retain exclusive `detectDragGestures` for `P0..P3` when `isRecalibrating == true`, and render the Point B target reticle (`toleranceRadiusMeters = 0.10`), implied `A -> B` dashed reference line, and live `Robot -> B` vector in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/CameraOverlayCanvas.kt`
- [X] T011 [US3] Update `handleToggleRecalibrate`, `handleEmergencyStop`, and `handleDisconnectBle` in `ControllerViewModel` to clear active `NavigationWaypoints` and halt `ClosedLoopNavigationCoordinator` when entering calibration, triggering E-Stop, or disconnecting in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/ControllerViewModel.kt`

**Checkpoint**: All 3 User Stories are complete and integrated

---

## Phase 6: Polish & Cross-Cutting Concerns

**Purpose**: Full unit test suite verification and debug APK build gate

- [X] T012 Execute full JVM unit test suite (`.\gradlew.bat testDebugUnitTest`) and verify all unit test suites pass in `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/`
- [X] T013 Assemble debug APK (`.\gradlew.bat assembleDebug`) and verify all acceptance criteria in `specs/002-single-destination-waypoint/quickstart.md`

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1: `T001`)**: No dependencies — starts immediately.
- **Foundational (Phase 2: `T002`–`T003`)**: Depends on Phase 1 completion — **BLOCKS** all user stories.
- **User Story 1 (Phase 3: `T004`–`T007`, P1 🎯 MVP)**: Depends on Phase 2 completion.
- **User Story 2 (Phase 4: `T008`–`T009`, P2)**: Depends on Phase 2 completion; integrates directly into `ControllerViewModel.handleScreenTappedForWaypoint` alongside `US1`.
- **User Story 3 (Phase 5: `T010`–`T011`, P3)**: `T010` (`CameraOverlayCanvas.kt`) can run in parallel with `T005` (`TelemetryHudPanel.kt`); `T011` completes `ControllerViewModel` cleanup.
- **Polish (Phase 6: `T012`–`T013`)**: Depends on Phases 1–5 completion.

### Parallel Opportunities

- `T004` (`ControllerViewModelTapToDriveTest.kt`), `T005` (`TelemetryHudPanel.kt`), and `T010` (`CameraOverlayCanvas.kt`) touch separate files and can be implemented in parallel once Phase 1–2 (`T001`–`T003`) are complete.

---

## Parallel Example: User Story 1 & UI Components

```bash
# After completing T001-T003, these tasks touch completely separate files and can run in parallel:
Task T004: "Write unit tests for tap-to-drive in app/src/test/java/com/example/robotjcontrolerfixedcamera_as/ui/ControllerViewModelTapToDriveTest.kt"
Task T005: "Remove Set Point A / Set Point B / START NAV / RESET buttons in app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/TelemetryHudPanel.kt"
Task T010: "Enable always-on tap gestures when not recalibrating in app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/CameraOverlayCanvas.kt"
```

---

## Implementation Strategy

### MVP First (User Story 1)

1. Complete Phase 1 (`T001`) and Phase 2 (`T002`–`T003`).
2. Complete Phase 3 (`T004`–`T007`) and Phase 4 (`T008`–`T009`) together in `ControllerViewModel` and `TelemetryHudPanel`.
3. Complete Phase 5 (`T010`–`T011`) in `CameraOverlayCanvas` and `ControllerViewModel`.
4. Validate with `.\gradlew.bat testDebugUnitTest` and `.\gradlew.bat assembleDebug` (`T012`–`T013`).
