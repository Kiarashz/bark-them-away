# Quickstart & Validation Guide: Unobstructed Calibration Handles & Fixed-Height Status Layout (`013-calibration-handles-stable-status`)

**Date**: 2026-11-28  
**Spec**: [spec.md](spec.md)  
**Plan**: [plan.md](plan.md)

## 1. Automated Verification (JVM Unit Tests & Debug Build)

Run all JVM unit tests and build the debug APK:

```powershell
.\gradlew.bat testDebugUnitTest assembleDebug
```

### Automated Test Coverage
- **`HudStatusBannerFormatterTest`** (`app/src/test/java/com/example/robotjcontrolerfixedcamera_as/ui/HudStatusBannerFormatterTest.kt`):
  - Verifies priority precedence: `FAULT` > `WARNING` (`TRACKING_LOST`) > `INFO` (`alertMessage`) > `IDLE` (`"Ready"`).
  - Verifies tracking-lost countdown formatting (`"E-Stop in 2.4s"`), blank alert fallback to `IDLE`, and trimmed alert text.
- **Existing Regression Suites**:
  - `CameraViewportMapperTest`, `ControllerViewModelRecalibrateTest`, `ControllerViewModelAutoCalibrateTest`, `OpticalWatchdogTest`, and `ThermalStatusFormatterTest` confirm zero regression in spatial coordinate mapping, calibration state, watchdog alerts, and thermal badge stability.

---

## 2. On-Device UI Validation Scenarios

### Scenario A — Unobstructed Calibration Handles `B0`–`B3` (`US1`, `SC-001`, `SC-004`)
1. Tap **`Recalibrate Floor`** to enter calibration mode.
2. **Expected**:
   - `CalibrationOverlayBar` is docked cleanly **below** the live camera viewport—never floating on top of the camera image.
   - All 4 handles (`B0`, `B1`, `B2`, `B3`) are 100% visible with zero overlap.
   - Touch and drag `B2` and `B3` all the way to the bottom corners of the camera preview and verify smooth, unobstructed tracking.
   - Trigger a long calibration error message (e.g., enter `1.0` cm or cover tag during `Auto-Calibrate`) and verify the calibration dock height and camera preview remain steady.
   - Tap **`Confirm`** and verify the locked boundary polygon in normal view sits on the exact same floor spots (`0%` drift).

### Scenario B — Zero Screen Jumping on Tracking Lost & Long Status Text (`US2`, `US3`, `SC-002`)
1. Connect BLE, tap a Point B inside the safe drive boundary to start navigation.
2. Repeatedly cover and uncover the robot's ArUco tag with your hand so the app alternates between `NAVIGATING` and `TRACKING_LOST` (long recovery message + countdown) several times in a row.
3. Also test moving the robot outside the safe drive boundary (`FAULT`) and triggering long cat/alert status strings (`INFO`).
4. **Expected**:
   - The bottom status slot stays a constant `38 dp` height across empty (`Ready`), info, tracking-lost, and boundary-fault states.
   - Long messages truncate cleanly at 2 lines with `...` instead of expanding the panel.
   - The live camera preview pane above does **not** shrink, expand, or jump up and down across any transition.
