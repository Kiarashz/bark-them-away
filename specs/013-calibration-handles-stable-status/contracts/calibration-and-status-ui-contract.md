# Interface & UI Contract: Unobstructed Calibration Handles & Fixed-Height Status Layout (`013-calibration-handles-stable-status`)

**Date**: 2026-11-28  
**Spec**: [spec.md](spec.md)  
**Data Model**: [data-model.md](data-model.md)

## 1. Pure-Kotlin Status Formatter Contract (`HudStatusBannerFormatter`)

Located at `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/HudStatusBannerFormatter.kt`:

```kotlin
enum class HudStatusSeverity {
    IDLE,
    INFO,
    WARNING,
    FAULT
}

data class HudStatusBannerState(
    val primaryText: String,
    val trailingBadgeText: String? = null,
    val severity: HudStatusSeverity = HudStatusSeverity.IDLE
)

object HudStatusBannerFormatter {
    const val DEFAULT_IDLE_TEXT = "Ready"
    const val BOUNDARY_FAULT_TEXT = "BOUNDARY FAULT: Robot outside safe drive boundary"
    const val TRACKING_LOST_TEXT = "TRACKING LOST — Motors [0, 0] • Re-acquiring Tag"

    fun resolve(telemetry: TelemetrySnapshot): HudStatusBannerState
}
```

**Guaranteed Invariants**:
- Pure Kotlin with zero Android UI dependencies so JVM unit tests deterministically verify priority precedence (`FAULT > WARNING > INFO > IDLE`) and countdown formatting (Constitution Principle V).
- Always returns a non-blank `primaryText`.

---

## 2. Non-Overlapping Calibration Dock Contract (`ControllerScreen.kt`)

- In `ControllerScreen`:
  - The upper `Box(modifier = Modifier.weight(1f).fillMaxWidth())` contains ONLY the `PreviewView`, `CameraOverlayCanvas`, and compact top zoom/tag badge (`Alignment.TopCenter`)—and NO bottom calibration overlay bar.
  - Immediately below `Box(Modifier.weight(1f))` inside the outer `Column`:
    - If `telemetry.isRecalibrating == true`, render `CalibrationOverlayBar` as a full-width docked bottom surface (`RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)`).
    - Else, render `TelemetryHudPanel`.
  - `EmergencyStopModal` renders at the root whenever `telemetry.systemState == SystemState.EMERGENCY_STOP` in both modes.
- Inside `CalibrationOverlayBar`:
  - Status `Text` uses `minLines = 2`, `maxLines = 2`, `lineHeight = 15.sp`, `overflow = TextOverflow.Ellipsis` so long capture/error messages never shift the dock height or calibration camera viewport.
- **Result**: `B0`–`B3` handles (including bottom handles dragged to `y = frameHeightPx`) have `0%` overlap and `0%` touch occlusion (`SC-001`, `SC-003`, `SC-004`).

---

## 3. Fixed-Height Bottom Status Slot Contract (`TelemetryHudPanel.kt`)

- Replace the three separate conditional blocks (`TRACKING_LOST` row, `BOUNDARY FAULT` row, and unbounded `alertMessage` `Text`) with one permanent fixed-height container:
  - `Row` / `Box` with `Modifier.fillMaxWidth().height(38.dp)` and `RoundedCornerShape(6.dp)`, `padding(horizontal = 10.dp, vertical = 4.dp)`, `verticalAlignment = Alignment.CenterVertically`.
  - Background & text colors determined by `HudStatusBannerFormatter.resolve(telemetry).severity`:
    - `FAULT`: background `Color(0xFF5D1010)`, text `Color(0xFFFF8A80)`, `FontWeight.Bold`
    - `WARNING`: background `Color(0xFF4E342E)`, primary text `Color(0xFFFFD54F)` (`FontWeight.Bold`), trailing badge `Color(0xFFFFAB91)` (`FontWeight.Bold`, `maxLines = 1`, `softWrap = false`)
    - `INFO`: background `Color(0xFF1A1A1A)`, text `Color(0xFFFFB74D)`, `FontWeight.Medium`
    - `IDLE`: background `Color(0xFF1A1A1A)`, text `Color(0xFF9E9E9E)`, `FontWeight.Normal`
  - Primary `Text`: `maxLines = 2`, `lineHeight = 14.sp`, `overflow = TextOverflow.Ellipsis`, `modifier = Modifier.weight(1f)`.
- In the Point B Mode switch bar:
  - `modeSubtext` `Text` uses `maxLines = 1`, `softWrap = false`, `overflow = TextOverflow.Ellipsis` so dynamic cat/repellent-track messages never grow the row height.
- **Result**: `0 px` height delta across all transitions between idle, info alerts, long tracking-lost countdowns, and boundary faults (`SC-002`).
