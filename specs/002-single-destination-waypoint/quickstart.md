# Quickstart & Validation Guide: Direct Tap-to-Drive Navigation

**Feature**: `002-single-destination-waypoint`  
**Date**: 2026-11-07

## 1. Automated Unit Test Verification

Run the JVM unit test suite (including new tap-to-drive validation, implied Point A assignment, mid-transit retargeting, and rejection message tests):

```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
.\gradlew.bat testDebugUnitTest --no-daemon
```

**Expected Outcome**:
- All unit test suites pass (`BUILD SUCCESSFUL`), including `ControllerViewModelTapToDriveTest` and `SystemStateMachineTest`.

---

## 2. Build & Install Debug APK on Google Pixel 7 Pro

```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
.\gradlew.bat installDebug --no-daemon
```

---

## 3. End-to-End Field Validation Scenarios

### Scenario A: Toolbar Simplification Check (`US1` / `FR-001`)
1. Launch the app on the Google Pixel 7 Pro.
2. Verify that `"Set Point A"`, `"Set Point B"`, `"RESET"`, and `"START NAV"` buttons are no longer present in the bottom HUD panel.

### Scenario B: Diagnostic Rejection Messages (`US2` / `FR-004`–`FR-007`)
1. **Before connecting BLE**: Tap the camera preview screen $\to$ verify the alert banner states: `"Cannot set Point B: tap 'Connect BLE' first to start."`
2. Tap **"Connect BLE"** and wait for connection (`State: READY_CALIBRATED`).
3. **Robot not visible**: Cover the ArUco marker on the robot and tap the floor on screen $\to$ verify motors stay at `0/0` and the alert banner states: `"Cannot set Point B: robot is not found in the camera view."`
4. **Robot outside calibrated quad**: Place the robot outside the cyan `P0..P3` floor quad and tap inside the quad $\to$ verify motors stay at `0/0` and the alert banner states: `"Cannot set Point B: robot is outside the expected calibrated floor area."`
5. **Tap outside calibrated quad**: Place the robot inside the cyan quad, then tap outside the cyan quad $\to$ verify motors stay at `0/0` and the alert banner states that the tapped location is outside the expected calibrated floor area.

### Scenario C: Single-Tap Autonomous Drive & Mid-Transit Retargeting (`US1` / `FR-008`)
1. With BLE connected and the robot standing inside the calibrated floor quad, tap any location inside the quad.
2. Verify that the red **Point B** reticle appears at the tapped spot, the yellow path vector connects the robot to **Point B**, and the robot immediately turns and drives to **Point B** without any extra button press.
3. While the robot is driving (or after it arrives at **Point B**), tap a different location inside the quad $\to$ verify **Point B** moves to the new spot and the robot immediately drives to the new destination.
