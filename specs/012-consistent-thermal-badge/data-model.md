# Phase 1 Data Model: Consistent Thermal Status Layout (`012-consistent-thermal-badge`)

**Date**: 2026-11-28  
**Spec**: [spec.md](spec.md)  
**Research**: [research.md](research.md)

## Presentation Entities & Invariants

*(No persistent storage schema, domain model, BLE protocol, or thermal throttling threshold changes are introduced by this feature.)*

### 1. `ThermalBadgeState` (Presentation Value Object)

Represents the single-line thermal indicator rendered in the `TelemetryHudPanel` status header.

| Field | Type | Constraints / Values |
| :--- | :--- | :--- |
| `label` | `String` | Strictly `"Thermal: OK"` when `!isThrottled`; strictly `"Thermal: Throttled"` when `isThrottled` |
| `isThrottled` | `Boolean` | `true` iff `thermalStatusLevel >= SEVERE_THERMAL_THRESHOLD` (`3`) |

---

### 2. `ThermalStatusFormatter` (Pure-Kotlin Formatter)

Stateless formatter mapping `TelemetrySnapshot.thermalStatusLevel` to `ThermalBadgeState`.

| Input `thermalStatusLevel` | Android Meaning | `ThermalBadgeState.isThrottled` | `ThermalBadgeState.label` |
| :--- | :--- | :--- | :--- |
| `< 0` | Unknown / uninitialized | `false` | `"Thermal: OK"` |
| `0` | `THERMAL_STATUS_NONE` | `false` | `"Thermal: OK"` |
| `1` | `THERMAL_STATUS_LIGHT` | `false` | `"Thermal: OK"` |
| `2` | `THERMAL_STATUS_MODERATE` | `false` | `"Thermal: OK"` |
| `3` | `THERMAL_STATUS_SEVERE` | `true` | `"Thermal: Throttled"` |
| `4` | `THERMAL_STATUS_CRITICAL` | `true` | `"Thermal: Throttled"` |
| `5` | `THERMAL_STATUS_EMERGENCY` | `true` | `"Thermal: Throttled"` |
| `6+` | `THERMAL_STATUS_SHUTDOWN` | `true` | `"Thermal: Throttled"` |

---

### 3. `StatusHeaderLayoutInvariants` (UI Geometry Rules)

- **Row 1 (State + Thermal Badge)**:
  - Left slot (`Modifier.weight(1f)`): `State: <SystemState>`, `maxLines = 1`, `softWrap = false`, `overflow = TextOverflow.Ellipsis`.
  - Right slot (intrinsic width): `ThermalBadgeState.label`, `maxLines = 1`, `softWrap = false`, fixed font size (`11.sp`) and uniform pill padding (`horizontal = 8.dp, vertical = 2.dp`) in both normal and throttled states.
- **Row 2 (BLE + Header Actions)**:
  - Left slot (`Modifier.weight(1f)`): `BLE: <Device|Disconnected>`, `maxLines = 1`, `overflow = TextOverflow.Ellipsis`.
  - Right slot: `Recalibrate Floor` + `Connect BLE` / `Cancel...` / `Disconnect` (`32.dp` fixed button height).
- **Height Invariance**: Switching between `"Thermal: OK"` and `"Thermal: Throttled"` alters zero vertical constraints, producing `0 dp` / `0 px` change in `TelemetryHudPanel` height and `0%` change in the upper camera preview `Box(Modifier.weight(1f))`.
