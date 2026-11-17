# Quickstart & Validation Guide: High-Resolution Overhead Cat Detection & Reflection Glare Elimination

**Feature**: `008-mediapipe-efficientdet-cat`  
**Date**: 2026-11-16

## 1. Verify Bundled `efficientdet_lite2.tflite` Asset

Confirm `efficientdet_lite2.tflite` is present in `app/src/main/assets/`:

```powershell
Get-Item -Path app\src\main\assets\efficientdet_lite2.tflite | Select-Object Name, Length
```

---

## 2. Automated Unit Test Verification

Run the JVM unit test suite verifying:
1. **Strict `"cat"` Category Filter & `0.60f` Confidence Threshold (`MlCatDetectorTest`)**:
   - Candidates with `label == "cat"` and `confidence >= 0.60f` are accepted and clamped to frame bounds.
   - Candidates with `confidence < 0.60f` (e.g., `0.52f` glare hallucination) or non-`"cat"` labels (including previously accepted loose labels like `"whiskers"` or `"carnivora"`, as well as `"chair"`, `"tv"`, `"couch"`, `"person"`) are rejected (`null`).
   - Full-color `argbPixels` and grayscale `lumaBytes` inputs both resample cleanly into the `448x448` `EfficientDet-Lite2` RGB buffer.
   - Candidates overlapping the robot's `1.5x` expanded ArUco marker footprint are excluded.
2. **All-Mode Alert & Mode-Gated Movement (`ControllerViewModelRepellentSoundTest` & `ControllerViewModelCatAutoTargetTest`)**:
   - All existing unit tests pass with the updated `0.60f` threshold.

```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
.\gradlew.bat testDebugUnitTest --no-daemon
```

---

## 3. Build Debug APK

```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
.\gradlew.bat assembleDebug --no-daemon
```

---

## 4. Field Validation Scenarios

### Scenario A: Cabinet Glare & Floor Reflection Rejection
1. Mount the phone overhead viewing the floor, cabinets, and light reflections with no cat present.
2. Observe the app in **Manual Mode** or **Auto (Cat) Mode** for 5 minutes.
3. Verify that **0 false cat detections** occur on cabinet glare or floor reflections and the repellent sound remains silent.

### Scenario B: Top-Down Cat Detection in Manual & Auto Modes
1. Have the cat walk or sit in the overhead camera view.
2. Verify that `EfficientDet-Lite2` locks onto the cat with confidence $\ge 60\%$, displays the orange `CAT` bounding box on the overlay, and plays a random repellent `.mp3` at **100% volume**.
3. Verify that in **Auto Mode** the robot automatically drives toward the cat, whereas in **Manual Mode** the robot moves only when you tap inside the calibrated floor area.
