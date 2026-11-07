# Phase 1 Data Model: Direct Tap-to-Drive Navigation After BLE Connection

**Feature**: `002-single-destination-waypoint`  
**Date**: 2026-11-07  
**Spec**: [spec.md](spec.md)

## 1. Domain Entities & Value Objects

### `NavigationWaypoints` (`domain/model/NavigationWaypoints.kt`)
Represents the active navigation segment on the calibrated floor plane, where `pointAMeters` is always system-implied from the robot's standing position at the moment `pointBMeters` is tapped.

| Field | Type | Default | Constraints & Validation |
|-------|------|---------|--------------------------|
| `pointAMeters` | `Point2D?` | `null` | **System-Implied Origin**: Automatically populated from `RobotPose.positionMeters` when a valid Point B tap occurs. Never manually placed by the user. |
| `pointBMeters` | `Point2D?` | `null` | **User-Tapped Destination**: Populated from `HomographyMath.imageToFloor(tapPointPx, matrixH)` when the user taps inside the calibrated floor quad `[0..W, 0..H]`. |
| `toleranceRadiusMeters` | `Double` | `0.10` | Arrival radius ($10\text{ cm}$) around `pointBMeters`. |

### `TapValidationResult` (Logical Evaluation Outcome in `ControllerViewModel`)
Represents the deterministic validation result when the user taps `tapPointPx` on the camera preview:

| Outcome | Condition | State Change | User-Facing `alertMessage` |
|---------|-----------|--------------|----------------------------|
| `REJECTED_NOT_CONNECTED` | `systemState == DISCONNECTED` or `CONNECTING` or `!isConnected` | None (`PWM = [0, 0]`) | `"Cannot set Point B: tap 'Connect BLE' first to start."` |
| `REJECTED_EMERGENCY_STOP` | `systemState == EMERGENCY_STOP` | None (`PWM = [0, 0]`) | `"Cannot set Point B: reset Emergency Stop first."` |
| `REJECTED_ROBOT_NOT_FOUND` | `detectedMarker == null` or `robotPose == null` or `systemState == TRACKING_LOST` | None | `"Cannot set Point B: robot is not found in the camera view."` |
| `REJECTED_ROBOT_OUT_OF_BOUNDS` | `!robotPose.isWithinBounds` (`normalizedPosition` $\notin [0.0, 1.0]^2$) | None | `"Cannot set Point B: robot is outside the expected calibrated floor area."` |
| `REJECTED_TAP_OUT_OF_BOUNDS` | `projectedTapMeters.x !in 0.0..floorW` or `projectedTapMeters.y !in 0.0..floorH` | None | `"Cannot set Point B: tapped location (X.XXm, Y.YYm) is outside the expected calibrated floor area."` |
| `ACCEPTED_START_NAVIGATION` | All checks pass | `pointA = robotPose.positionMeters`, `pointB = projectedTapMeters`, transition to `NAVIGATING`, start 20 Hz loop | `"Point B set at (X.XXm, Y.YYm) — driving to destination."` |

---

## 2. State Machine Transitions (`domain/state/SystemStateMachine.kt`)

All 8 states (`DISCONNECTED`, `CONNECTING`, `IDLE_UNSET`, `READY_CALIBRATED`, `NAVIGATING`, `TRACKING_LOST`, `ARRIVED`, `EMERGENCY_STOP`) and all safety watchdog transitions (`300 ms` optical loss, `3.0 s` escalation, out-of-bounds `EMERGENCY_STOP`) remain governed by `SystemStateMachine`.

### Updated Transition Triggers for Tap-to-Drive:
1. **BLE Connected (`CONNECTING` $\to$ `READY_CALIBRATED`)**:
   - As soon as `"Connect BLE"` succeeds and a valid floor homography calibration is loaded (saved or default inset quad), the system enters `READY_CALIBRATED` ("game started"), ready to accept direct screen taps for Point B.
2. **Valid Screen Tap for Point B (`IDLE_UNSET` | `READY_CALIBRATED` | `ARRIVED` | `NAVIGATING` $\to$ `NAVIGATING`)**:
   - When a screen tap passes all 4 validation checks (connected, robot visible, robot in-bounds, tap in-bounds), `SystemStateMachine` transitions directly into (or remains in) `NAVIGATING` without requiring a separate button press.
3. **Recalibrate Floor Toggle (`NAVIGATING` | `READY_CALIBRATED` | `ARRIVED` $\to$ `IDLE_UNSET`)**:
   - Tapping `"Recalibrate Floor"` halts any active navigation, zeroes motors, clears active Point B navigation, and unlocks the 4 corner handles (`P0..P3`). Confirming the quad returns the connected session to `READY_CALIBRATED`.
