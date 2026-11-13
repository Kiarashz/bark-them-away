# Phase 1 Data Model: Full-Screen Camera View for Floor Calibration

**Feature**: `003-fullscreen-floor-calibration`  
**Date**: 2026-11-07  
**Spec**: [spec.md](spec.md)

## 1. Domain & UI State Models

### `TelemetrySnapshot.isRecalibrating` (`domain/model/TelemetrySnapshot.kt`)
Controls whether the UI is in full-screen floor boundary calibration mode (`true`) or standard split-screen navigation and telemetry mode (`false`).

| Field | Type | Default | Role in Full-Screen Calibration |
|-------|------|---------|---------------------------------|
| `isRecalibrating` | `Boolean` | `false` | When `true`, `ControllerScreen` hides `TelemetryHudPanel`, expands the camera `Box` to 100% screen height, enables 4-corner drag handles on `CameraOverlayCanvas`, and displays the floating `CalibrationOverlayBar`. |
| `alertMessage` | `String?` | `null` | Displays calibration instructions (`"Drag P0..P3 handles to floor corners, then tap Confirm Quad."`), reset confirmation, or convexity validation errors inside `CalibrationOverlayBar`. |

### `HomographyCalibration` (`domain/model/HomographyCalibration.kt`) & `editingCornersPx`
Represents the 4 calibration corner points in camera image coordinates (`P0 = TL`, `P1 = TR`, `P2 = BR`, `P3 = BL`):

| State Holder | Type | Coordinate Space | Validation Rules |
|--------------|------|------------------|------------------|
| `editingCornersPx` | `List<Point2D>` (size 4) | Upright camera frame pixels `([0..frameWidthPx], [0..frameHeightPx])` | Updated live as the operator drags handles in full-screen mode. Must satisfy `HomographyMath.isStrictlyConvexQuad(corners)` and minimum polygon area (`>= 1000.0 px²`) to be saved on `"Confirm Quad"`. |
| `calibration.imageCornersPx` | `List<Point2D>` (size 4) | Upright camera frame pixels `([0..frameWidthPx], [0..frameHeightPx])` | Persisted via `CalibrationRepository` upon `"Confirm Quad"`. Because coordinates are stored in camera frame pixels rather than screen viewport pixels, resizing between full-screen and split-screen viewports causes zero coordinate drift. |

### `CameraViewportMapper` (`ui/CameraOverlayCanvas.kt`)
Pure geometric transformation between upright camera image coordinates `(frameWidthPx, frameHeightPx)` and Compose canvas screen coordinates `(canvasWidthPx, canvasHeightPx)` matching `PreviewView.ScaleType.FIT_CENTER`:

| Function | Inputs | Output | Invariant |
|----------|--------|--------|-----------|
| `imageToScreen(pointPx, frameWidthPx, frameHeightPx, canvasWidthPx, canvasHeightPx)` | `Point2D` in image space, frame & canvas dimensions | `Point2D` (or `Offset`) in canvas space | Preserves aspect ratio using `scale = min(canvasW / frameW, canvasH / frameH)` and centers via `(offsetX, offsetY)`. |
| `screenToImage(screenX, screenY, frameWidthPx, frameHeightPx, canvasWidthPx, canvasHeightPx)` | Touch `(x, y)` in canvas space, frame & canvas dimensions | `Point2D` clamped to `[0..frameWidthPx, 0..frameHeightPx]` | Exact inverse of `imageToScreen` within the valid image bounds (`screenToImage(imageToScreen(pt)) == pt`). |

---

## 2. State & Layout Transitions

```mermaid
stateDiagram-v2
    [*] --> SplitScreenNormal: App Launch (isRecalibrating = false)
    SplitScreenNormal --> FullScreenCalibration: Tap "Recalibrate Floor" (ToggleRecalibrateClicked)
    FullScreenCalibration --> FullScreenCalibration: Drag P0..P3 Handle (UpdateCalibrationHandle)
    FullScreenCalibration --> FullScreenCalibration: Tap "Reset" (ResetCalibrationClicked)
    FullScreenCalibration --> FullScreenCalibration: Tap "Confirm Quad" [Invalid/Concave Quad]
    FullScreenCalibration --> SplitScreenNormal: Tap "Confirm Quad" [Valid Convex Quad] (ConfirmCalibrationClicked)
    FullScreenCalibration --> SplitScreenNormal: Tap "Cancel" (ToggleRecalibrateClicked)
```

1. **Entering Full-Screen Calibration (`ToggleRecalibrateClicked` when `isRecalibrating == false`)**:
   - If `systemState == NAVIGATING` or `TRACKING_LOST`, immediately stops the 20 Hz navigation loop, transmits `PWM = [0, 0]`, and transitions `SystemStateMachine` to `IDLE_UNSET` (`FR-008`).
   - Clears active `NavigationWaypoints` (`pointAMeters = null, pointBMeters = null`).
   - Initializes `editingCornersPx = calibration.imageCornersPx`.
   - Sets `isRecalibrating = true`, hiding `TelemetryHudPanel` and expanding the camera viewport to full screen (`FR-001`, `FR-002`).
2. **Confirming Calibration (`ConfirmCalibrationClicked`)**:
   - If `!HomographyMath.isStrictlyConvexQuad(editingCornersPx)`, keeps `isRecalibrating = true` (remains in full-screen view) and updates `alertMessage` with the validation error (`FR-007`).
   - If valid, persists the 4 corners via `CalibrationRepository.saveCalibration`, updates `calibration`, transitions `SystemStateMachine` to `READY_CALIBRATED` (when connected), sets `isRecalibrating = false`, and restores the split-screen layout with `TelemetryHudPanel` visible (`FR-006`).
3. **Resetting Calibration (`ResetCalibrationClicked`)**:
   - Resets `calibration` and `editingCornersPx` to the default 15% inset rectangle for `(frameWidthPx, frameHeightPx)` while keeping `isRecalibrating = true` in full-screen mode (`US2.3`).
4. **Cancelling Calibration (`ToggleRecalibrateClicked` when `isRecalibrating == true`)**:
   - Reverts `editingCornersPx` to `calibration.imageCornersPx`, sets `isRecalibrating = false`, and restores the split-screen layout.
