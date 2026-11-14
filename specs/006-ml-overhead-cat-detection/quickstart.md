# Quickstart & Validation Guide: On-Device ML Cat Detection for Overhead Camera

**Feature**: `006-ml-overhead-cat-detection`  
**Date**: 2026-11-14

## 1. Automated Unit Test Verification

Run the JVM unit test suite—including new unit tests in `MlCatDetectorTest` verifying `"cat"` class filtering, rejection of non-cat classes (`"chair"`, `"dining table"`, `"tv"`, `"person"`, `"dog"`), confidence thresholding (`>= 0.45f`), bounding-box clamping, robot ArUco chassis exclusion masking (`excludedMarkerCornersPx`), and multi-cat highest-confidence selection, alongside existing `ControllerViewModelCatAutoTargetTest` and `ControllerViewModelRepellentSoundTest`:

```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
.\gradlew.bat testDebugUnitTest --no-daemon
```

**Expected Outcome**:
- All unit test suites pass (`BUILD SUCCESSFUL`).
- `MlCatDetectorTest` confirms:
  1. Static/background or non-cat COCO classes (`chair`, `couch`, `person`, `tv`) return `null`.
  2. Valid `"cat"` detections with confidence $\ge 0.45$ return a clamped `DetectedCat` with accurate `groundContactPx`.
  3. Candidate `"cat"` boxes overlapping the expanded robot chassis box around `excludedMarkerCornersPx` ($\ge 15\%$ overlap) are suppressed.
  4. When multiple cats are detected, the highest-confidence `DetectedCat` is returned.

---

## 2. Build & Install Debug APK on Google Pixel 7 Pro

```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
.\gradlew.bat installDebug --no-daemon
```

**Expected Outcome**:
- APK packages `app/src/main/assets/coco_ssd_mobilenet_v1.tflite` uncompressed and installs cleanly on the target device.

---

## 3. End-to-End Field Validation Scenarios

### Scenario A: Zero False Positives on Static Room Scene (`US2` / `FR-006`, `SC-001`)
1. Launch the app on the Google Pixel 7 Pro mounted overhead and toggle the **Point B Mode** switch to **Auto (Cat Detection)**.
2. Aim the camera at a cat-free floor scene containing cabinet doors, furniture edges, floor tile seams, and bright floor reflections for 5 minutes.
3. Verify that **zero** false `"CAT"` bounding boxes appear, **Point B** is not auto-assigned, and the repellent sound does not trigger.

### Scenario B: Overhead Detection of Stationary & Moving Cats (`US1` / `FR-001`, `FR-004`, `SC-002`)
1. With **Auto (Cat Detection)** enabled, have a real cat walk into or sit inside the calibrated floor quad (or place an overhead/oblique cat video/photo in view of the camera where the cat is not looking directly into the lens).
2. Verify that:
   - The orange `"CAT"` bounding box and confidence percentage immediately lock onto the cat.
   - Loud random repellent audio (`vacuum-cleaner-1.mp3` / `vacuum-cleaner-2.mp3` / `fireworks-close-1.mp3`) starts playing immediately.
   - **Point B** is automatically placed at the cat's floor coordinates and (when BLE is connected) the robot drives toward the cat.

### Scenario C: Offline Operation & Robot Self-Exclusion (`US3` / `FR-003`, `FR-007`, `SC-003`, `SC-004`)
1. Enable **Airplane Mode** (Wi-Fi and cellular data off, Bluetooth re-enabled for robot control) and place the Apitor Robot J with its ArUco tag inside the camera view in **Auto Mode** with no cat present.
2. Verify that the detector runs 100% offline at $\ge 15\text{ FPS}$ overall vision rate and never misclassifies the robot's ArUco marker or chassis as a cat.
