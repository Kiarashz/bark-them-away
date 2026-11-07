# Phase 1 Data Model: Automatic Cat Detection & Mode-Switched Point B Targeting

**Feature**: `003-cat-detection-auto-target`  
**Date**: 2026-11-07  
**Spec**: [spec.md](spec.md)

## 1. Domain Entities & Enums

### `PointBTargetingMode` (`domain/model/PointBTargetingMode.kt`)
Defines how the destination waypoint (**Point B**) is selected during an active session.

| Value | Description | Default on Launch & `"Connect BLE"` |
|-------|-------------|-------------------------------------|
| `MANUAL` | User taps directly inside the calibrated floor quad on the camera screen to set **Point B** and drive the robot there. Cat detection is paused. | **Yes (Default)** |
| `AUTO_CAT_DETECTION` | Vision pipeline detects cats in the camera view; when a cat is detected inside the calibrated floor quad, **Point B** is automatically set/updated to the cat's floor position. | No (Enabled via HUD Switch) |

---

### `DetectedCat` (`domain/model/DetectedCat.kt`)
Represents a cat detected in the upright camera frame along with its ground-contact point in image pixel coordinates.

| Field | Type | Constraints & Validation |
|-------|------|--------------------------|
| `boundingBoxPx` | `CatBoundingBoxPx` (`left`, `top`, `right`, `bottom` in `Double`) | Upright image pixel coordinates clamped to `[0..frameWidthPx, 0..frameHeightPx]`, `right > left`, `bottom > top`. |
| `groundContactPx` | `Point2D` | Ground contact point in upright image pixels: `x = (left + right) / 2.0`, `y = bottom * 0.9 + top * 0.1`. |
| `confidence` | `Float` | Detection confidence score in `[0.0f, 1.0f]`; must be $\ge 0.45f$ (`MIN_CAT_CONFIDENCE`). |
| `timestampMs` | `Long` | Frame capture timestamp (`SystemClock.elapsedRealtime()`). |
| `frameWidthPx` | `Int` | Upright frame width in pixels ($> 0$). |
| `frameHeightPx` | `Int` | Upright frame height in pixels ($> 0$). |
| `floorPositionMeters` | `Point2D?` | Optional homography-projected ground coordinate $(X_{\text{cat}}, Y_{\text{cat}})$ in meters. |

---

### `TelemetrySnapshot` Extensions (`domain/model/TelemetrySnapshot.kt`)
Adds targeting mode and detected cat state to the immutable UI telemetry snapshot:

| New Field | Type | Default | Purpose |
|-----------|------|---------|---------|
| `targetingMode` | `PointBTargetingMode` | `PointBTargetingMode.MANUAL` | Drives the HUD Manual/Auto switch state and overlay behavior. |
| `detectedCat` | `DetectedCat?` | `null` | Latest detected cat in `AUTO_CAT_DETECTION` mode for HUD status and overlay rendering. |

---

## 2. Validation & Auto-Targeting Rules in `ControllerViewModel`

### Auto Cat-Detection Evaluation (`onCatDetectionProcessed`)
When `targetingMode == PointBTargetingMode.AUTO_CAT_DETECTION` and a `DetectedCat` is reported:
1. **Project to Floor**: Compute `catFloorPos = homographySolver.imageToFloor(cat.groundContactPx, calibration.matrixH)`.
2. **Precondition Checks (`FR-006`, `FR-008`)**:
   - **Cat In-Bounds Check**: `catFloorPos.x in 0.0..floorW && catFloorPos.y in 0.0..floorH`. If false, reject and set `alertMessage = "Cat detected at (%.2fm, %.2fm), but it is outside the calibrated floor area."`
   - **Emergency Stop / BLE Connection Check**: If in `EMERGENCY_STOP`, `DISCONNECTED`, or `CONNECTING`, do not start motors and set `alertMessage` explaining that BLE connection (or E-Stop reset) is required before chasing the cat.
   - **Robot Visibility Check**: If `detectedMarker == null || robotPose == null || systemState == TRACKING_LOST`, do not start motors and set `alertMessage = "Cat detected inside floor area, but robot ArUco marker is not found."`
   - **Robot In-Bounds Check**: If `!robotPose.isWithinBounds`, do not start motors and set `alertMessage = "Cat detected, but robot is outside the expected calibrated floor area."`
3. **Deadband & Auto-Dispatch (`FR-006`, `FR-007`)**:
   - If no `pointBMeters` is currently set, OR `systemState != SystemState.NAVIGATING`, OR `currentPointB.distanceTo(catFloorPos) >= 0.15` ($15\text{ cm}$ deadband):
     - Set `pointAMeters = robotPose.positionMeters` (implied Point A) and `pointBMeters = catFloorPos` (auto Point B).
     - Transition `stateMachine` to `NAVIGATING` and start/update `ClosedLoopNavigationCoordinator`.
     - Set `alertMessage = "Cat detected at (%.2fm, %.2fm) — auto-driving to Point B!".format(catFloorPos.x, catFloorPos.y)`.
