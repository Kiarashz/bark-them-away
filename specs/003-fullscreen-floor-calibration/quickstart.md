# Quickstart & Validation Guide: Full-Screen Camera View for Floor Calibration

**Feature**: `003-fullscreen-floor-calibration`  
**Date**: 2026-11-07

## 1. Automated Unit Test Verification

Run the JVM unit test suite (including `CameraViewportMapperTest` for zero-drift `FIT_CENTER` coordinate projection across split-screen and full-screen viewports, and `ControllerViewModelRecalibrateTest` for recalibration state transitions, motor cutoff, reset, cancel, and convexity validation):

```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
.\gradlew.bat testDebugUnitTest --no-daemon
```

**Expected Outcome**:
- All unit test suites pass (`BUILD SUCCESSFUL`).

---

## 2. Build & Install Debug APK on Google Pixel 7 Pro

```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
.\gradlew.bat installDebug --no-daemon
```

---

## 3. End-to-End Field Validation Scenarios

### Scenario A: Full-Screen Expansion on `"Recalibrate Floor"` (`US1` / `FR-001`, `FR-002`, `SC-001`)
1. Launch the app on the Google Pixel 7 Pro.
2. Observe the normal split-screen layout (live camera view on top, `TelemetryHudPanel` on bottom) and verify `"Recalibrate Floor"` and `"Connect BLE"` are cleanly aligned in the HUD row (`FR-004`).
3. Tap **`"Recalibrate Floor"`**.
4. Verify that the bottom `TelemetryHudPanel` (Emergency Stop button, telemetry box, manual drive sliders) immediately disappears and the live camera feed expands to fill the entire screen with the dashed cyan calibration quad, interior perspective grid, and 4 corner handles (`P0..P3`).

### Scenario B: Dragging Handles, Resetting, and Confirming in Full-Screen Mode (`US2` / `FR-003`, `FR-006`, `FR-007`)
1. While in full-screen recalibration mode, verify the compact floating bar at the bottom of the screen shows `"Reset"`, `"Cancel"`, and `"Confirm Quad"` cleanly aligned on a single row (`SC-002`).
2. Drag each of the 4 corner handles (`P0`, `P1`, `P2`, `P3`) to 4 physical markers/landmarks on the floor.
3. Tap **`"Reset"`** $\to$ verify all 4 handles immediately snap back to the default inset rectangle while remaining in full-screen recalibration mode.
4. Drag a handle across an opposite edge to create a self-intersecting (bowtie) quad and tap **`"Confirm Quad"`** $\to$ verify the quad outlines turn red, full-screen recalibration mode remains active, and the floating bar displays the convexity validation message (`FR-007`).
5. Drag the 4 handles back onto the 4 physical floor markers to form a valid convex quad and tap **`"Confirm Quad"`**.
6. Verify the app saves the calibration, exits full-screen mode, and restores the bottom `TelemetryHudPanel` (`FR-006`).

### Scenario C: Zero-Drift Alignment Between Full-Screen and Split-Screen Views (`US3` / `FR-005`, `SC-003`)
1. After tapping **`"Confirm Quad"`** in Scenario B, inspect the locked cyan calibration quad in the normal split-screen camera viewport.
2. Verify that all 4 corners (`P0..P3`) still sit directly on top of the exact same 4 physical floor markers chosen during full-screen calibration.
3. Tap **`"Recalibrate Floor"`** again $\to$ verify the 4 draggable handles in full-screen mode open at those exact same 4 physical floor marker positions.
