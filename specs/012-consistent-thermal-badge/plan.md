# Implementation Plan: Consistent Thermal Status Layout

**Branch**: `fix/ui-issue` | **Date**: 2026-11-28 | **Spec**: [spec.md](spec.md)

**Input**: Feature specification from `/specs/012-consistent-thermal-badge/spec.md`

## Summary

Fix the vertical wrapping and camera-viewport layout shift caused when the thermal status badge transitions from `"Thermal: OK"` to the long `"THERMAL THROTTLE (720p•15FPS•ROI)"` string inside `TelemetryHudPanel`. Extract a pure-Kotlin `ThermalStatusFormatter` producing consistent single-line `"Thermal: OK"` / `"Thermal: Throttled"` badge states, and refactor the status header in `TelemetryHudPanel` into a two-row full-width layout (Row 1: `State` + single-line `Thermal` pill; Row 2: `BLE` + `Recalibrate Floor` / `Connect BLE` action buttons) with `maxLines = 1` and `softWrap = false` so the control panel height and live camera preview size remain completely invariant (`0 px` delta) across all thermal and system states.

## Technical Context

**Language/Version**: Kotlin 2.2.10 (Java 11 bytecode target, Android Gradle Plugin 9.5.3)  
**Primary Dependencies**: Jetpack Compose (BOM 2024.10.01, Material 3), AndroidX Lifecycle/Core, Android `PowerManager` thermal status constants  
**Storage**: N/A (pure UI/presentation fix; no persistence changes)  
**Testing**: JUnit 4.13.2 deterministic JVM unit tests (`ThermalStatusFormatterTest` + full regression suite)  
**Target Platform**: Native Android (`minSdk = 24`, `targetSdk = 37`), portrait split-screen controller UI (including compact `360 dp` displays)  
**Project Type**: Native Android mobile robotics vision-controller application  
**Performance Goals**: Zero added recomposition/allocation overhead on 60 Hz UI thread; `0%` (`0 px`) camera viewport height change across thermal transitions; `< 80 ms` vision-to-BLE pipeline unaffected  
**Constraints**: Preserve all existing `ThermalAdaptationManager` mitigation logic (`960×720`, `15 FPS`, ROI crop at `>= THERMAL_STATUS_SEVERE`), preserve all existing HUD actions/banners/E-Stop modal, maintain single-line rendering across all 8 `SystemState` values  
**Scale/Scope**: Minimal targeted change touching 2 main files (`ThermalStatusFormatter.kt` [new], `TelemetryHudPanel.kt` [updated]) and 1 new unit test file (`ThermalStatusFormatterTest.kt`).

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Constitution Principle | Status | Compliance Design |
| :--- | :--- | :--- |
| **I. Real-Time Vision & Control Latency (`< 80 ms`)** | **PASS** | Pure UI layout & string formatting update; zero changes to CameraX, OpenCV, PID loop, or BLE transport. |
| **II. Multi-Threaded Isolation & Non-Blocking Concurrency** | **PASS** | Executes exclusively on Compose Main/UI thread with immutable `TelemetrySnapshot` input and zero blocking calls. |
| **III. Floor-Plane Homography & Metric-Space Control** | **PASS** | Preserves all homography projection, calibration UI triggers, and metric telemetry unchanged; prevents camera viewport shrinkage during thermal throttling. |
| **IV. Fail-Safe Hardware & Watchdog Guarantees** | **PASS** | Preserves Emergency Stop button, E-Stop modal, `300 ms` watchdog banner, out-of-bounds banner, and all state guards unchanged. |
| **V. Verification-First & Hardware-Decoupled Testability** | **PASS** | `ThermalStatusFormatter` is 100% pure Kotlin with zero Android runtime dependencies and verified via deterministic JVM unit tests (`ThermalStatusFormatterTest`); `ThermalAdaptationManager` policies remain unchanged and verified. |

**Gate Result**: **ALL GATES PASS** (pre-research and post-Phase 1 design). No constitutional amendments or waivers required.

## Project Structure

### Documentation (this feature)

```text
specs/012-consistent-thermal-badge/
├── plan.md                                  # This file (/speckit-plan output)
├── research.md                              # Phase 0 research decisions
├── data-model.md                            # Phase 1 presentation model & layout invariants
├── quickstart.md                            # Phase 1 validation & test guide
├── contracts/
│   └── thermal-badge-ui-contract.md         # Phase 1 formatter & two-row header UI contract
└── tasks.md                                 # Phase 2 output (/speckit-tasks - not created here)
```

### Source Code (repository root)

```text
app/src/main/java/com/example/robotjcontrolerfixedcamera_as/
├── thermal/
│   ├── ThermalAdaptationManager.kt          # UNCHANGED: preserves 960x720 / 15FPS / ROI mitigation
│   └── ThermalStatusFormatter.kt            # NEW: ThermalBadgeState & pure-Kotlin format()
└── ui/
    └── TelemetryHudPanel.kt                 # UPDATED: two-row full-width status header with fixed
                                             #          single-line Thermal badge (maxLines = 1, softWrap = false)

app/src/test/java/com/example/robotjcontrolerfixedcamera_as/
└── thermal/
    └── ThermalStatusFormatterTest.kt        # NEW: JVM unit tests covering normal/throttled levels & invariants
```

**Structure Decision**: Keep the fix strictly scoped to `thermal/ThermalStatusFormatter.kt`, `ui/TelemetryHudPanel.kt`, and `thermal/ThermalStatusFormatterTest.kt` without touching unrelated screens, ViewModels, or `ThermalAdaptationManager`.

## Complexity Tracking

No Constitution Check violations; no extra abstractions or dependencies beyond a small pure-Kotlin formatter for JVM testability.
