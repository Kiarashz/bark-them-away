# Quickstart & Validation Guide: ArUco Automatic Floor Calibration (`011-aruco-floor-autocalibration`)

**Date**: 2026-11-27  
**Spec**: [spec.md](spec.md)  
**Plan**: [plan.md](plan.md)

## 1. Prerequisites

- Android Studio / JDK 11+ with Gradle wrapper (`./gradlew`) in the repository root.
- For on-device field validation:
  - Android phone mounted stationary overhead overlooking a flat indoor floor (supporting `0.5x` ultra-wide CameraX view).
  - Apitor Robot J with a flat printed `DICT_4X4_50` ArUco marker mounted on top (or a flat printed ArUco marker on the floor).
  - Ruler to measure the marker's black-square outer side length once (e.g., `10.0 cm`) and a `1.0 m` physical reference check (optional, for accuracy verification only — no floor rectangle or tape required for operation).

---

## 2. Automated Verification (JVM Unit Tests & Build)

Run all deterministic unit tests and build the debug APK:

```powershell
.\gradlew.bat testDebugUnitTest assembleDebug
```

### Key Automated Verification Suites (see [contracts/aruco-autocalibration-contract.md](contracts/aruco-autocalibration-contract.md) & [data-model.md](data-model.md))

| Test Suite | Validates |
| :--- | :--- |
| `ArUcoFloorCalibratorTest` | Synthetic pinhole camera projections at oblique overhead tilts (`0°..50°`); single-spot (`1/3`) and multi-spot (`2/3`, `3/3`) recovery of `1.0 m` floor distances within `< ±2%` noiseless / `< ±5%` noisy; IPPE planar ambiguity resolution; rejection of inverted/grazing/high-error poses; `< 1 mm` drift when safe boundary handles move (`SC-003`, `SC-005`). |
| `CalibrationSampleCollectorTest` | 8-frame stability burst averaging, jitter rejection (`> 4.0 px`), timeout after `3.0 s`, minimum marker span (`>= 20 px`), and `12%` frame-diagonal distinct-spot guard (`FR-003`, `FR-006`). |
| `HomographyMathTest` | `isPointInsideConvexQuad` across regular and irregular convex quads, edge/vertex boundary points, exterior points, and non-convex rejection (`FR-007`, `FR-008`). |
| `CalibrationRepositoryTest` | Schema v2 lossless `Double` `matrixH` persistence & restoration, independent `markerSizeCm` persistence across resets, and graceful v1 legacy rectangle migration without crash (`FR-009`, `FR-012`, `SC-006`). |
| `ControllerViewModelAutoCalibrateTest` | Full calibration workflow: immediate motor halt `< 100 ms` on recalibrate entry, invalid marker size rejection (`< 2.0 cm` / `> 100.0 cm`), 1-spot confirm, 3-spot refinement, decoupled safe boundary drag with zero metric drift, out-of-bounds tap/cat rejection, uncalibrated navigation block, reset, and cancel (`US1..US4`, `SC-004`, `SC-005`). |
| Existing regression suites (`OpticalWatchdogTest`, `PidMotionControllerTest`, `ControllerViewModelTapToDriveTest`, `ControllerViewModelCatAutoTargetTest`, `CameraViewportMapperTest`) | Zero regression in `300 ms` watchdog, out-of-bounds E-Stop, tap-to-drive, auto cat targeting, and full-screen/split-screen viewport alignment (`FR-011`, `FR-013`). |

---

## 3. On-Device End-to-End Validation Scenarios

### Scenario A — One-Tap Auto-Calibration Without Any Floor Markings (`US1`, `SC-001`, `SC-002`, `SC-003`)
1. Mount the phone stationary overhead overlooking the room at `0.5x` ultra-wide zoom. Do **not** draw or tape any rectangle on the floor.
2. Place the robot (with its printed ArUco marker flat on top) anywhere clearly visible inside the camera view.
3. Tap **`Recalibrate Floor`** → verify full-screen camera view opens and bottom HUD hides.
4. Enter/confirm the printed marker's side length in centimeters (e.g., `10.0`).
5. Tap **`Auto-Calibrate`** → verify stability capture completes in `< 3 s` while the phone remains stationary.
6. **Expected**:
   - A perspective-aligned `0.5 m` metric grid overlays the live floor matching floor tile/wall geometry.
   - Sample badge displays `1/3` with quality tier (`HIGH`/`MEDIUM`) and estimated floor zone dimensions.
   - Tapping **`Confirm`** saves calibration and exits to normal view in `< 30 s` total.
   - Moving the robot `1.0 m` physically across the floor changes the reported metric telemetry position by `1.00 m ± 0.08 m`.

### Scenario B — Decoupled Irregular Safe Drive Boundary & Out-of-Bounds Safety (`US2`, `SC-004`, `SC-005`)
1. Enter **`Recalibrate Floor`** after auto-calibration is active.
2. Drag corner handles `B0..B3` inward into an irregular convex quadrilateral fencing off cabinets/furniture.
3. **Expected**:
   - The `0.5 m` metric floor grid lines remain completely stationary on the floor while handles move.
   - Reported metric coordinates of the stationary robot do not change (`< 1 mm` drift).
   - Tap **`Confirm`** → tapping outside the cyan boundary in normal mode is rejected; manually nudging the robot across the boundary during navigation triggers immediate `EMERGENCY_STOP` (`PWM [0, 0] x3`).

### Scenario C — Optional 3-Spot Refinement (`US3`, `SC-003`)
1. Enter **`Recalibrate Floor`** and run **`Auto-Calibrate`** at spot 1 (`1/3`).
2. Move the robot to two other widely separated floor locations and tap **`Add Sample`** at each (`2/3`, `3/3`).
3. Try tapping **`Add Sample`** without moving the robot → verify warning prompts moving to a distinct location while keeping prior samples.
4. Tap **`Confirm`** and verify `1.0 m` physical travel measures within `±5%`.

### Scenario D — Persistence, Legacy Upgrade, and Safety Halt (`US4`, `SC-004`, `SC-006`)
1. Force-close and relaunch the app → verify saved metric transform, marker size, and safe drive boundary restore identically with zero visual drift.
2. While the robot is actively driving to a tapped Point B, tap **`Recalibrate Floor`** → verify motors halt to `[0, 0]` immediately (`< 100 ms`) and full-screen calibration opens safely.
3. Tap **`Reset`** → verify samples clear, handles reset to default inset, and tapping **`Cancel`** leaves navigation blocked until auto-calibration is completed.
