# Quickstart & Validation Guide: Cat-Triggered Random Repellent Sound Playback with 15-Second Holdover

**Feature**: `005-cat-repellent-sound-playback`  
**Date**: 2026-11-14

## 1. Verify Bundled `.mp3` Assets

Ensure `vacuum-cleaner-1.mp3` and `vacuum-cleaner-2.mp3` are present in `app/src/main/assets/repellent_sounds/`:

```powershell
Get-ChildItem -Path app\src\main\assets\repellent_sounds\*.mp3
```

---

## 2. Automated Unit Test Verification

Run the JVM unit test suite (including `ControllerViewModelRepellentSoundTest` verifying random track selection upon cat detection, operation without BLE connection, continuous random track chaining when a track completes, 15-second post-detection holdover after cat leaves sight, timer reset on cat re-detection within 15 seconds, and immediate stop on Manual Mode / Emergency Stop / Activity pause):

```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
.\gradlew.bat testDebugUnitTest --no-daemon
```

**Expected Outcome**:
- All unit test suites pass (`BUILD SUCCESSFUL`).

---

## 3. Build & Install Debug APK

```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
.\gradlew.bat assembleDebug --no-daemon
```

---

## 4. End-to-End Field Validation Scenarios

### Scenario A: Immediate Loud Random Playback Upon Cat Detection (With or Without BLE)
1. Launch the app and toggle the **Point B Mode** switch to **Auto (Cat Detection)** (even without tapping `"Connect BLE"`).
2. Present a cat (or a test photo/video of a cat) to the camera.
3. Verify that either `vacuum-cleaner-1.mp3` or `vacuum-cleaner-2.mp3` immediately begins playing loudly from the phone speaker and the HUD displays the active track name.

### Scenario B: Continuous Playback & 15-Second Holdover After Cat Leaves Sight
1. Keep the cat in view $\to$ verify the repellent sound plays continuously (picking a new random `.mp3` whenever a track finishes).
2. Remove the cat from the camera view $\to$ verify the repellent sound continues playing for **15 seconds** after the cat disappears and then stops automatically.
3. Trigger cat detection again, remove the cat for 5 seconds, then bring the cat back into view $\to$ verify playback does not stop at the 15-second mark and instead resets the 15-second holdover timer until the cat leaves again.

### Scenario C: Immediate Silence on Manual Mode Switch or Emergency Stop
1. While repellent sound is playing (either with the cat in sight or during the 15-second holdover), toggle the switch back to **Manual Mode** (or tap **EMERGENCY STOP**).
2. Verify the audio stops immediately.
