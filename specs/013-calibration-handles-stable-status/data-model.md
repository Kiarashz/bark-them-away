# Phase 1 Data Model: Unobstructed Calibration Handles & Fixed-Height Status Layout (`013-calibration-handles-stable-status`)

**Date**: 2026-11-28  
**Spec**: [spec.md](spec.md)  
**Research**: [research.md](research.md)

## Presentation Entities & Invariants

*(No persistent storage schema, domain entity, BLE packet format, or vision algorithm changes are introduced by this feature.)*

### 1. `HudStatusSeverity` (Enum)
Visual severity tier for the fixed-height bottom status region in `TelemetryHudPanel`.

| Value | Trigger Condition | Visual Accent |
| :--- | :--- | :--- |
| `FAULT` | `telemetry.isOutOfBoundsFault || telemetry.robotPose?.isWithinBounds == false` | High-contrast dark red container (`#5D1010`), light red text (`#FF8A80`) |
| `WARNING` | `telemetry.systemState == SystemState.TRACKING_LOST` (when no `FAULT`) | Warm dark amber-brown container (`#4E342E`), bright amber text (`#FFD54F`) + countdown badge (`#FFAB91`) |
| `INFO` | `!telemetry.alertMessage.isNullOrBlank()` (when no `FAULT` / `WARNING`) | Subtle dark container (`#1A1A1A`), amber-orange text (`#FFB74D`) |
| `IDLE` | None of the above active | Subtle dark container (`#1A1A1A`), muted gray text (`#9E9E9E`) |

---

### 2. `HudStatusBannerState` (Presentation Value Object)
Immutable snapshot rendered inside the permanent fixed-height status slot.

| Field | Type | Constraints |
| :--- | :--- | :--- |
| `primaryText` | `String` | Non-blank string; bounded in UI to `maxLines = 2`, `TextOverflow.Ellipsis` |
| `trailingBadgeText` | `String?` | Optional single-line countdown badge (`"E-Stop in %.1fs"` in `TRACKING_LOST`); `null` otherwise |
| `severity` | `HudStatusSeverity` | `FAULT`, `WARNING`, `INFO`, or `IDLE` |

---

### 3. `HudStatusBannerFormatter` (Pure-Kotlin Priority Resolver)
Stateless formatter mapping `TelemetrySnapshot` → `HudStatusBannerState`.

**Priority Precedence**:
1. `FAULT`: `isOutOfBoundsFault || robotPose?.isWithinBounds == false` → `primaryText = "BOUNDARY FAULT: Robot outside safe drive boundary"`, `trailingBadgeText = null`
2. `WARNING`: `systemState == TRACKING_LOST` → `primaryText = "TRACKING LOST — Motors [0, 0] • Re-acquiring Tag"`, `trailingBadgeText = "E-Stop in %.1fs".format(trackingLostRemainingMs.coerceAtLeast(0L) / 1000.0)`
3. `INFO`: `!alertMessage.isNullOrBlank()` → `primaryText = alertMessage.trim()`, `trailingBadgeText = null`
4. `IDLE`: fallback → `primaryText = "Ready"`, `trailingBadgeText = null`

---

### 4. Layout Geometry Invariants

| Mode | Container Structure | Camera Viewport Guarantee |
| :--- | :--- | :--- |
| **Calibration Mode** (`isRecalibrating = true`) | Outer `Column`: `Box(Modifier.weight(1f))` above `CalibrationOverlayBar` (docked below, never inside `Box`) | `0%` visual/touch occlusion on `B0`–`B3`; status text fixed at `minLines = 2, maxLines = 2` (`0 px` dock height jump) |
| **Normal Operating Mode** (`isRecalibrating = false`) | Outer `Column`: `Box(Modifier.weight(1f))` above `TelemetryHudPanel` | `modeSubtext` fixed at `maxLines = 1`; bottom status slot fixed at `38.dp` (`maxLines = 2`) → `0 px` panel height delta across all status/fault transitions |
| **Emergency Stop** (`systemState == EMERGENCY_STOP`) | Centered modal `EmergencyStopModal` rendered regardless of `isRecalibrating` | Modal overlays without mutating underlying panel/viewport heights |
