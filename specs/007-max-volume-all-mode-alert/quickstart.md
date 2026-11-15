# Quickstart & Validation Guide: Maximum Volume Repellent Sound Playback Across Both Manual and Auto Modes

**Feature**: `007-max-volume-all-mode-alert`  
**Date**: 2026-11-16

## 1. Automated Unit Test Verification

Run the JVM unit test suite verifying:
1. **100% Volume Enforcement (`SC-001`)**: `setVolumeToMax()` is invoked on every cat sighting and random `.mp3` track start.
2. **Manual Mode Cat Alert + Manual Tap Movement Only (`SC-002`)**: Detecting a cat in `PointBTargetingMode.MANUAL` immediately plays a random `.mp3` track at 100% volume (with 15s holdover and track chaining) while leaving `Point B` and robot motors untouched; tapping inside the calibrated floor quad in `MANUAL` mode drives the robot to the tapped destination while the cat alert sound continues.
3. **Auto Mode Dual Deterrent (`SC-003`)**: Detecting an in-bounds cat in `PointBTargetingMode.AUTO_CAT_DETECTION` simultaneously plays a random `.mp3` track at 100% volume and drives the robot toward the cat's floor coordinates.
4. **Uninterrupted Audio Across Mode Switches (`SC-004`)**: Switching between `MANUAL` and `AUTO_CAT_DETECTION` while repellent audio is playing does not cut off the sound or cancel the 15-second holdover timer (whereas `EmergencyStopClicked`, `ToggleRecalibrateClicked`, and `onActivityPaused()` immediately stop playback).

```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
.\gradlew.bat testDebugUnitTest --no-daemon
```

**Expected Outcome**:
- All unit test suites pass (`BUILD SUCCESSFUL`).

---

## 2. Build Debug APK

```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
.\gradlew.bat assembleDebug --no-daemon
```

---

## 3. End-to-End Field Validation Scenarios

### Scenario A: Automatic 100% Volume Boost Upon Cat Detection
1. Turn the phone's media volume down low (e.g., 10% or muted).
2. Launch the app (which starts in **Manual Mode** by default) and present a cat in front of the camera.
3. Verify that the phone's media volume immediately jumps to **100%** and a randomly selected `.mp3` track (`fireworks-close-1.mp3`, `vacuum-cleaner-1.mp3`, or `vacuum-cleaner-2.mp3`) plays at full volume.

### Scenario B: Manual Mode — Alert Sound on Cat Detection, Robot Moves Only on Manual Tap
1. Connect BLE to the robot (app defaults to **Manual Mode**).
2. Present a cat inside the calibrated floor area.
3. Verify that:
   - The orange `CAT` bounding box appears on the camera overlay and the random `.mp3` alert plays at **100% volume**.
   - The robot **does not** automatically move toward the cat.
4. Tap a location inside the calibrated floor area on the screen $\to$ verify the robot immediately drives to the tapped location while the cat alert sound continues playing.

### Scenario C: Auto Mode — Alert Sound + Automatic Robot Movement Toward Cat
1. Toggle the mode switch to **Auto (Cat)** mode.
2. Present a cat inside the calibrated floor area.
3. Verify that the app both plays the random `.mp3` alert at **100% volume** and automatically sets **Point B** to the cat's location, driving the robot toward the cat.
4. Toggle the switch back to **Manual Mode** while the alert is playing $\to$ verify the robot stops chasing the cat automatically, while the repellent sound continues playing until 15 seconds after the cat leaves sight.
