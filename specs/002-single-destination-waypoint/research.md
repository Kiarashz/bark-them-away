# Phase 0 Research: Direct Tap-to-Drive Navigation After BLE Connection

**Feature**: `002-single-destination-waypoint`  
**Date**: 2026-11-07  
**Spec**: [spec.md](spec.md)

## Research Decisions

### 1. Always-On Tap-to-Drive Gesture Handling vs. Explicit Waypoint Selection Modes
- **Decision**: Remove `WaypointSelectionMode` (`POINT_A`, `POINT_B`) from the operator UI workflow and configure `CameraOverlayCanvas` to listen continuously for single-tap gestures (`detectTapGestures`) whenever `isRecalibrating == false`. When `isRecalibrating == true`, `CameraOverlayCanvas` exclusively attaches the 4-corner drag gesture detector (`detectDragGestures`).
- **Rationale**: In feature `001-vision-guided-robot-nav`, operators had to toggle `"Set Point A"`, tap the screen, toggle `"Set Point B"`, tap the screen, and then tap `"START NAV"`. Since Point A is now always implied from the robot's live standing position and the session starts as soon as BLE connects, any non-calibration tap on the camera viewport unambiguously represents a command to set **Point B** and drive there immediately.
- **Alternatives Considered**:
  - *Retaining a `"Set Point B"` toggle button*: Rejected by explicit user requirement (`"no need for 'Set Point A', 'Set Point B', 'Reset', and 'Start NAV' buttons anymore"`).
  - *Allowing simultaneous drag and tap gestures during calibration*: Rejected because corner-handle adjustment touches near the quad perimeter could accidentally trigger robot motion while the operator is still aligning the floor homography.

### 2. Implied Point A Lifecycle and Mid-Transit Retargeting
- **Decision**: Whenever a valid screen tap sets **Point B**, snapshot the robot's current smoothed ground position (`robotPose.positionMeters`) into `NavigationWaypoints.pointAMeters` and set `NavigationWaypoints.pointBMeters` to the homography-projected tap coordinate. If the robot is in `IDLE_UNSET`, `READY_CALIBRATED`, `ARRIVED`, or already `NAVIGATING`, immediately transition to (or remain in) `NAVIGATING`, reset the PID integral/arrival counters, and run the 20 Hz `ClosedLoopNavigationCoordinator` toward the new **Point B**.
- **Rationale**: Keeping `pointAMeters` as an internal implied origin in `NavigationWaypoints` preserves the exact cross-track error (`e(t)`) math in `PidMotionController` without requiring any user interaction. Re-anchoring `pointAMeters` to `robotPose.positionMeters` on every new **Point B** tap guarantees that initial cross-track error `e(0) = 0.00 m` whether starting from rest or retargeting mid-drive.
- **Alternatives Considered**:
  - *Removing cross-track error (`K_cte`) from `PidMotionController`*: Rejected because cross-track error correction compensates for wheel slip and asymmetric carpet/floor friction along the straight-line path from the robot's starting spot to Point B.
  - *Ignoring screen taps while `SystemState == NAVIGATING`*: Rejected because without `"PAUSE"` / `"RESET"` / `"START NAV"` buttons, operators naturally expect tapping a new spot on the floor to redirect the robot to the newly tapped Point B.

### 3. Ordered Precondition Validation & Diagnostic Feedback on Screen Tap
- **Decision**: Evaluate every camera-preview tap in `ControllerViewModel` through a strict 4-stage validation pipeline before mutating waypoints or starting motors:
  1. **BLE Connection Check**: Must be connected (`state != DISCONNECTED && state != CONNECTING && bleDriver.connectionState.value.isConnected`) and not in `EMERGENCY_STOP`. Otherwise emit: `"Cannot set Point B: tap 'Connect BLE' first to start."` (or E-Stop reset prompt).
  2. **Robot Marker Visibility Check**: `detectedMarker != null && robotPose != null`. Otherwise emit: `"Cannot set Point B: robot is not found in the camera view."`
  3. **Robot In-Bounds Check**: `robotPose.isWithinBounds == true` (`normalizedPosition` $\in [0.0, 1.0]^2$). Otherwise emit: `"Cannot set Point B: robot is outside the expected calibrated floor area."`
  4. **Tapped Destination In-Bounds Check**: Homography-projected tap coordinate `projectedMeters` satisfies `x in 0.0..floorWidthMeters && y in 0.0..floorHeightMeters`. Otherwise emit: `"Cannot set Point B: tapped point (x, y) is outside the expected calibrated floor area."`
- **Rationale**: Directly fulfills `FR-004` through `FR-007` and `SC-002`, ensuring the user always knows why a screen tap did not set Point B or move the robot.
- **Alternatives Considered**:
  - *Silently clamping out-of-bounds taps to the floor perimeter*: Rejected because the specification explicitly requires informing the user why the tap did not work when outside the expected area.
