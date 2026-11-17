---

description: "Task list for Maximum Volume Repellent Sound Playback Across Both Manual and Auto Modes"
---

# Tasks: Maximum Volume Repellent Sound Playback Across Both Manual and Auto Modes

**Input**: Design documents from `/specs/007-max-volume-all-mode-alert/`

**Prerequisites**: `plan.md` (required), `spec.md` (required for user stories), `research.md`, `data-model.md`, `contracts/max-volume-all-mode-alert-contract.md`, `quickstart.md`

**Tests**: Unit tests included per Constitution Principle V (Verification-First & Hardware-Decoupled Testability).

**Organization**: Tasks are grouped by user story (`US1`, `US2`, `US3`) to enable independent implementation and testing of each story.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., `US1`, `US2`, `US3`)
- Include exact file paths in descriptions

---

## Phase 1: Setup (Bundled Sound Asset Verification)

**Purpose**: Confirm all bundled `.mp3` repellent sound tracks are present in `app/src/main/assets/repellent_sounds/`

- [X] T001 Verify bundled `.mp3` repellent sound files (`fireworks-close-1.mp3`, `vacuum-cleaner-1.mp3`, `vacuum-cleaner-2.mp3`) are present in `app/src/main/assets/repellent_sounds/`

---

## Phase 2: Foundational (100% Volume Audio Contract & Always-On Vision Cat Detection)

**Purpose**: Extend `RepellentSoundPlayer` with explicit `setVolumeToMax()` 100% volume enforcement and enable `CameraFrameAnalyzer` cat detection by default so all user stories can build on it

**⚠️ CRITICAL**: Must be complete before user story implementation begins

- [X] T002 [P] Extend `RepellentSoundPlayer` interface and `NoOpRepellentSoundPlayer` with `fun setVolumeToMax()` in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/audio/RepellentSoundPlayer.kt`
- [X] T003 [P] Enable `isCatDetectionEnabled: Boolean = true` by default in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/vision/CameraFrameAnalyzer.kt`

**Checkpoint**: Foundational audio contract and vision analyzer ready

---

## Phase 3: User Story 1 - Automatic 100% Volume Boost Upon Cat Detection (Priority: P1) 🎯 MVP

**Goal**: Ensure that whenever a cat is detected in the camera view (and before starting or chaining each randomly selected `.mp3` track), the system unmutes and sets both the device `AudioManager.STREAM_MUSIC` volume and the `MediaPlayer` track gain to `100%` maximum volume (`FR-001`, `SC-001`).

**Independent Test**: Run `ControllerViewModelRepellentSoundTest` via `.\gradlew.bat testDebugUnitTest --no-daemon` to verify `setVolumeToMax()` is invoked on every cat sighting and random `.mp3` track playback; on device, turn media volume down low or mute, trigger cat detection, and verify device media volume immediately jumps to `100%` while a random `.mp3` plays at full loudness.

### Tests for User Story 1 ⚠️

> **NOTE: Write these tests FIRST, ensure they FAIL before implementation**

- [X] T004 [P] [US1] Add unit tests in `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/ui/ControllerViewModelRepellentSoundTest.kt` verifying `RepellentSoundPlayer.setVolumeToMax()` is invoked (`volumePercent == 100`) upon every cat sighting and across consecutive random `.mp3` track completions

### Implementation for User Story 1

- [X] T005 [P] [US1] Implement `setVolumeToMax()` in `AndroidRepellentSoundPlayer` to unmute `AudioManager.STREAM_MUSIC` (`AudioManager.ADJUST_UNMUTE`), unconditionally set `AudioManager.STREAM_MUSIC` volume to `getStreamMaxVolume(AudioManager.STREAM_MUSIC)` (100%), request transient audio focus, and set `MediaPlayer` volume to `(1.0f, 1.0f)` on every `playTrack` call in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/audio/AndroidRepellentSoundPlayer.kt`
- [X] T006 [US1] Update `onCatSightingForRepellentAudio()` and `startNextRandomRepellentTrack()` in `ControllerViewModel` to call `repellentSoundPlayer.setVolumeToMax()` on every cat sighting and track start in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/ControllerViewModel.kt`

**Checkpoint**: User Story 1 (100% volume enforcement on cat detection) is complete and independently testable

---

## Phase 4: User Story 2 - Cat Detection Alert Sound Plays in Both Manual Mode and Auto Mode (Priority: P1)

**Goal**: Run cat detection and play randomly selected repellent `.mp3` tracks at `100%` volume (with 15-second holdover) in **both `MANUAL` Mode and `AUTO_CAT_DETECTION` Mode**, while ensuring that in `MANUAL` Mode the robot **never** moves automatically toward the cat and moves **only** when the user manually taps inside the calibrated floor area (`FR-002`, `FR-003`, `FR-004`, `FR-006`, `FR-008`, `SC-002`, `SC-004`).

**Independent Test**: Run `ControllerViewModelRepellentSoundTest` and `ControllerViewModelCatAutoTargetTest` via `.\gradlew.bat testDebugUnitTest --no-daemon` to verify that in `MANUAL` mode, cat detection plays random `.mp3` tracks at 100% volume without setting `Point B` or starting robot navigation, manual screen taps inside the calibrated quad still drive the robot to the tapped point, and switching between `MANUAL` and `AUTO_CAT_DETECTION` modes does not stop active repellent audio.

### Tests for User Story 2 ⚠️

- [X] T007 [P] [US2] Update and expand unit tests in `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/ui/ControllerViewModelRepellentSoundTest.kt` to verify that detecting a cat in `PointBTargetingMode.MANUAL` immediately sets volume to 100% and plays a random `.mp3` track (with continuous track chaining and 15-second holdover), and that switching between `MANUAL` and `AUTO_CAT_DETECTION` modes does NOT stop active repellent sound playback (while `EmergencyStopClicked`, `ToggleRecalibrateClicked`, and `onActivityPaused()` still stop playback immediately)
- [X] T008 [P] [US2] Update unit tests in `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/ui/ControllerViewModelCatAutoTargetTest.kt` to verify that in `PointBTargetingMode.MANUAL`, detecting a cat triggers repellent sound playback and updates `detectedCat` telemetry without setting `Point B` or moving the robot, while user screen taps inside the calibrated floor quad (`ScreenTappedForWaypoint`) exclusively set `Point B` and drive the robot

### Implementation for User Story 2

- [X] T009 [P] [US2] Update `LaunchedEffect` in `ControllerScreen` to set `frameAnalyzer.isCatDetectionEnabled = !telemetry.isRecalibrating` so cat detection runs in both `MANUAL` and `AUTO_CAT_DETECTION` modes in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/ControllerScreen.kt`
- [X] T010 [US2] Update `onCatDetectionProcessed`, `onRepellentTrackCompleted`, `handleTargetingModeChanged`, and `handleConnectBle` in `ControllerViewModel` so that: (a) cat detection triggers 100%-volume random `.mp3` playback and 15-second holdover in both `MANUAL` and `AUTO_CAT_DETECTION` modes; (b) in `MANUAL` mode, cat detection updates `detectedCat` but never sets `Point B` or starts robot movement; and (c) switching between `MANUAL` and `AUTO_CAT_DETECTION` modes preserves active repellent sound playback while stopping autonomous cat-pursuit navigation when entering `MANUAL` mode in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/ControllerViewModel.kt`
- [X] T011 [P] [US2] Update `CameraOverlayCanvas` to render the detected cat bounding box, ground contact anchor, and `"CAT"` label whenever `detectedCat != null && !isRecalibrating` across both `MANUAL` and `AUTO_CAT_DETECTION` modes in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/CameraOverlayCanvas.kt`
- [X] T012 [P] [US2] Update `TelemetryHudPanel` to display the active repellent sound status (`🔊 <activeRepellentTrack>` and `(15s holdover)`) and detected cat status in both `MANUAL` and `AUTO_CAT_DETECTION` modes in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/TelemetryHudPanel.kt`

**Checkpoint**: User Stories 1 and 2 are complete — both Manual and Auto modes play 100%-volume random `.mp3` alerts on cat detection, and Manual mode moves the robot strictly via user taps inside the calibrated area

---

## Phase 5: User Story 3 - Coordinated Auto-Mode Robot Pursuit and Alert Sound Playback (Priority: P2)

**Goal**: Verify and ensure that when `PointBTargetingMode.AUTO_CAT_DETECTION` is active and a cat is detected inside the calibrated floor area (with BLE connected and robot in bounds), the app simultaneously sets volume to `100%`, plays a randomly selected `.mp3` alert track, sets `Point B` to the cat's floor position, and drives the robot toward the cat (`FR-005`, `SC-003`).

**Independent Test**: Run `ControllerViewModelCatAutoTargetTest` and `ControllerViewModelRepellentSoundTest` via `.\gradlew.bat testDebugUnitTest --no-daemon` to verify that in `AUTO_CAT_DETECTION` mode, an in-bounds cat detection simultaneously activates `isRepellentSoundPlaying == true` at 100% volume and transitions the robot to `SystemState.NAVIGATING` toward the cat's floor coordinates.

### Tests for User Story 3 ⚠️

- [X] T013 [P] [US3] Add a combined test in `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/ui/ControllerViewModelCatAutoTargetTest.kt` verifying that in `AUTO_CAT_DETECTION` mode, detecting a cat inside the calibrated floor area simultaneously enforces 100% volume, plays a random `.mp3` track (`isRepellentSoundPlaying == true`), sets `Point B` to the cat's floor coordinates, and starts robot navigation (`SystemState.NAVIGATING`), while switching back to `MANUAL` mode halts robot pursuit (`SystemState.READY_CALIBRATED`, `pointBMeters == null`) without stopping the repellent alert sound

**Checkpoint**: All 3 User Stories are complete and verified

---

## Phase 6: Polish & Cross-Cutting Concerns

**Purpose**: Full JVM unit test suite execution and debug APK build verification

- [X] T014 Execute full JVM unit test suite (`.\gradlew.bat testDebugUnitTest --no-daemon`) and verify all tests pass in `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/`
- [X] T015 Assemble debug APK (`.\gradlew.bat assembleDebug --no-daemon`) to verify clean compilation and packaging per `specs/007-max-volume-all-mode-alert/quickstart.md`

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1: `T001`)**: No dependencies — starts immediately.
- **Foundational (Phase 2: `T002`–`T003`)**: Depends on Phase 1 — **BLOCKS** user stories.
- **User Story 1 (Phase 3: `T004`–`T006`, P1 🎯 MVP)**: Depends on Phase 2 completion.
- **User Story 2 (Phase 4: `T007`–`T012`, P1)**: Depends on Phase 2 and `T006` (`ControllerViewModel.kt`). `T009` (`ControllerScreen.kt`), `T011` (`CameraOverlayCanvas.kt`), and `T012` (`TelemetryHudPanel.kt`) touch separate UI files and can run in parallel.
- **User Story 3 (Phase 5: `T013`, P2)**: Depends on Phase 4 (`T010`).
- **Polish (Phase 6: `T014`–`T015`)**: Depends on Phases 1–5 completion.

### Parallel Opportunities

- **Foundational Phase**: `T002` (`RepellentSoundPlayer.kt`) and `T003` (`CameraFrameAnalyzer.kt`) modify independent files and can run in parallel.
- **User Story 1**: `T004` (`ControllerViewModelRepellentSoundTest.kt`) and `T005` (`AndroidRepellentSoundPlayer.kt`) modify independent files and can run in parallel.
- **User Story 2**: `T007` (`ControllerViewModelRepellentSoundTest.kt`), `T008` (`ControllerViewModelCatAutoTargetTest.kt`), `T009` (`ControllerScreen.kt`), `T011` (`CameraOverlayCanvas.kt`), and `T012` (`TelemetryHudPanel.kt`) modify separate files and can be executed in parallel alongside `T010` (`ControllerViewModel.kt`).

---

## Parallel Example: User Story 2

```bash
# Update UI components in parallel across separate files:
Task T009: "Enable cat detection in both Manual and Auto modes in app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/ControllerScreen.kt"
Task T011: "Render cat bounding box in both Manual and Auto modes in app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/CameraOverlayCanvas.kt"
Task T012: "Display active repellent sound track in both Manual and Auto modes in app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/TelemetryHudPanel.kt"
```

---

## Implementation Strategy

### MVP First (User Story 1 + User Story 2)

1. Complete Phase 1 (`T001`) and Phase 2 (`T002`–`T003`).
2. Complete Phase 3 (`T004`–`T006`) for 100% volume enforcement on cat detection.
3. Complete Phase 4 (`T007`–`T012`) and Phase 5 (`T013`) for all-mode cat alert playback + mode-gated robot movement.
4. Run full unit test suite and assemble the debug APK (`T014`–`T015`).
