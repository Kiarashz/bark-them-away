---

description: "Task list for Cat-Triggered Random Repellent Sound Playback with 15-Second Holdover"
---

# Tasks: Cat-Triggered Random Repellent Sound Playback with 15-Second Holdover

**Input**: Design documents from `/specs/005-cat-repellent-sound-playback/`

**Prerequisites**: `plan.md` (required), `spec.md` (required for user stories), `research.md`, `data-model.md`, `contracts/repellent-sound-contract.md`, `quickstart.md`

**Tests**: Unit tests included per Constitution Principle V (Verification-First & Hardware-Decoupled Testability).

**Organization**: Tasks are grouped by user story (`US1`, `US2`, `US3`) to enable independent implementation and testing of each story.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., `US1`, `US2`, `US3`)
- Include exact file paths in descriptions

---

## Phase 1: Setup (Bundled Sound Assets & Telemetry Extensions)

**Purpose**: Package `vacuum-cleaner-1.mp3` and `vacuum-cleaner-2.mp3` into `app/src/main/assets/repellent_sounds/` and extend `TelemetrySnapshot` with repellent sound state

- [X] T001 [P] Copy `vacuum-cleaner-1.mp3` and `vacuum-cleaner-2.mp3` from `~/Downloads` into `app/src/main/assets/repellent_sounds/vacuum-cleaner-1.mp3` and `app/src/main/assets/repellent_sounds/vacuum-cleaner-2.mp3`
- [X] T002 [P] Extend `TelemetrySnapshot` with `isRepellentSoundPlaying: Boolean = false` and `activeRepellentTrack: String? = null` in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/domain/model/TelemetrySnapshot.kt`

---

## Phase 2: Foundational (Audio Subsystem Contract & Android MediaPlayer Engine)

**Purpose**: Create the hardware-decoupled `RepellentSoundPlayer` interface and `AndroidRepellentSoundPlayer` implementation

**⚠️ CRITICAL**: Must be complete before user story implementation begins

- [X] T003 [P] Create `RepellentSoundPlayer` interface (`availableTracks(): List<String>`, `playTrack(trackName: String, onTrackCompleted: () -> Unit = {}): Boolean`, `stop()`, `release()`) and `NoOpRepellentSoundPlayer` default implementation in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/audio/RepellentSoundPlayer.kt`
- [X] T004 Implement `AndroidRepellentSoundPlayer` dynamically discovering all `.mp3` files in `assets/repellent_sounds/` via `AssetManager.list("repellent_sounds")`, boosting `AudioManager.STREAM_MUSIC` volume to maximum, playing tracks at `1.0f` volume via `MediaPlayer`, invoking `onTrackCompleted` on natural completion, and releasing `MediaPlayer`/`AssetFileDescriptor` resources in `try-finally` blocks in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/audio/AndroidRepellentSoundPlayer.kt`

**Checkpoint**: Bundled `.mp3` assets and `RepellentSoundPlayer` audio engine ready

---

## Phase 3: User Story 1 - Immediate Loud Random Repellent Sound Playback Upon Cat Detection (Priority: P1) 🎯 MVP

**Goal**: Whenever a cat is detected in `AUTO_CAT_DETECTION` mode, immediately select and play a random `.mp3` file from the bundled repellent sound pool at full volume—operating both alongside robot movement and independently when BLE is disconnected or the robot is stationary—and continuously chain to another random track whenever a track finishes while active.

**Independent Test**: Run `ControllerViewModelRepellentSoundTest` via `.\gradlew.bat testDebugUnitTest --no-daemon`; launch the app, switch to **Auto (Cat) Mode** (even with BLE disconnected), present a cat to the camera, and verify a random vacuum cleaner sound track starts playing loudly and chains to another random track on completion.

### Tests for User Story 1 ⚠️

> **NOTE: Write these tests FIRST, ensure they FAIL before implementation**

- [X] T005 [P] [US1] Write unit tests in `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/ui/ControllerViewModelRepellentSoundTest.kt` verifying that in `AUTO_CAT_DETECTION` mode, detecting a cat immediately picks a random track from `RepellentSoundPlayer.availableTracks()` and starts playback (`isRepellentSoundPlaying == true`, `activeRepellentTrack != null`), works even when BLE is disconnected or the robot marker is missing, and immediately starts another random track when `onTrackCompleted` fires while active

### Implementation for User Story 1

- [X] T006 [US1] Inject `repellentSoundPlayer: RepellentSoundPlayer = NoOpRepellentSoundPlayer` and `random: kotlin.random.Random = kotlin.random.Random.Default` into `ControllerViewModel` and trigger immediate random track playback and track-completion chaining whenever `onCatDetectionProcessed(detectedCat != null)` is called in `AUTO_CAT_DETECTION` mode (even when BLE is disconnected or robot is not visible) in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/ControllerViewModel.kt`
- [X] T007 [US1] Instantiate `AndroidRepellentSoundPlayer(applicationContext)` and pass it to `ControllerViewModel` in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/MainActivity.kt`

**Checkpoint**: User Story 1 (MVP) is complete and independently testable

---

## Phase 4: User Story 2 - Continuous Playback With 15-Second Post-Detection Holdover After Cat Leaves Sight (Priority: P2)

**Goal**: Keep playing repellent sounds continuously while a cat is in sight and for an additional **15 seconds** (`REPELLENT_HOLDOVER_MS = 15_000L`) after the last time a cat was detected; reset the 15-second holdover countdown if a cat is detected again before the 15 seconds expire; and automatically stop playback once a full 15 seconds have elapsed since the last cat sighting.

**Independent Test**: Run `ControllerViewModelRepellentSoundTest` via `.\gradlew.bat testDebugUnitTest --no-daemon` using virtual time to verify playback continues during the 15-second holdover window, resets when a cat is re-detected at e.g. `t = 10s`, and stops automatically at `t = 15.0s` after the final cat sighting.

### Tests for User Story 2 ⚠️

- [X] T008 [P] [US2] Add unit tests in `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/ui/ControllerViewModelRepellentSoundTest.kt` verifying that after `onCatDetectionProcessed(null)` (cat out of sight), repellent audio continues playing (including random track rotation if a track ends during holdover) for `15,000 ms` (`REPELLENT_HOLDOVER_MS = 15_000L`) before stopping automatically, and that re-detecting a cat before `15,000 ms` elapses resets the 15-second holdover countdown without interrupting playback

### Implementation for User Story 2

- [X] T009 [US2] Implement `REPELLENT_HOLDOVER_MS = 15_000L` coroutine holdover countdown timer and `lastCatDetectedTimestampMs` reset logic in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/ControllerViewModel.kt`

**Checkpoint**: User Stories 1 and 2 are complete and independently verified

---

## Phase 5: User Story 3 - Extensible Bundled Sound Collection & Immediate Manual Override (Priority: P3)

**Goal**: Support dynamic discovery of any additional `.mp3` files added to `app/src/main/assets/repellent_sounds/`, display active repellent sound status on `TelemetryHudPanel`, and immediately stop repellent audio playback and cancel the 15-second holdover timer when switching to `MANUAL` mode, pressing `EmergencyStopClicked`, entering floor calibration, or pausing the Activity.

**Independent Test**: Verify via unit tests and HUD inspection that switching to `MANUAL` mode, pressing `EmergencyStopClicked`, toggling `ToggleRecalibrateClicked`, or calling `onActivityPaused()` immediately stops audio playback (`isRepellentSoundPlaying == false`) even mid-holdover, and that `TelemetryHudPanel` shows the currently playing track name.

### Tests for User Story 3 ⚠️

- [X] T010 [P] [US3] Add unit tests in `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/ui/ControllerViewModelRepellentSoundTest.kt` verifying multi-track random selection across arbitrary `.mp3` pools and immediate audio stop (`repellentSoundPlayer.stop()`, `isRepellentSoundPlaying == false`, holdover timer canceled) on `TargetingModeChanged(MANUAL)`, `EmergencyStopClicked`, `ToggleRecalibrateClicked`, and `onActivityPaused()`

### Implementation for User Story 3

- [X] T011 [P] [US3] Update `TelemetryHudPanel` to display active repellent sound status (`"🔊 Playing: <activeRepellentTrack>"` while cat is in sight or `"🔊 Playing: <activeRepellentTrack> (15s holdover)"` when cat is out of sight) in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/TelemetryHudPanel.kt`
- [X] T012 [US3] Update `handleTargetingModeChanged(MANUAL)`, `handleEmergencyStop()`, `handleToggleRecalibrate()`, `onActivityPaused()`, and `onCleared()` to immediately stop `repellentSoundPlayer` and cancel the 15-second holdover timer in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/ControllerViewModel.kt`

**Checkpoint**: All 3 User Stories are complete and integrated

---

## Phase 6: Polish & Cross-Cutting Concerns

**Purpose**: Full JVM unit test verification and debug APK packaging verification

- [X] T013 Execute full JVM unit test suite (`.\gradlew.bat testDebugUnitTest --no-daemon`) and verify all unit test suites pass in `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/`
- [X] T014 Assemble debug APK (`.\gradlew.bat assembleDebug --no-daemon`) and verify `vacuum-cleaner-1.mp3` and `vacuum-cleaner-2.mp3` are packaged into the APK per `specs/005-cat-repellent-sound-playback/quickstart.md`

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1: `T001`–`T002`)**: No dependencies — starts immediately.
- **Foundational (Phase 2: `T003`–`T004`)**: Depends on Phase 1 completion — **BLOCKS** user stories.
- **User Story 1 (Phase 3: `T005`–`T007`, P1 🎯 MVP)**: Depends on Phase 2 completion.
- **User Story 2 (Phase 4: `T008`–`T009`, P2)**: Depends on Phase 2 completion; integrates with `ControllerViewModel`.
- **User Story 3 (Phase 5: `T010`–`T012`, P3)**: `T011` (`TelemetryHudPanel.kt`) can run in parallel with `T006`/`T009` (`ControllerViewModel.kt`).
- **Polish (Phase 6: `T013`–`T014`)**: Depends on Phases 1–5 completion.

### Parallel Opportunities

- `T001` (copying `.mp3` assets into `app/src/main/assets/repellent_sounds/`) and `T002` (`TelemetrySnapshot.kt`) touch separate files and can run in parallel.
- `T005`/`T008`/`T010` (`ControllerViewModelRepellentSoundTest.kt`) and `T011` (`TelemetryHudPanel.kt`) touch separate files from `MainActivity.kt` (`T007`) and `AndroidRepellentSoundPlayer.kt` (`T004`).

---

## Parallel Example: Setup & Story Components

```bash
# Phase 1 parallel execution:
Task T001: "Copy vacuum-cleaner-1.mp3 and vacuum-cleaner-2.mp3 into app/src/main/assets/repellent_sounds/"
Task T002: "Extend TelemetrySnapshot with isRepellentSoundPlaying and activeRepellentTrack in app/src/main/java/com/example/robotjcontrolerfixedcamera_as/domain/model/TelemetrySnapshot.kt"

# Phase 3-5 parallel execution after Phase 2:
Task T005: "Write unit tests for repellent sound playback and 15s holdover in app/src/test/java/com/example/robotjcontrolerfixedcamera_as/ui/ControllerViewModelRepellentSoundTest.kt"
Task T011: "Display active repellent sound track status in app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/TelemetryHudPanel.kt"
```

---

## Implementation Strategy

### MVP First (User Story 1)

1. Complete Phase 1 (`T001`–`T002`) and Phase 2 (`T003`–`T004`).
2. Complete Phase 3 (`T005`–`T007`), Phase 4 (`T008`–`T009`), and Phase 5 (`T010`–`T012`).
3. Validate with `.\gradlew.bat testDebugUnitTest --no-daemon` and `.\gradlew.bat assembleDebug --no-daemon` (`T013`–`T014`).
