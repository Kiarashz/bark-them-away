# Phase 0 Research: Consistent Thermal Status Layout (`012-consistent-thermal-badge`)

**Date**: 2026-11-28  
**Spec**: [spec.md](spec.md)

## Research Decisions & Technical Rationale

### 1. Root Cause Analysis & Two-Row Full-Width Status Header Layout

- **Decision**: Split the upper status header inside `TelemetryHudPanel.kt` into two dedicated full-width rows instead of squeezing `State` + thermal badge into a narrow `Modifier.weight(1f)` column beside two action buttons:
  - **Row 1 (System State + Thermal Badge)**: Full-width `Row(Modifier.fillMaxWidth(), SpaceBetween, CenterVertically)` containing `State: <SystemState>` on the left (`Modifier.weight(1f)`, `maxLines = 1`, `TextOverflow.Ellipsis`) and the fixed single-line thermal badge on the right (`maxLines = 1`, `softWrap = false`).
  - **Row 2 (BLE Status + Session Buttons)**: Full-width `Row(Modifier.fillMaxWidth(), SpaceBetween, CenterVertically)` containing `BLE: <Device|Disconnected>` on the left (`Modifier.weight(1f)`, `maxLines = 1`, `TextOverflow.Ellipsis`) and `Recalibrate Floor` + `Connect BLE`/`Cancel...`/`Disconnect` buttons on the right.
- **Rationale**:
  - Previously, on a `360–412 dp` portrait phone with `24 dp` horizontal outer padding, the two action buttons (`Recalibrate Floor` + `Connect BLE`) consumed ~`210 dp`, leaving only ~`126–170 dp` for `State: READY_CALIBRATED` + the thermal badge. Because `"State: READY_CALIBRATED"` alone needs ~`130 dp`, even `"Thermal: OK"` looked cramped, and `"THERMAL THROTTLE (720p•15FPS•ROI)"` had nearly `0 dp` remaining width—forcing Jetpack Compose to wrap it vertically character-by-character / word-by-word into 6–10 tall lines. That expanded `TelemetryHudPanel` vertically and compressed the upper `Box(Modifier.weight(1f))` camera preview pane.
  - Giving Row 1 the full ~`336–388 dp` width guarantees ample horizontal room for both the longest `SystemState` (`READY_CALIBRATED` / `EMERGENCY_STOP`) and `"Thermal: Throttled"` on one line even at elevated font scales, while eliminating any vertical height shift between normal and throttled states (`SC-001`).
- **Alternatives Considered**:
  - *Keeping a single shared row with `maxLines = 1` + `Ellipsis`*: Rejected because `"State: READY_CALIBRATED"` + buttons would still clip or truncate the thermal badge itself down to `"Th..."` on 360 dp phones.
  - *Removing `"Thermal: OK"` when normal and only showing a banner when throttled*: Rejected because showing/hiding a badge or banner changes HUD height (violating `SC-001`), and the user explicitly requested keeping the thermal text consistent.

---

### 2. Consistent Single-Line Thermal Badge Formatting

- **Decision**: Standardize the thermal badge text to a concise `"Thermal: <Status>"` pattern with identical typography (`11.sp`, `FontWeight.SemiBold`), padding (`horizontal = 8.dp, vertical = 2.dp`), `maxLines = 1`, and `softWrap = false` across both states:
  - Normal (`thermalStatusLevel < PowerManager.THERMAL_STATUS_SEVERE`): `"Thermal: OK"` — green text (`Color(0xFF81C784)`) on translucent green pill (`Color(0x224CAF50)`).
  - Throttled (`thermalStatusLevel >= PowerManager.THERMAL_STATUS_SEVERE`): `"Thermal: Throttled"` — warm orange-red text (`Color(0xFFFF7043)`) on translucent orange-red pill (`Color(0x44FF5722)`).
- **Rationale**:
  - `"Thermal: OK"` and `"Thermal: Throttled"` share the exact same prefix, structure, single-line height, font size (`11.sp`), and pill padding, preventing any vertical or stylistic discrepancy (`FR-001`, `FR-002`).
  - Moving verbose implementation details (`720p•15FPS•ROI`) out of the badge eliminates multi-line overflow while keeping immediate color and label contrast (`SC-004`).
- **Alternatives Considered**:
  - *Putting `THERMAL: 720p/15FPS` in the badge*: Still longer and inconsistent in format vs. `"Thermal: OK"`.
  - *Fixed pixel width box on the badge*: Brittle under user accessibility font scaling; natural intrinsic width on a dedicated full-width row with `maxLines = 1, softWrap = false` adapts cleanly to font size without wrapping or height changes.

---

### 3. Pure-Kotlin Presentation Formatter (`ThermalStatusFormatter`)

- **Decision**: Extract `ThermalBadgeState(label: String, isThrottled: Boolean)` and `ThermalStatusFormatter.format(thermalStatusLevel: Int)` into `app/src/main/java/com/example/robotjcontrolerfixedcamera_as/thermal/ThermalStatusFormatter.kt` using `SEVERE_THERMAL_THRESHOLD = PowerManager.THERMAL_STATUS_SEVERE` (`3`), so formatting logic is 100% deterministic and unit-tested on the JVM without Android Compose UI or `PowerManager` mocks.
- **Rationale**:
  - Complies directly with Constitution Principle V (Verification-First & Hardware-Decoupled Testability) and keeps `TelemetryHudPanel` declarative and clean.
  - Note: In Android JVM unit tests (`android.os.PowerManager.THERMAL_STATUS_SEVERE` is an `Int` compile-time constant `3` in Android SDK stubs), referencing `3` (matching `PowerManager.THERMAL_STATUS_SEVERE`) guarantees zero runtime Android stub issues on plain JVM tests.
- **Alternatives Considered**:
  - *Keeping string formatting inline inside Compose `TelemetryHudPanel.kt`*: Harder to unit test on JVM without Robolectric/Compose UI test harness.
