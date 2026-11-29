# Quickstart & Validation Guide: Consistent Thermal Status Layout (`012-consistent-thermal-badge`)

**Date**: 2026-11-28  
**Spec**: [spec.md](spec.md)  
**Plan**: [plan.md](plan.md)

## 1. Automated Verification (JVM Unit Tests & Debug Build)

Run all JVM unit tests and build the debug APK:

```powershell
.\gradlew.bat testDebugUnitTest assembleDebug
```

### Automated Test Coverage
- **`ThermalStatusFormatterTest`** (`app/src/test/java/com/example/robotjcontrolerfixedcamera_as/thermal/ThermalStatusFormatterTest.kt`):
  - Verifies `ThermalStatusFormatter.format(...)` maps levels `< 3` (`-1, 0, 1, 2`) to `"Thermal: OK"` (`isThrottled = false`) and levels `>= 3` (`3, 4, 5, 6`) to `"Thermal: Throttled"` (`isThrottled = true`).
  - Verifies consistent single-line format (no newline characters, concise length) and exact threshold parity with `ThermalAdaptationManager`.
- **Regression Suites**:
  - `ThermalAdaptationManagerTest` confirms `960×720`, `15 FPS`, and ROI thermal throttling behavior remains unchanged.
  - All existing ViewModel, vision, homography, control, and BLE suites pass with zero regressions.

---

## 2. On-Device Portrait Layout Verification

1. **Normal State Alignment (`US2`, `SC-002`, `SC-003`)**:
   - Launch the app on a portrait Android phone (`360–412 dp` width) and connect to the robot so state shows `READY_CALIBRATED`.
   - Confirm Row 1 shows `State: READY_CALIBRATED` on the left and a crisp single-line green pill `Thermal: OK` on the right; Row 2 shows `BLE: ...` on the left and `Recalibrate Floor` + `Disconnect` on the right with zero wrapping or crowding.
2. **Throttled State Layout Stability (`US1`, `SC-001`, `SC-004`)**:
   - Simulate or trigger severe thermal state (`adb shell cmd thermalservice override-status 3` on Android 10+ devices, then reset with `adb shell cmd thermalservice reset`).
   - **Expected**:
     - Badge updates cleanly to single-line orange-red `Thermal: Throttled`.
     - **0 px** shift in `TelemetryHudPanel` height and **0 px** shrinkage or upward push of the live camera footage pane.
     - Underlying thermal mitigation (`960×720`, `15 FPS`, ROI crop) still engages normally.
3. **Font Scale Check (`FR-005`, `Edge Cases`)**:
   - Set Android Display font size to `Large` (`~1.3x`) and repeat steps 1–2; verify the thermal badge stays single-line with zero vertical letter stacking.
