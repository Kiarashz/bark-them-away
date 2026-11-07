# UI & Interaction Contract: Direct Tap-to-Drive Navigation

**Feature**: `002-single-destination-waypoint`  
**Date**: 2026-11-07

## 1. `TelemetryHudPanel` Layout Contract (`ui/TelemetryHudPanel.kt`)

### Removed Controls (`FR-001`, `SC-003`)
The following buttons MUST NOT appear in `TelemetryHudPanel`:
- `"Set Point A"`
- `"Set Point B"`
- `"START NAV"` / `"PAUSE"`
- `"RESET"`

### Retained Controls & Indicators
1. **Persistent Red `"EMERGENCY STOP (E-STOP)"` Button**: Top full-width button (`#D32F2F`) that immediately sends `[0, 0]` $\times 3$ and locks `EMERGENCY_STOP`.
2. **Session & Calibration Row**:
   - State label (`State: ...`) and Thermal status badge (`Thermal: OK` / `THERMAL THROTTLE`).
   - BLE status (`BLE: Connected` / `Disconnected`) andTarget B status summary.
   - `"Recalibrate Floor"` button (or `"Confirm Quad"` + `"Reset"` while `isRecalibrating == true`).
   - `"Connect BLE"` / `"Cancel..."` / `"Disconnect"` button.
3. **Ground Pose & Navigation Telemetry Box**:
   - Row 1: `Pos:(x,y) θ:deg`, `PWM L/R`, `FPS | latency ms`.
   - Row 2: `Dist to B` (or `Tap floor to set Point B` when unset), `Δθ`, `CTE e(t)`.
4. **Manual Drive Diagnostic Sliders**: Enabled when connected and not actively `NAVIGATING`.
5. **Safety & Diagnostic Banners**:
   - `TRACKING_LOST` countdown banner.
   - `BOUNDARY FAULT` banner.
   - `telemetry.alertMessage` banner displaying tap-to-drive status or rejection reasons (`FR-004`–`FR-008`).

---

## 2. `CameraOverlayCanvas` Gesture & Visual Contract (`ui/CameraOverlayCanvas.kt`)

### Touch Gesture Routing (`FR-003`, `FR-009`)
- **When `isRecalibrating == true`**:
  - `detectDragGestures` is active on the 4 calibration corner handles (`P0..P3`).
  - Single taps do NOT trigger `onScreenTappedForWaypoint`.
- **When `isRecalibrating == false`**:
  - `detectTapGestures` is always active across the camera overlay.
  - Every tap converts screen coordinates `(tapOffset.x, tapOffset.y)` into upright image coordinates `(imgX, imgY)` using the `FIT_CENTER` scale/offset transform and invokes `onScreenTappedForWaypoint(Point2D(imgX, imgY))`.

### Visual Overlay Elements (`FR-007`)
- **Calibrated Floor Quad (`P0..P3`)**: Drawn in cyan (`#00B8D4` when active, dashed `#00E5FF` with interior grid when recalibrating).
- **Destination Marker (`Point B`)**: Drawn at `pointBMeters` with red target circle, white center dot, `"B (x, ym)"` label, and perspective-projected $0.10\text{ m}$ arrival tolerance ring.
- **Implied Reference Path & Live Vector**:
  - Dashed reference line from implied `pointAMeters` to `pointBMeters`.
  - Yellow live trajectory vector from the robot's current marker centroid to `pointBMeters`.
