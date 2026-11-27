---

description: "Actionable, dependency-ordered task list for Consistent Thermal Status Layout"
---

# Tasks: Consistent Thermal Status Layout

**Input**: Design documents from `/specs/012-consistent-thermal-badge/`

**Prerequisites**: `plan.md` (required), `spec.md` (required for user stories), `research.md`, `data-model.md`, `contracts/thermal-badge-ui-contract.md`, `quickstart.md`

**Tests**: Deterministic JVM unit tests are included per project Constitution Principle V (Verification-First & Hardware-Decoupled Testability) and `quickstart.md`.

**Organization**: Tasks are grouped by user story (`US1`–`US3`) to enable independent implementation and verification.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies on incomplete tasks)
- **[Story]**: Which user story this task belongs to (`[US1]`, `[US2]`, `[US3]`)
- Exact repository-relative file paths are included in every task description.

## Path Conventions

- Android main source: `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/`
- JVM unit tests: `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/`

---

## Phase 1: Setup (Shared Infrastructure)

**Purpose**: Confirm clean baseline build and test execution before UI refactoring

- [ ] T001 Verify baseline JVM unit tests and debug APK build pass cleanly via `.\gradlew.bat testDebugUnitTest assembleDebug` in repository root `build.gradle.kts`

---

## Phase 2: Foundational (Blocking Prerequisites)

**Purpose**: Pure-Kotlin presentation model and formatter shared by all user stories

**⚠️ CRITICAL**: No user story work can begin until this phase is complete

- [ ] T002 Create `ThermalStatusFormatter.kt` defining `ThermalBadgeState(label: String, isThrottled: Boolean)` and `ThermalStatusFormatter` (`SEVERE_THERMAL_THRESHOLD = 3`, `LABEL_OK = "Thermal: OK"`, `LABEL_THROTTLED = "Thermal: Throttled"`, mapping `< 3` to `"Thermal: OK"` with `isThrottled = false` and `>= 3` to `"Thermal: Throttled"` with `isThrottled = true`) in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/thermal/ThermalStatusFormatter.kt`

**Checkpoint**: Foundation ready — `ThermalStatusFormatter` compiles cleanly and decouples badge formatting from Android UI runtime

---

## Phase 3: User Story 1 - Stable Screen Layout & Camera Viewport Across Thermal Changes (Priority: P1) 🎯 MVP

**Goal**: Keep `TelemetryHudPanel` height and the live overhead camera preview viewport (`Box(Modifier.weight(1f))`) completely invariant (`0 px` delta) across all thermal state transitions and all 8 `SystemState` values.

**Independent Test**: Transition device thermal status between normal and severe/throttled across `READY_CALIBRATED`, `TRACKING_LOST`, and `EMERGENCY_STOP` in portrait mode and confirm `0%` camera viewport shrinkage and zero vertical wrapping.

### Implementation for User Story 1

- [ ] T003 [US1] Refactor the status header in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/TelemetryHudPanel.kt` into a two-row full-width layout separating Row 1 (`State` + fixed single-line thermal pill) from Row 2 (`BLE` + `Recalibrate Floor` / `Connect BLE` / `Cancel...` / `Disconnect` buttons) so control panel height remains invariant across thermal transitions
- [ ] T004 [US1] Enforce single-line constraints (`maxLines = 1`, `softWrap = false`, `TextOverflow.Ellipsis` on `Modifier.weight(1f)` `State:` and `BLE:` labels; `maxLines = 1`, `softWrap = false`, `TextOverflow.Clip` on the thermal pill) in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/TelemetryHudPanel.kt` so long system states (`READY_CALIBRATED`, `EMERGENCY_STOP`) never force vertical text stacking

**Checkpoint**: User Story 1 (MVP) is complete — changing thermal state produces zero vertical reflow and zero camera pane compression.

---

## Phase 4: User Story 2 - Consistent, Readable Single-Line Thermal Indicator Formatting (Priority: P1)

**Goal**: Render a consistent, clean, single-line `"Thermal: OK"` / `"Thermal: Throttled"` pill in Row 1 with uniform typography, padding, and clear visual contrast.

**Independent Test**: Inspect Row 1 in both normal and throttled states on standard and compact (`360 dp`) portrait screens and run `ThermalStatusFormatterTest` on the JVM.

### Implementation & Tests for User Story 2

- [ ] T005 [US2] Wire `ThermalStatusFormatter.format(telemetry.thermalStatusLevel)` into the Row 1 thermal pill in `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/TelemetryHudPanel.kt` using consistent `11.sp`, `FontWeight.SemiBold`, `horizontal = 8.dp, vertical = 2.dp` padding, `RoundedCornerShape(6.dp)`, green colors (`Color(0xFF81C784)` on `Color(0x224CAF50)`) when `!isThrottled`, and warning colors (`Color(0xFFFF7043)` on `Color(0x44FF5722)`) when `isThrottled`
- [ ] T006 [P] [US2] Create JVM unit test suite `ThermalStatusFormatterTest` verifying `"Thermal: OK"` for levels `-1, 0, 1, 2`, `"Thermal: Throttled"` for levels `3, 4, 5, 6`, consistent `"Thermal: "` prefix, zero newline characters, and threshold parity (`SEVERE_THERMAL_THRESHOLD == PowerManager.THERMAL_STATUS_SEVERE`) in `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/thermal/ThermalStatusFormatterTest.kt`

**Checkpoint**: User Stories 1 and 2 both pass — consistent single-line formatting and invariant portrait layout are verified.

---

## Phase 5: User Story 3 - Unchanged Thermal Protection & Clear Throttling Awareness (Priority: P2)

**Goal**: Ensure underlying thermal vision mitigation (`960×720`, `15 FPS`, ROI crop) continues activating identically at `>= THERMAL_STATUS_SEVERE` with clear warning color contrast.

**Independent Test**: Run `ThermalAdaptationManagerTest` and confirm zero changes or regressions in thermal mitigation thresholds or policies.

### Verification for User Story 3

- [ ] T007 [US3] Verify `ThermalAdaptationManager` (`960×720`, `15 FPS`, ROI crop at `>= PowerManager.THERMAL_STATUS_SEVERE`) and `ThermalAdaptationManagerTest` remain untouched and pass cleanly alongside the new badge formatter in `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/thermal/ThermalAdaptationManagerTest.kt`

**Checkpoint**: All three user stories (`US1`–`US3`) are verified with zero regression in thermal safety mitigation.

---

## Phase 6: Polish & Cross-Cutting Concerns

**Purpose**: Full build, regression suite, and quickstart validation

- [ ] T008 Run full Gradle unit test suite and debug APK build (`.\gradlew.bat testDebugUnitTest assembleDebug`) from repository root and confirm zero compiler warnings or test failures
- [ ] T009 Validate all automated checks and on-device portrait layout checklist items in `specs/012-consistent-thermal-badge/quickstart.md` and inspect `git status -s` / `git diff` for cleanliness

---

## Dependencies & Execution Order

### Phase Dependencies

- **Phase 1 (Setup)**: Starts immediately.
- **Phase 2 (Foundational)**: Depends on Phase 1 — `T002` blocks `T005` and `T006`.
- **Phase 3 (`US1` — P1 MVP)**: `T003`–`T004` touch `TelemetryHudPanel.kt` sequentially.
- **Phase 4 (`US2` — P1)**: `T005` follows `T002`–`T004` in `TelemetryHudPanel.kt`; `T006` (`ThermalStatusFormatterTest.kt`) runs in parallel with `T003`–`T005` once `T002` is complete.
- **Phase 5 (`US3` — P2)**: `T007` verifies `ThermalAdaptationManagerTest` alongside `T006`.
- **Phase 6 (Polish)**: `T008`–`T009` run after all implementation and unit test tasks finish.

### Parallel Opportunities

- After `T002` (`ThermalStatusFormatter.kt`), `T006` (`ThermalStatusFormatterTest.kt`) can be authored in parallel with `T003`–`T005` (`TelemetryHudPanel.kt`).

---

## Parallel Example: Foundational → US1 & US2

```text
# Step 1: Create T002
- T002 ThermalStatusFormatter.kt

# Step 2 (parallel across distinct files):
- T003..T005 [US1/US2] TelemetryHudPanel.kt (two-row header + single-line constraints + badge wiring)
- T006 [P] [US2] ThermalStatusFormatterTest.kt (JVM unit tests)
```

---

## Implementation Strategy

### MVP First (User Story 1)

1. Complete `T001`–`T002` (baseline + pure-Kotlin formatter).
2. Complete `T003`–`T005` (two-row full-width header + single-line thermal badge wiring) and `T006` (unit tests).
3. Run `T007`–`T009` (`.\gradlew.bat testDebugUnitTest assembleDebug` + diff review).

---

## Notes

- `[P]` tasks operate on independent files with no blocking dependencies on unfinished peer tasks.
- Every task includes exact repository file paths and quotes exact layout/threshold constraints from `data-model.md` and `contracts/thermal-badge-ui-contract.md`.
