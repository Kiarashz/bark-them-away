# Phase 0 Research: Full-Screen Camera View for Floor Calibration

**Feature**: `003-fullscreen-floor-calibration`  
**Date**: 2026-11-07  
**Spec**: [spec.md](spec.md)

## Research Decisions

### 1. Full-Screen Camera Expansion Without CameraX Rebinding
- **Decision**: Keep the single `Box(modifier = Modifier.weight(1f).fillMaxWidth())` hosting `AndroidView(factory = { previewView })` and `CameraOverlayCanvas` permanently mounted inside `ControllerScreen`'s `Column`, and conditionally compose `TelemetryHudPanel` only when `!telemetry.isRecalibrating`. When `telemetry.isRecalibrating == true`, render a compact floating `CalibrationOverlayBar` aligned to `Alignment.BottomCenter` inside the camera `Box`.
- **Rationale**: Because `Box` uses `Modifier.weight(1f)` inside the parent `Column`, removing `TelemetryHudPanel` from composition when `telemetry.isRecalibrating == true` causes the camera `Box` to immediately expand to 100% of the `Scaffold` content height in a single Compose layout pass ($< 16\text{ ms}$) while keeping the exact same `PreviewView` surface and CameraX `Preview` / `ImageAnalysis` bindings alive.
- **Alternatives Considered**:
  - *Navigating to a separate Compose screen/destination for calibration*: Rejected because unbinding and rebinding CameraX `ProcessCameraProvider` introduces a 300–600 ms black-screen delay and interrupts live vision telemetry.
  - *Overlaying the camera on top of `TelemetryHudPanel` using z-index*: Unnecessary when conditional composition (`if (!telemetry.isRecalibrating)`) cleanly removes the lower panel and gives the camera container 100% of the layout height.

### 2. Zero-Drift Coordinate Mapping Across Full-Screen and Split-Screen Viewports
- **Decision**: Centralize the `FIT_CENTER` coordinate projection between camera image pixels `(frameWidthPx, frameHeightPx)` and Compose canvas pixels `(canvasWidthPx, canvasHeightPx)` into pure, testable helper functions (`CameraViewportMapper.imageToScreen` and `CameraViewportMapper.screenToImage`) used by both `DrawScope` rendering and `pointerInput` gesture handlers in `CameraOverlayCanvas`. Also ensure both `detectDragGestures` and `DrawScope` read the same authoritative source frame dimensions.
- **Rationale**: Calibration corner coordinates (`HomographyCalibration.imageCornersPx` and `editingCornersPx`) are stored in upright camera image pixel space (`[0..frameWidthPx, 0..frameHeightPx]`), independent of the on-screen viewport size. Because `PreviewView` uses `PreviewView.ScaleType.FIT_CENTER`, its rendered image rectangle inside any container `(W_canvas, H_canvas)` is determined by:
  $$\text{scale} = \min\left(\frac{W_{\text{canvas}}}{W_{\text{frame}}}, \frac{H_{\text{canvas}}}{H_{\text{frame}}}\right), \quad \text{offsetX} = \frac{W_{\text{canvas}} - W_{\text{frame}} \cdot \text{scale}}{2}, \quad \text{offsetY} = \frac{H_{\text{canvas}} - H_{\text{frame}} \cdot \text{scale}}{2}$$
  When the container expands from the split-screen viewport to the full-screen viewport (and shrinks back on `"Confirm Quad"`), `scale`, `offsetX`, and `offsetY` automatically adjust to match `PreviewView`'s new `FIT_CENTER` bounds, guaranteeing zero visual drift relative to physical floor markers (`FR-005`, `SC-003`).
- **Alternatives Considered**:
  - *Using `PreviewView.ScaleType.FILL_CENTER` (center-crop)*: Rejected because center-cropping clips the top/bottom or left/right edges of the wide-angle camera field of view depending on container aspect ratio, hiding floor markers near the perimeter.

### 3. Floating Calibration Action Controls & Layout Alignment
- **Decision**: Remove the inline `if (telemetry.isRecalibrating)` button branch from `TelemetryHudPanel` and place calibration controls in a semi-transparent floating bottom overlay card (`CalibrationOverlayBar`) inside the full-screen camera `Box` when `telemetry.isRecalibrating == true`. Include:
  - Status/validation text (`telemetry.alertMessage` or default instruction `"Drag P0..P3 handles to floor corners, then tap Confirm Quad."`), highlighted in coral/amber if a validation error occurs (`!HomographyMath.isStrictlyConvexQuad(editingCornersPx)`).
  - Three evenly spaced action buttons: `"Reset"` (resets corners to default inset rectangle), `"Cancel"` (exits recalibration mode and restores previous saved corners), and `"Confirm Quad"` (validates convexity, saves calibration, and exits full-screen mode).
- **Rationale**: Previously, `TelemetryHudPanel` tried to squeeze `"Confirm Quad"`, `"Reset"`, and `"Connect BLE"`/`"Disconnect"` alongside the `State` and `Thermal` labels in a single narrow row, causing severe text wrapping and button misalignment. Moving calibration actions to a dedicated floating overlay in full-screen mode gives the buttons plenty of horizontal room while keeping `"Recalibrate Floor"` and `"Connect BLE"` cleanly aligned in normal mode (`FR-003`, `FR-004`, `SC-002`).
- **Alternatives Considered**:
  - *Only providing `"Confirm Quad"` and `"Reset"` without `"Cancel"`*: Adding `"Cancel"` (wired to `ControllerIntent.ToggleRecalibrateClicked`, which already reverts `_editingCornersPx` to `_calibration.value.imageCornersPx` and sets `isRecalibrating = false`) lets users back out of accidental recalibration taps without overwriting their saved calibration.
