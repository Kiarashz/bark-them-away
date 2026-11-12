# UI & Interaction Contract: Full-Screen Floor Calibration

**Feature**: `003-fullscreen-floor-calibration`  
**Date**: 2026-11-07

## 1. `ControllerScreen` Full-Screen vs. Split-Screen Layout Contract (`ui/ControllerScreen.kt`)

### Normal Mode (`telemetry.isRecalibrating == false`)
- **Upper Camera Viewport (`Box` with `Modifier.weight(1f).fillMaxWidth()`)**:
  - Hosts `PreviewView` (`ScaleType.FIT_CENTER`), `CameraOverlayCanvas`, and the top center zoom/tag telemetry badge.
- **Lower Control Panel (`TelemetryHudPanel`)**:
  - Visible below the camera viewport.
  - The action row displays `"Recalibrate Floor"` and `"Connect BLE"` / `"Cancel..."` / `"Disconnect"` cleanly aligned on a single line without crowding or wrapping (`FR-004`).

### Full-Screen Recalibration Mode (`telemetry.isRecalibrating == true`)
- **Lower Control Panel (`TelemetryHudPanel`)**:
  - Completely hidden from the layout (`FR-001`, `SC-001`), except that the `EMERGENCY_STOP` lock `AlertDialog` remains composable if `telemetry.systemState == SystemState.EMERGENCY_STOP`.
- **Full-Screen Camera Viewport (`Box` with `Modifier.weight(1f).fillMaxWidth()`)**:
  - Automatically expands to 100% of the screen height (`Scaffold` inner area) without unbinding or recreating `PreviewView`.
  - Renders `CameraOverlayCanvas` with the dashed cyan/red calibration boundary quad, interior perspective grid, and 4 draggable corner handles (`P0 (0,0)`, `P1 (W,0)`, `P2 (W,H)`, `P3 (0,H)`) (`FR-002`).
  - Renders a compact floating `CalibrationOverlayBar` anchored at `Alignment.BottomCenter` (`FR-003`, `SC-002`).

---

## 2. `CalibrationOverlayBar` Floating Control Contract (`ui/ControllerScreen.kt` / `ui/TelemetryHudPanel.kt`)

Rendered at the bottom of the full-screen camera `Box` only when `telemetry.isRecalibrating == true`:
- **Visual Container**: Semi-transparent dark rounded card (`Color(0xDD121212)`, `RoundedCornerShape(16.dp)`) with horizontal/bottom padding so corner handles near the bottom of the camera frame remain accessible.
- **Status / Validation Banner**:
  - Displays `telemetry.alertMessage ?: "Drag P0..P3 handles to floor corners, then tap Confirm Quad."`.
  - Colored in high-contrast warning coral (`Color(0xFFFF8A80)`) when `!isQuadConvex` or when an `"Invalid"` error message is active; otherwise colored in cyan/amber (`Color(0xFF80DEEA)`).
- **Action Buttons Row** (evenly spaced, single line, zero text clipping):
  1. **`"Reset"` (`OutlinedButton`)**: Dispatches `ControllerIntent.ResetCalibrationClicked` to snap `P0..P3` back to default inset frame bounds while remaining in full-screen recalibration mode.
  2. **`"Cancel"` (`OutlinedButton`)**: Dispatches `ControllerIntent.ToggleRecalibrateClicked` to discard unsaved handle edits and return to normal split-screen mode.
  3. **`"Confirm Quad"` (`Button`, teal `#00897B`)**: Dispatches `ControllerIntent.ConfirmCalibrationClicked(floorWidthMeters, floorHeightMeters)` to validate, persist, and exit full-screen recalibration mode.

---

## 3. `CameraOverlayCanvas` Coordinate & Gesture Contract (`ui/CameraOverlayCanvas.kt`)

- **Authoritative Frame Size**: Both `DrawScope` rendering and `pointerInput(isRecalibrating)` drag/tap gesture handlers MUST use the same source frame dimensions (`srcW`, `srcH`) and `CameraViewportMapper` (`FIT_CENTER` scale and centering offsets) so that handle rendering and touch hit-testing/dragging match 1:1 in both split-screen and full-screen viewports (`FR-005`, `SC-003`).
- **Touch Exclusivity in Full-Screen Calibration (`FR-009`)**:
  - When `isRecalibrating == true`, only `detectDragGestures` for the 4 corner handles (`160 px` grab radius) is active; single screen taps never trigger `onScreenTappedForWaypoint`.
