# Quickstart & Validation Guide: Automatic Cat Detection & Mode-Switched Point B Targeting

**Feature**: `004-cat-detection-auto-target`  
**Date**: 2026-11-07

## 1. Automated Unit Test Verification

Run the JVM unit test suite (including new tests for `PointBTargetingMode` default on BLE connect, manual vs. auto switch transitions, auto Point B assignment on cat detection, $15\text{ cm}$ retargeting deadband, and diagnostic messages):

```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
.\gradlew.bat testDebugUnitTest --no-daemon
```

**Expected Outcome**:
- All unit test suites pass (`BUILD SUCCESSFUL`), including `ControllerViewModelCatAutoTargetTest`, `ControllerViewModelTapToDriveTest`, and `SystemStateMachineTest`.

---

## 2. Build & Install Debug APK on Google Pixel 7 Pro

```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
.\gradlew.bat installDebug --no-daemon
```

---

## 3. End-to-End Field Validation Scenarios

### Scenario A: Default Manual Mode on `"Connect BLE"` (`US1` / `FR-002`, `FR-004`)
1. Launch the app on the Google Pixel 7 Pro and tap **"Connect BLE"**.
2. Verify that the **Point B Mode** switch defaults to **Manual (Tap Floor)**.
3. Tap anywhere inside the calibrated floor quad $\to$ verify the robot immediately drives to the tapped **Point B** so the user can freely play with the bot moving around.

### Scenario B: Switching to Auto (Cat-Detection) Mode (`US1` & `US2` / `FR-003`, `FR-005`–`FR-009`)
1. Toggle the **Point B Mode** switch to **Auto (Cat Detection)**.
2. Verify the status message indicates `"Auto (Cat) Mode enabled — scanning for cat inside calibrated floor area..."`.
3. When a cat (or a clear photo/video of a cat on a second screen/printout) is placed inside the calibrated floor quad while the robot is inside the floor quad:
   - Verify the orange `"CAT"` bounding box appears around the cat on the camera overlay.
   - Verify **Point B** is automatically placed at the cat's floor position and the robot immediately drives toward the cat.
4. Move the cat to a new location ($> 15\text{ cm}$ away) inside the floor quad $\to$ verify **Point B** automatically moves to the cat's new location and the robot redirects toward it.

### Scenario C: Switching Back to Manual Mode (`US3` / `FR-010`)
1. While in **Auto Mode**, toggle the switch back to **Manual Mode**.
2. Verify automatic cat retargeting stops immediately, the robot halts (`PWM = 0/0`), and tapping on the floor immediately drives the robot to the tapped spot again.
