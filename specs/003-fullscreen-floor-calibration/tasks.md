---

description: "Task list for Full-Screen Camera View for Floor Calibration"
---

# Tasks: Full-Screen Camera View for Floor Calibration

**Input**: Design documents from `/specs/003-fullscreen-floor-calibration/`

**Prerequisites**: `plan.md` (required), `spec.md` (required for user stories), `research.md`, `data-model.md`, `contracts/fullscreen-calibration-ui-contract.md`, `quickstart.md`

**Tests**: Unit tests included per Constitution Principle V (Verification-First & Hardware-Decoupled Testability).

**Organization**: Tasks are grouped by user story (`US1`, `US2`, `US3`) to enable independent implementation and testing of each story.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., `US1`, `US2`, `US3`)
- Include exact file paths in descriptions

---

## Phase 1: Setup (Shared Viewport Mapping Foundation)

**Purpose**: Extract pure, deterministic `FIT_CENTER` viewport coordinate projection helpers shared by canvas rendering and touch gesture handlers

- [ ] T001 Extract `CameraViewportMapper` (`imageToScreen` and `screenToImage` preserving aspect ratio via `scale = min(canvasW / frameW, canvasH / frameH)` and centering via `(offsetX, offsetY)` with outputs clamped to `[0..frameWidthPx, 0..frameHeightPx]`) in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/CameraOverlayCanvas.kt`

---

## Phase 2: Foundational (Recalibration State & Safety Guarantees)

**Purpose**: Verify and enforce `ControllerViewModel` recalibration state transitions, immediate motor halt (`PWM = [0, 0]`), handle updates, reset, cancel, and convexity validation before UI layout changes

**⚠️ CRITICAL**: Must be complete before user story implementation begins

- [ ] T002 [P] Write unit tests for `ControllerViewModel` recalibration entry/exit, motor stop (`PWM = [0, 0]`) when entering recalibration from `NAVIGATING` or `TRACKING_LOST`, handle dragging (`editingCornersPx` size 4 in upright camera frame pixels `([0..frameWidthPx], [0..frameHeightPx])`), `"Reset"`, `"Cancel"`, and `"Confirm Quad"` validation (`HomographyMath.isStrictlyConvexQuad(corners)` and minimum polygon area `>= 1000.0 px²`) in `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/ui/ControllerViewModelRecalibrateTest.kt`
- [ ] T003 Verify and refine `handleToggleRecalibrate`, `handleUpdateCalibrationHandle`, `handleConfirmCalibration`, and `handleResetCalibration` so entering recalibration halts active navigation and commands zero motor output (`FR-008`), invalid quads keep `isRecalibrating = true` with a validation error in `alertMessage` (`FR-007`), and valid quads persist via `CalibrationRepository` and exit recalibration (`isRecalibrating = false`) (`FR-006`) in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/ControllerViewModel.kt`

**Checkpoint**: Recalibration state flows and safety guards verified — UI story implementation can now proceed

---

## Phase 3: User Story 1 - Full-Screen Camera View During Floor Recalibration (Priority: P1) 🎯 MVP

**Goal**: When the operator taps `"Recalibrate Floor"`, hide the lower `TelemetryHudPanel` and expand the live overhead camera feed and `CameraOverlayCanvas` (with the calibration rectangle and 4 draggable corner handles) to fill 100% of the screen, while fixing normal-mode HUD button alignment.

**Independent Test**: Launch the app, verify `"Recalibrate Floor"` and `"Connect BLE"` are cleanly aligned in normal mode, tap `"Recalibrate Floor"`, and verify that the lower control panel disappears, the live camera view expands to fill the entire screen, and all 4 corner handles (`P0..P3`) can be dragged across the full-screen camera view.

### Implementation for User Story 1

- [ ] T004 [US1] Update `ControllerScreen` to conditionally hide `TelemetryHudPanel` when `telemetry.isRecalibrating == true` so the upper camera `Box(Modifier.weight(1f).fillMaxWidth())` hosting `PreviewView` and `CameraOverlayCanvas` expands to 100% of the screen height in a single Compose pass without rebinding CameraX in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/ControllerScreen.kt`
- [ ] T005 [P] [US1] Remove the inline `if (telemetry.isRecalibrating)` `"Confirm Quad"` / `"Reset"` button branch from `TelemetryHudPanel` so the normal-mode control row only renders `"Recalibrate Floor"` alongside `"Connect BLE"` / `"Cancel..."` / `"Disconnect"` without crowding or misalignment (`FR-004`), and extract `EmergencyStopModal` so the E-Stop lock dialog remains prioritized in all states in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/TelemetryHudPanel.kt`

**Checkpoint**: User Story 1 (MVP) is complete — tapping `"Recalibrate Floor"` expands the camera and draggable quad to full screen

---

## Phase 4: User Story 2 - Completing or Resetting Calibration and Returning to Normal View (Priority: P2)

**Goal**: Display compact, properly aligned floating controls (`"Reset"`, `"Cancel"`, `"Confirm Quad"`) and status/validation feedback over the bottom of the full-screen camera view during recalibration, and restore the normal split-screen layout upon confirmation or cancellation.

**Independent Test**: Enter `"Recalibrate Floor"`, verify `"Reset"`, `"Cancel"`, and `"Confirm Quad"` appear in a clean floating bottom bar over the full-screen camera view, tap `"Reset"` to verify default corner restoration, test an invalid bowtie quad to verify the warning message stays in full-screen mode, and tap `"Confirm Quad"` on a valid quad to verify the app saves calibration and restores the bottom `TelemetryHudPanel`.

### Implementation for User Story 2

- [ ] T006 [US2] Implement the floating `CalibrationOverlayBar` composable (semi-transparent dark rounded card at `Alignment.BottomCenter` displaying `telemetry.alertMessage` status/validation feedback and evenly aligned `"Reset"`, `"Cancel"`, and `"Confirm Quad"` buttons) inside the full-screen camera `Box` when `telemetry.isRecalibrating == true` in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/ControllerScreen.kt`

**Checkpoint**: User Stories 1 and 2 are complete — full-screen calibration can be adjusted, reset, cancelled, and confirmed end-to-end

---

## Phase 5: User Story 3 - Consistent Boundary Alignment Across Full-Screen and Normal Views (Priority: P3)

**Goal**: Ensure the 4 corner points set on physical floor landmarks in the full-screen camera viewport correspond to the exact same physical floor locations when viewed in the normal split-screen camera viewport (`zero coordinate drift`).

**Independent Test**: Run `CameraViewportMapperTest` via `.\gradlew.bat testDebugUnitTest` and verify on device that aligning `P0..P3` onto 4 physical floor markers in full-screen mode and tapping `"Confirm Quad"` keeps the locked cyan quad corners aligned on those exact same 4 physical markers in normal split-screen mode.

### Tests for User Story 3 ⚠️

> **NOTE: Write these tests FIRST, ensure they verify round-trip and cross-viewport invariants**

- [ ] T007 [P] [US3] Write unit tests for `CameraViewportMapper` verifying `screenToImage(imageToScreen(pt)) == pt` exact round-trip inversion, aspect-ratio-preserving `scale = min(canvasW / frameW, canvasH / frameH)` centering, and zero image-coordinate drift between split-screen and full-screen viewport sizes in `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/ui/CameraViewportMapperTest.kt`

### Implementation for User Story 3

- [ ] T008 [US3] Update `CameraOverlayCanvas` so both `DrawScope` rendering and `pointerInput(isRecalibrating)` drag/tap gesture handlers use `CameraViewportMapper` and identical authoritative source frame dimensions (`srcW`, `srcH`) in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/CameraOverlayCanvas.kt`

**Checkpoint**: All 3 User Stories are complete and independently verified

---

## Phase 6: Polish & Cross-Cutting Concerns

**Purpose**: Full JVM unit test verification and debug APK build validation

- [ ] T009 Execute the full JVM unit test suite (`.\gradlew.bat testDebugUnitTest`) and verify 100% pass rate across all test suites in `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/`
- [ ] T010 Assemble the debug APK (`.\gradlew.bat assembleDebug`) and validate all acceptance criteria in `specs/003-fullscreen-floor-calibration/quickstart.md`

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1: `T001`)**: No dependencies — starts immediately.
- **Foundational (Phase 2: `T002`–`T003`)**: Depends on Phase 1 completion — **BLOCKS** user stories.
- **User Story 1 (Phase 3: `T004`–`T005`, P1 🎯 MVP)**: Depends on Phase 2 completion. `T004` (`ControllerScreen.kt`) and `T005` (`TelemetryHudPanel.kt`) can run in parallel.
- **User Story 2 (Phase 4: `T006`, P2)**: Depends on `T004` (`ControllerScreen.kt`).
- **User Story 3 (Phase 5: `T007`–`T008`, P3)**: Depends on `T001` (`CameraViewportMapper`); can run in parallel with Phase 3 and Phase 4 because it touches `CameraOverlayCanvas.kt` and `CameraViewportMapperTest.kt`.
- **Polish (Phase 6: `T009`–`T010`)**: Depends on Phases 1–5 completion.

### User Story Dependencies

- **User Story 1 (P1)**: Independent after Foundational Phase 2.
- **User Story 2 (P2)**: Integrates floating action buttons into the full-screen camera container introduced in `US1`.
- **User Story 3 (P3)**: Independent after Setup Phase 1 (`T001`).

### Parallel Opportunities

- `T002` (`ControllerViewModelRecalibrateTest.kt`) and `T007` (`CameraViewportMapperTest.kt`) touch separate test files and can be developed in parallel.
- `T004` (`ControllerScreen.kt`), `T005` (`TelemetryHudPanel.kt`), and `T008` (`CameraOverlayCanvas.kt`) modify separate UI files and can be executed in parallel once `T001` is complete.

---

## Parallel Example: UI & Viewport Tasks

```bash
# After T001-T003 complete, these tasks operate on separate files in parallel:
Task T005: "Simplify TelemetryHudPanel header row and extract EmergencyStopModal in app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/TelemetryHudPanel.kt"
Task T007: "Write unit tests for CameraViewportMapper in app/src/test/java/com/example/robotjcontrolerfixedcamera_as/ui/CameraViewportMapperTest.kt"
Task T008: "Unify DrawScope and pointerInput coordinate mapping via CameraViewportMapper in app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/CameraOverlayCanvas.kt"
```

---

## Implementation Strategy

### MVP First (User Story 1 + User Story 2)

1. Complete Phase 1 (`T001`) and Phase 2 (`T002`–`T003`).
2. Complete Phase 3 (`T004`–`T005`) to expand the camera view to full screen when `"Recalibrate Floor"` is tapped and clean up the normal-mode HUD row.
3. Complete Phase 4 (`T006`) to provide the floating `"Reset"`, `"Cancel"`, and `"Confirm Quad"` controls in full-screen mode.
4. Complete Phase 5 (`T007`–`T008`) to lock in zero-drift viewport coordinate mapping and unit tests.
5. Validate with `.\gradlew.bat testDebugUnitTest` and `.\gradlew.bat assembleDebug` (`T009`–`T010`).
