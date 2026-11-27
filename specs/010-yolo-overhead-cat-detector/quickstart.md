# Quickstart Validation Guide: Custom Fine-Tuned Overhead Cat Detector

**Feature**: `010-yolo-overhead-cat-detector` (`feature/switch-tflite-model`)  
**Date**: 2026-11-22  
**Spec**: [spec.md](spec.md) | **Data Model**: [data-model.md](data-model.md) | **Contract**: [yolo-cat-detector-contract.md](contracts/yolo-cat-detector-contract.md)

## Prerequisites

- Android Studio / JDK 11+ with Gradle wrapper (`.\gradlew.bat`) at repository root.
- Network access on the build host only during first Gradle dependency resolution for `com.google.ai.edge.litert:litert`. (Runtime on-device execution is 100% offline.)
- For on-device verification (Steps 4–5):
  - Physical Android device (API 24+) or Android Emulator connected via `adb devices`.
  - Overhead test fixture image(s) placed in `app/src/androidTest/assets/cat_test_fixtures/positive/` and `negative/`.

---

## 1. Automated JVM Unit Tests (Hardware-Free Verification)

Run the full JVM unit test suite covering `YoloCatOutputDecoderTest`, `MlCatDetectorTest`, and all regression suites (BLE, vision, homography, control, ViewModel):

```powershell
.\gradlew.bat :app:testDebugUnitTest
```

### Expected Outcomes
- `YoloCatOutputDecoderTest` passes all deterministic tests:
  - Decodes `[1, 5, N]` (channel-first, including small `N` and `4116` anchors) and `[1, N, 5]` (channel-last) output tensors identically.
  - Auto-normalizes both `[0, 1]` normalized coordinates and `[0, 448]` pixel-scaled coordinates into clamped `[0, 1]` boxes labeled `"cat"`.
  - Enforces default `0.45f` confidence threshold and custom thresholds, discarding non-finite and degenerate/zero-area boxes.
  - Applies greedy NMS (`iouThreshold = 0.45f`), preserving highest-confidence boxes, suppressing overlaps `>= 0.45`, retaining distinct boxes `< 0.45`, and capping results at `5`.
  - Safely rejects mismatched input dimensions, undersized/under-limited RGB buffers, and malformed output shapes without throwing.
  - Verifies exact `[0..255] -> [0.0f..1.0f]` RGB float32 normalization via LUT.
- `MlCatDetectorTest` passes all tests:
  - Confirms `DetectedCat.MIN_CAT_CONFIDENCE == 0.45f`.
  - Verifies sub-`0.45f` candidates are rejected, `>= 0.45f` `"cat"` candidates are accepted, and custom thresholds (e.g., `0.70f`) are respected.
  - Confirms `448x448` upright RGB resampling, frame-boundary clamping, `8 px` minimum box size, `1.5x` robot ArUco chassis exclusion masking, and idempotent `close()`.
- All existing tests (`ControllerViewModel*Test`, `ArUcoPoseExtractorTest`, `Ble*Test`, `HomographyMathTest`, `PidMotionControllerTest`) pass with 0 regressions.

---

## 2. Source Hygiene, Dependency & Legacy Asset Audit

Verify zero MediaPipe references remain in `app/src/` and that legacy assets are removed while `cat_detector_yolo11n_fp16.tflite` is intact:

```powershell
# Confirm 0 MediaPipe imports or references in app/src
Select-String -Path (Get-ChildItem -Recurse -File app\src -Include *.kt) -Pattern 'mediapipe|EfficientDet|efficientdet'

# Confirm bundled production assets contain ONLY the YOLO11n model (plus repellent_sounds/)
Get-ChildItem -Recurse -File app\src\main\assets | Select-Object FullName, Length
```

### Expected Outcomes
- Zero matches for `mediapipe` / `EfficientDet` / `efficientdet` in `app/src/`.
- `app/src/main/assets/cat_detector_yolo11n_fp16.tflite` exists (`5,315,920` bytes / ~5.07 MB).
- `efficientdet_lite2.tflite`, `coco_labels.txt`, and `haarcascade_frontalcatface_extended.xml` are all absent.
- `docs/android_integration/` is removed, active docs (`docs/spec.md`, `docs/user-instruction.md`) reflect YOLO11n FP16 LiteRT + `0.45`, and `specs/008-mediapipe-efficientdet-cat/spec.md` displays a supersession banner.

---

## 3. Debug APK Build Verification

```powershell
.\gradlew.bat :app:assembleDebug
```

### Expected Outcomes
- Build succeeds with 0 compilation errors.
- Packaged APK (`app/build/outputs/apk/debug/app-debug.apk`) contains `assets/cat_detector_yolo11n_fp16.tflite` stored uncompressed (`noCompress += "tflite"`) and excludes `efficientdet_lite2.tflite`, `coco_labels.txt`, and `haarcascade_frontalcatface_extended.xml`.

---

## 4. On-Device Android Instrumented Test (`FR-012` / `SC-005`)

With an Android device or emulator connected (`adb devices`):

```powershell
.\gradlew.bat :app:connectedDebugAndroidTest
```

### Expected Outcomes
- `YoloCatDetectorInstrumentedTest` runs on-device with real Google LiteRT runtime:
  - Loads `cat_detector_yolo11n_fp16.tflite` from uncompressed app assets via `MlCatDetector` with 0 errors.
  - Returns a non-null `DetectedCat` (`confidence >= 0.45f`, valid clamped bounding box) on overhead positive (cat) test image(s).
  - Returns `null` on all negative (empty room / glare / no-cat) test images and synthetic glare/floor frames.
  - Returns `null` when the robot's `1.5x` expanded ArUco exclusion box overlaps the detected cat region.
  - Completes `close()` deterministically without leaks or crashes.

---

## 5. Live Overhead Room & Offline Smoke Validation

1. Install the debug APK on the overhead Android phone, enable **Airplane Mode** (Wi-Fi/mobile data off; Bluetooth on if testing robot), and launch the app.
2. Confirm offline startup loads the custom cat detector with no network access and live camera preview displays at `0.5x` ultra-wide zoom with 30 FPS ArUco marker tracking.
3. Monitor an empty room with cabinet glare, floor reflections, and people walking through for 5 minutes: confirm **0 false cat detections** and **0 false audio alerts** (SC-002).
4. Place a cat in the overhead field of view:
   - In **Manual Mode**: confirm bounding box overlay appears, 100%-volume repellent audio plays (with 15s holdover), and the robot stays stationary until manually tapped.
   - In **Auto Mode**: confirm bounding box overlay appears, audio plays, and the robot dispatches smoothly toward the cat's floor position while keeping `< 80 ms` control latency and ignoring its own ArUco chassis footprint (SC-001, SC-003).
