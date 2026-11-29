# Tasks: Unobstructed Calibration Handles & Fixed-Height Status Layout

**Input**: Design documents from `/specs/013-calibration-handles-stable-status/`
**Prerequisites**: [plan.md](file:///C:/Users/kiara/AndroidStudioProjects/bark-them-away/specs/013-calibration-handles-stable-status/plan.md), [spec.md](file:///C:/Users/kiara/AndroidStudioProjects/bark-them-away/specs/013-calibration-handles-stable-status/spec.md), [research.md](file:///C:/Users/kiara/AndroidStudioProjects/bark-them-away/specs/013-calibration-handles-stable-status/research.md), [data-model.md](file:///C:/Users/kiara/AndroidStudioProjects/bark-them-away/specs/013-calibration-handles-stable-status/data-model.md), [contracts/calibration-and-status-ui-contract.md](file:///C:/Users/kiara/AndroidStudioProjects/bark-them-away/specs/013-calibration-handles-stable-status/contracts/calibration-and-status-ui-contract.md), [quickstart.md](file:///C:/Users/kiara/AndroidStudioProjects/bark-them-away/specs/013-calibration-handles-stable-status/quickstart.md)

**Tests**: Pure-Kotlin JVM unit tests (`HudStatusBannerFormatterTest`) are included for the status formatter and priority resolution rules; UI layout and touch-target verification follows the quickstart checklist on device/emulator.

**Organization**: Tasks are grouped by user story to enable independent implementation and testing of each story.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies)
- **[Story]**: Which user story this task belongs to (e.g., `US1`, `US2`, `US3`)
- Include exact file paths in descriptions

---

## Phase 1: Setup (Baseline Verification)

**Purpose**: Verify the existing Android Gradle project builds and passes baseline JVM unit tests before UI and formatter edits.

- [X] T001 Verify baseline JVM unit tests and debug APK build pass via `.\gradlew.bat testDebugUnitTest assembleDebug` in repository root `build.gradle.kts`

---

## Phase 2: Foundational (Blocking Prerequisites)

**Purpose**: Create the pure-Kotlin telemetry status resolution model and formatter shared by the HUD status slot and JVM unit tests.

**CRITICAL**: `TelemetryHudPanel.kt` status banner integration (`T005`, `T007`) and formatter unit tests (`T008`) depend on this phase.

- [X] T002 Create pure-Kotlin `HudStatusSeverity`, `HudStatusBannerState`, and `HudStatusBannerFormatter.resolve(telemetry: TelemetrySnapshot)` implementing deterministic priority `FAULT > WARNING > INFO > IDLE` in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/HudStatusBannerFormatter.kt`

**Checkpoint**: Formatter model and priority resolution compiled cleanly; UI and test work can proceed in parallel.

---

## Phase 3: User Story 1 - Unobstructed Calibration Corner Dragging (Priority: P1) 🎯 MVP

**Goal**: Dock the calibration overlay bar below the camera preview viewport so bottom corner handles `B2` and `B3` have zero visual overlap or touch occlusion while keeping calibration instructions at a stable 2-line height.

**Independent Test**: Enter calibration mode (`telemetry.isRecalibrating == true`), verify `B0`–`B3` are completely unobstructed above the docked calibration control bar, drag `B2` and `B3` across bottom corner regions, and confirm status/error messages in the calibration bar do not bounce the camera viewport.

### Implementation for User Story 1

- [X] T003 [US1] Move `CalibrationOverlayBar` out of the overlapping `Box(Modifier.weight(1f))` camera preview container into the outer `Column` directly below the camera preview when `telemetry.isRecalibrating == true` (keeping `EmergencyStopModal` active in both modes) in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/ControllerScreen.kt`
- [X] T004 [US1] Lock the calibration status/error `Text` inside `CalibrationOverlayBar` to fixed 2-line height (`minLines = 2`, `maxLines = 2`, `lineHeight = 15.sp`, `overflow = TextOverflow.Ellipsis`) in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/ControllerScreen.kt`

**Checkpoint**: User Story 1 is complete and testable on device/emulator — `B2` and `B3` are fully accessible during calibration without changing normal control HUD layout.

---

## Phase 4: User Story 2 - Fixed-Height Live Status & Error Banner (Priority: P1)

**Goal**: Replace conditional multi-line status/fault/alert rows with a permanent fixed-height (`38.dp`) status slot and single-line constrained mode subtext so live tracking-loss, fault, and alert transitions never shrink or bounce the camera viewport.

**Independent Test**: Repeatedly toggle `TRACKING_LOST`, `isOutOfBoundsFault` / `robotPose.isWithinBounds == false`, long `alertMessage` strings, and long cat-detection `modeSubtext` labels; verify the camera preview bottom edge remains stationary with zero vertical layout jumps.

### Implementation for User Story 2

- [X] T005 [US2] Replace the three conditional bottom status blocks (`TRACKING_LOST` row, `BOUNDARY FAULT` row, and unbounded `alertMessage` text) with a single permanent fixed-height status slot (`Modifier.fillMaxWidth().height(38.dp)`) backed by `HudStatusBannerFormatter.resolve(telemetry)` (`maxLines = 2`, `lineHeight = 14.sp`, `overflow = TextOverflow.Ellipsis` and single-line trailing badge) in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/TelemetryHudPanel.kt`
- [X] T006 [US2] Constrain `modeSubtext` in the Point B Mode switch bar to `maxLines = 1`, `softWrap = false`, and `overflow = TextOverflow.Ellipsis` in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/TelemetryHudPanel.kt`

**Checkpoint**: User Story 2 is complete — HUD bottom section and Point B Mode switch bar maintain invariant vertical height under all telemetry transitions.

---

## Phase 5: User Story 3 - Prioritized Status Visibility Within Fixed Slot (Priority: P2)

**Goal**: Apply deterministic severity styling (`FAULT`, `WARNING`, `INFO`, `IDLE`) inside the fixed-height HUD status slot and verify all formatting, clamping, and precedence rules with automated JVM unit tests.

**Independent Test**: Verify `FAULT` overrides `WARNING` and `INFO`, `WARNING` displays `"TRACKING LOST — Motors [0, 0] • Re-acquiring Tag"` plus `"E-Stop in %.1fs"`, blank alerts fall back to `"Ready"`, and `HudStatusBannerFormatterTest` passes 100%.

### Implementation for User Story 3

- [X] T007 [US3] Wire severity-specific background/text colors (`FAULT` `#5D1010`/`#FF8A80`, `WARNING` `#4E342E`/`#FFD54F` + `#FFAB91`, `INFO` `#1A1A1A`/`#FFB74D`, `IDLE` `#1A1A1A`/`#9E9E9E`) into the fixed-height status slot in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/TelemetryHudPanel.kt`
- [X] T008 [P] [US3] Create JVM unit test suite `HudStatusBannerFormatterTest` covering priority precedence (`FAULT > WARNING > INFO > IDLE`), negative-clamped `trackingLostRemainingMs` countdown formatting (`"E-Stop in %.1fs"`), blank/whitespace alert fallback to `"Ready"`, and `robotPose.isWithinBounds == false` fault trigger in `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/ui/HudStatusBannerFormatterTest.kt`

**Checkpoint**: All user stories (`US1`, `US2`, `US3`) are complete with visual severity hierarchy and unit test coverage.

---

## Phase 6: Polish & Cross-Cutting Verification

**Purpose**: Confirm project-wide compilation, unit tests, and manual quickstart acceptance checks pass cleanly.

- [X] T009 Run full JVM unit test suite and debug APK build (`.\gradlew.bat testDebugUnitTest assembleDebug`) from repository root `build.gradle.kts`
- [X] T010 Validate all acceptance scenarios in `specs/013-calibration-handles-stable-status/quickstart.md` and inspect `git status -s` / `git diff` for unintended changes

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: `T001` starts immediately to verify clean baseline build.
- **Foundational (Phase 2)**: `T002` depends on `T001` (or can be authored cleanly right after baseline check) and blocks `T005`, `T007`, and `T008`.
- **User Story 1 (Phase 3)**: `T003` -> `T004` touch only `ControllerScreen.kt`; can run in parallel with Phase 2 (`T002`) and Phase 4 (`T005`, `T006`).
- **User Story 2 (Phase 4)**: `T005` depends on `T002`; `T006` edits the same file (`TelemetryHudPanel.kt`) and runs sequentially with `T005`.
- **User Story 3 (Phase 5)**: `T007` follows `T005` in `TelemetryHudPanel.kt`; `T008` is marked `[P]` because `HudStatusBannerFormatterTest.kt` is a separate file that only depends on `T002`.
- **Polish (Phase 6)**: `T009` and `T010` run after all code and test tasks (`T001`–`T008`) complete.

### User Story Dependencies

- **User Story 1 (`US1`)**: Independent of `US2` and `US3` (scoped to `ControllerScreen.kt`).
- **User Story 2 (`US2`)**: Depends on Foundational `T002` (`HudStatusBannerFormatter.kt`); scoped to `TelemetryHudPanel.kt`.
- **User Story 3 (`US3`)**: Depends on Foundational `T002` (`T008`) and `T005` (`T007`).

### Parallel Opportunities

- After `T001` (baseline check), `T002` (`HudStatusBannerFormatter.kt`) and `T003`–`T004` (`ControllerScreen.kt`) touch disjoint files and can execute in parallel.
- After `T002` completes, `T005`–`T007` (`TelemetryHudPanel.kt`), `T008` (`HudStatusBannerFormatterTest.kt`), and `T003`–`T004` (`ControllerScreen.kt`) operate on three separate files and can proceed in parallel.

---

## Parallel Example: Foundational Complete (`T002` Done)

```text
Worker A (ControllerScreen):  T003 -> T004  (ControllerScreen.kt)
Worker B (HUD Layout):        T005 -> T006 -> T007  (TelemetryHudPanel.kt)
Worker C (Unit Tests):        T008  (HudStatusBannerFormatterTest.kt)
```

---

## Implementation Strategy

### MVP First (User Story 1 Only)

1. Complete Phase 1 (`T001`: baseline Gradle verification).
2. Complete Phase 3 (`T003`–`T004`: move `CalibrationOverlayBar` below `Box(Modifier.weight(1f))` and lock calibration status text to 2 lines).
3. **STOP and VALIDATE**: Enter calibration mode on device/emulator and verify `B0`–`B3` are all visible, draggable, and unobstructed.

### Incremental Delivery

1. `T001` + `T002` -> Baseline verified and `HudStatusBannerFormatter` contract ready.
2. `T003`–`T004` -> `US1` unobstructed calibration handles delivered.
3. `T005`–`T006` -> `US2` zero-bounce `38.dp` fixed-height status slot and single-line `modeSubtext` delivered.
4. `T007`–`T008` -> `US3` severity palette styling and `HudStatusBannerFormatterTest` unit coverage delivered.
5. `T009`–`T010` -> Full test, APK build, and quickstart verification.

---

## Notes

- PowerShell 5.1 does not support `&&`; use `;` when chaining commands in PowerShell.
- Pure-Kotlin UI policy/formatter classes live in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/` alongside unit tests in `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/ui/` (matching Feature `012` conventions).
- `TelemetrySnapshot.mode` and `alertMessage` remain bounded only in display (`maxLines`/`TextOverflow.Ellipsis`), preserving upstream WebSocket and state fields unmodified.
