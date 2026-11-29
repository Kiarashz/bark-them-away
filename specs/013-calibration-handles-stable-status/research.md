# Phase 0 Research: Unobstructed Calibration Handles & Fixed-Height Status Layout (`013-calibration-handles-stable-status`)

**Date**: 2026-11-28  
**Spec**: [spec.md](spec.md)

## Research Decisions & Technical Rationale

### 1. Docked Below-Camera Calibration Control Panel vs. Floating Overlay

- **Decision**: Move `CalibrationOverlayBar` out of the `Box(Modifier.weight(1f))` camera preview container in `ControllerScreen.kt` and render it in the outer `Column` directly **below** the camera preview when `telemetry.isRecalibrating == true` (replacing `TelemetryHudPanel` in the split layout, styled as a docked bottom surface `RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)`).
- **Rationale**:
  - Previously, `CalibrationOverlayBar` sat inside the camera `Box` with `.align(Alignment.BottomCenter)`. On a portrait screen, the bar covered the bottom ~25–30% of the camera image—directly obscuring `B2` and `B3` at their default `0.85 * frameHeight` positions and completely blocking drags toward `1.0 * frameHeight`.
  - Docking `CalibrationOverlayBar` below `Box(Modifier.weight(1f))` guarantees `0%` overlap over the live `PreviewView` and `CameraOverlayCanvas` at every resolution and screen ratio. Meanwhile, because the full `TelemetryHudPanel` (Emergency Stop button, Mode Switch, Telemetry card, Manual Drive sliders) is still hidden during calibration, the calibration camera viewport remains substantially larger than in normal operating mode.
  - Because `CameraOverlayCanvas` already uses `CameraViewportMapper` (`FIT_CENTER`) to map upright camera image coordinates into whatever `Canvas` dimensions are allocated, moving `CalibrationOverlayBar` below `Box(Modifier.weight(1f))` preserves exact `0%` visual drift when confirming and returning to normal mode.
- **Alternatives Considered**:
  - *Translucent floating overlay or top-docked bar*: Rejected because a top-docked bar would instead hide `B0` and `B1`, and a translucent bottom bar would still intercept touch drag gestures when grabbing `B2`/`B3`.
  - *Collapsible / minimize button on the floating bar*: Rejected because it adds extra taps and still breaks direct drag gestures to the bottom corners when expanded.

---

### 2. Fixed-Height Prioritized Bottom Status Slot (`HudStatusBannerFormatter`)

- **Decision**: Consolidate the three conditional bottom status blocks in `TelemetryHudPanel.kt` (`TRACKING_LOST` row, `BOUNDARY FAULT` row, and unbounded `telemetry.alertMessage?.let { Text(...) }`) into one permanent, fixed-height status slot (`Modifier.fillMaxWidth().height(38.dp)`) backed by a pure-Kotlin `HudStatusBannerFormatter.resolve(telemetry: TelemetrySnapshot): HudStatusBannerState`.
  - **Priority Order**:
    1. `FAULT` (`telemetry.isOutOfBoundsFault || telemetry.robotPose?.isWithinBounds == false`): `"BOUNDARY FAULT: Robot outside safe drive boundary"`
    2. `WARNING` (`telemetry.systemState == SystemState.TRACKING_LOST`): `"TRACKING LOST — Motors [0, 0] • Re-acquiring Tag"` + trailing badge `"E-Stop in %.1fs"`
    3. `INFO` (`!telemetry.alertMessage.isNullOrBlank()`): `telemetry.alertMessage.trim()`
    4. `IDLE`: `"Ready"`
  - **Text Bounds**: Primary text uses `maxLines = 2`, `lineHeight = 14.sp`, `overflow = TextOverflow.Ellipsis`; optional trailing countdown badge uses `maxLines = 1`, `softWrap = false`.
- **Rationale**:
  - Previously, `TelemetryHudPanel` added/removed up to 3 separate blocks and allowed `alertMessage` to wrap to arbitrary line counts. Every tracking-lost oscillation added ~`55–80 dp` to `TelemetryHudPanel`, compressing the `Box(Modifier.weight(1f))` camera pane and making the screen jump up and down.
  - A permanent `38.dp` container with deterministic priority resolution and `maxLines = 2` holds every alert, countdown, and fault cleanly inside a constant pixel height (`0 px` delta between empty, short, long, or fault states).
- **Alternatives Considered**:
  - *Keeping 3 separate conditional rows with fixed spacer placeholders*: Rejected because reserving empty vertical space for all 3 rows simultaneously would permanently waste ~`90 dp` of camera height.
  - *Scrolling marquee / scrollable alert box*: Harder to read safety-critical countdowns at a glance.

---

### 3. Secondary Dynamic Text Bounding (`CalibrationOverlayBar` & Point B Mode Subtext)

- **Decision**:
  1. In `CalibrationOverlayBar`, fix the status message `Text` to `minLines = 2`, `maxLines = 2`, `lineHeight = 15.sp`, `overflow = TextOverflow.Ellipsis` so long capture/error messages never resize the calibration dock or bounce the calibration camera pane.
  2. In `TelemetryHudPanel` Point B Mode switch bar, constrain `modeSubtext` to `maxLines = 1`, `softWrap = false`, `overflow = TextOverflow.Ellipsis` so cat-locked + long sound-track suffixes (`"• 🔊 100% vacuum-cleaner-2.mp3 (15s holdover)"`) never wrap onto a second line and trigger subtle height jumps.
- **Rationale**:
  - Fixes both primary and secondary sources of vertical reflow in both operating modes, ensuring `0 px` camera viewport jitter across every state transition (`SC-002`, `SC-003`).
- **Alternatives Considered**:
  - *Leaving `modeSubtext` unbounded*: Would still cause a 1-line layout jump whenever a cat enters view and triggers a long `.mp3` filename suffix.
