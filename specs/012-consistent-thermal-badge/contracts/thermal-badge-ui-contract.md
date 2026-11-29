# Interface & UI Contract: Consistent Thermal Status Layout (`012-consistent-thermal-badge`)

**Date**: 2026-11-28  
**Spec**: [spec.md](spec.md)  
**Data Model**: [data-model.md](data-model.md)

## 1. Pure-Kotlin Formatter Contract (`ThermalStatusFormatter`)

Located at `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/thermal/ThermalStatusFormatter.kt`:

```kotlin
data class ThermalBadgeState(
    val label: String,
    val isThrottled: Boolean
)

object ThermalStatusFormatter {
    const val SEVERE_THERMAL_THRESHOLD = 3 // Matches PowerManager.THERMAL_STATUS_SEVERE
    const val LABEL_OK = "Thermal: OK"
    const val LABEL_THROTTLED = "Thermal: Throttled"

    fun format(thermalStatusLevel: Int): ThermalBadgeState
}
```

**Guaranteed Invariants**:
- Pure Kotlin with zero Android runtime calls so JVM unit tests verify all status levels deterministically (Constitution Principle V).
- Threshold `SEVERE_THERMAL_THRESHOLD = 3` matches `ThermalAdaptationManager.onThermalStatusChanged` (`thermalStatus >= PowerManager.THERMAL_STATUS_SEVERE`).
- Returned `label` never contains newlines and never changes line count between states.

---

## 2. `TelemetryHudPanel` Two-Row Header Contract

Located at `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/ui/TelemetryHudPanel.kt`:

### Row 1 — State & Thermal Status Badge
- Container: `Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically)`
- Left (`State` label):
  - `Text("State: ${telemetry.systemState.name}", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(end = 8.dp))`
- Right (`Thermal` pill):
  - Computed via `ThermalStatusFormatter.format(telemetry.thermalStatusLevel)`
  - `Text(text = badge.label, maxLines = 1, softWrap = false, overflow = TextOverflow.Clip, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, ...)`
  - Padding: `horizontal = 8.dp, vertical = 2.dp`, shape `RoundedCornerShape(6.dp)`
  - Colors:
    - `!badge.isThrottled`: text `Color(0xFF81C784)`, background `Color(0x224CAF50)`
    - `badge.isThrottled`: text `Color(0xFFFF7043)`, background `Color(0x44FF5722)`

### Row 2 — BLE Status & Session Action Buttons
- Container: `Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically)`
- Left (`BLE` label):
  - `Text("BLE: ${telemetry.bleDeviceName ?: "Disconnected"}", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(end = 8.dp))`
- Right (Action buttons):
  - `Recalibrate Floor` (`height = 32.dp`) + `Connect BLE` / `Cancel...` / `Disconnect` (`height = 32.dp`), `horizontalArrangement = Arrangement.spacedBy(8.dp)`.

### Height & Viewport Stability Guarantee (`SC-001`, `SC-002`, `SC-003`)
- Both Row 1 and Row 2 have fixed `1`-line text heights regardless of `thermalStatusLevel` or `SystemState`.
- Transitioning `thermalStatusLevel` between `< 3` and `>= 3` results in **0 px** change to `TelemetryHudPanel` height and **0 px** change to the upper `Box(Modifier.weight(1f))` camera preview viewport.
- All existing HUD elements (Emergency Stop button, Mode Switch bar, Telemetry readout card, Manual Drive sliders, Tracking Lost / Boundary Fault / Alert banners, and Emergency Stop modal) and `ThermalAdaptationManager` policies remain unchanged.
