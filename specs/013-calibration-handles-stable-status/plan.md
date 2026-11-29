# Implementation Plan: Unobstructed Calibration Handles & Fixed-Height Status Layout

**Branch**: `fix/ui-issue` | **Date**: 2026-11-28 | **Spec**: [spec.md](spec.md)

**Input**: Feature specification from `/specs/013-calibration-handles-stable-status/spec.md`

## Summary

Fix two portrait UI layout bugs reported during calibration and live navigation: (1) move `CalibrationOverlayBar` out of the overlapping `Box(Modifier.weight(1f))` camera container in `ControllerScreen.kt` into the outer `Column` directly **below** the camera viewport so `B2` and `B3` boundary handles are never hidden or touch-blocked—even at the bottom edge of the camera image—while locking `CalibrationOverlayBar`'s status text to 2 fixed lines; and (2) replace the three conditionally stacked, unbounded-line status blocks at the bottom of `TelemetryHudPanel.kt` (`TRACKING_LOST`, `BOUNDARY FAULT`, and `alertMessage`) with a single permanent `38.dp` fixed-height prioritized status slot backed by a pure-Kotlin `HudStatusBannerFormatter` (and constrain `modeSubtext` to 1 line) so long or rapidly alternating tracking-lost messages produce `0 px` height delta and never make the camera preview jump up and down.

## Technical Context

**Language/Version**: Kotlin 2.2.10 (Java 11 bytecode target, Android Gradle Plugin 9.5.3)  
**Primary Dependencies**: Jetpack Compose (BOM 2024.10.01, Material 3), AndroidX Lifecycle/Core  
**Storage**: N/A (pure UI layout & presentation formatting fix; zero persistence changes)  
**Testing**: JUnit 4.13.2 deterministic JVM unit tests (`HudStatusBannerFormatterTest` + full regression suite)  
**Target Platform**: Native Android (`minSdk = 24`, `targetSdk = 37`), portrait controller & calibration views  
**Project Type**: Native Android mobile robotics vision-controller application  
**Performance Goals**: `0%` (`0 px`) camera viewport jump across all status/fault transitions; `0%` visual/touch occlusion on `B0`–`B3`; zero added latency to 60 Hz UI rendering or `< 80 ms` vision-to-BLE pipeline  
**Constraints**: Preserve exact `CameraViewportMapper` coordinate alignment across calibration and normal views; preserve all safety triggers (`300 ms` optical watchdog, `3.0 s` E-Stop escalation, out-of-bounds E-Stop, Emergency Stop modal, and single-line thermal badge)  
**Scale/Scope**: Tightly scoped UI/presentation change across `HudStatusBannerFormatter.kt` (new), `ControllerScreen.kt` (updated), `TelemetryHudPanel.kt` (updated), and `HudStatusBannerFormatterTest.kt` (new).

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Constitution Principle | Status | Compliance Design |
| :--- | :--- | :--- |
| **I. Real-Time Vision & Control Latency (`< 80 ms`)** | **PASS** | Pure Compose layout and status formatting update; zero changes to CameraX, OpenCV, PID loop, or BLE GATT thread. |
| **II. Multi-Threaded Isolation & Non-Blocking Concurrency** | **PASS** | Executes exclusively on Main/UI thread consuming immutable `TelemetrySnapshot` state. |
| **III. Floor-Plane Homography & Metric-Space Control** | **PASS** | Unblocks `B2`/`B3` calibration handles so operators can position all 4 safe boundary corners accurately; `CameraViewportMapper` preserves `0%` coordinate drift between calibration dock and normal split-screen views. |
| **IV. Fail-Safe Hardware & Watchdog Guarantees** | **PASS** | `HudStatusBannerFormatter` prioritizes safety states (`FAULT > WARNING > INFO > IDLE`) inside a constant-height slot; `EmergencyStopModal` remains centered and blocking in both calibration and normal modes. |
| **V. Verification-First & Hardware-Decoupled Testability** | **PASS** | `HudStatusBannerFormatter` is pure Kotlin with zero Android framework calls and deterministically unit-tested in `HudStatusBannerFormatterTest`. |

**Gate Result**: **ALL GATES PASS** (pre-research and post-Phase 1 design). No constitutional amendments or waivers required.

## Project Structure

### Documentation (this feature)

```text
specs/013-calibration-handles-stable-status/
├── plan.md                                      # This file (/speckit-plan output)
├── research.md                                  # Phase 0 research decisions
├── data-model.md                                # Phase 1 severity/banner model & layout invariants
├── quickstart.md                                # Phase 1 validation & test guide
├── contracts/
│   └── calibration-and-status-ui-contract.md    # Phase 1 formatter, calibration dock & status slot contracts
└── tasks.md                                     # Phase 2 output (/speckit-tasks - not created here)
```

### Source Code (repository root)

```text
app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/
├── HudStatusBannerFormatter.kt                  # NEW: HudStatusSeverity, HudStatusBannerState, resolve()
├── ControllerScreen.kt                          # UPDATED: dock CalibrationOverlayBar below camera Box;
│                                                #          2-line fixed calibration status text
└── TelemetryHudPanel.kt                         # UPDATED: permanent 38.dp fixed-height bottom status slot
                                                 #          + 1-line modeSubtext constraint

app/src/test/java/com/example/robotjcontrolerfixedcamera_as/ui/
└── HudStatusBannerFormatterTest.kt              # NEW: JVM unit tests for priority & countdown formatting
```

**Structure Decision**: Keep changes strictly within `ui/` (`HudStatusBannerFormatter.kt`, `ControllerScreen.kt`, `TelemetryHudPanel.kt`) and `test/.../ui/HudStatusBannerFormatterTest.kt` without touching ViewModel, vision, homography, or BLE layers.

## Complexity Tracking

No Constitution Check violations; no extra libraries or architectural exceptions introduced.
