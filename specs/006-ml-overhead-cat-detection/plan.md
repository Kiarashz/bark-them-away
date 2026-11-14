# Implementation Plan: On-Device ML Cat Detection for Overhead Camera

**Branch**: `feature/improve-cat-detection` | **Date**: 2026-11-14 | **Spec**: [spec.md](spec.md)

**Input**: Feature specification from `/specs/006-ml-overhead-cat-detection/spec.md`

## Summary

Replace the heuristic contrast/contour and frontal-face Haar cascade logic in `OpenCvCatDetector` with an on-device Machine Learning object detection engine (`MlCatDetector`) backed by **Google ML Kit Bundled On-Device Object Detection (`com.google.mlkit:object-detection:17.0.2`)** and **Bundled On-Device Semantic Image Labeling (`com.google.mlkit:image-labeling:17.0.9`)**:
1. **Eliminate False Positives on Static Room Features (`US2` / `FR-005`, `FR-006`)**: Remove the naive `absdiff` 45x45 box filter contrast detector that falsely triggered on cabinet doors, furniture edges, tile seams, and floor reflections. Filter neural network predictions strictly to semantic cat labels (`"cat"`, `"cats"`, `"kitten"`, `"felidae"`, `"small to medium-sized cats"`) with confidence $\ge 0.45$.
2. **Detect Stationary & Moving Cats from Overhead Perspectives (`US1` / `FR-001`, `FR-004`)**: Localize candidate objects on upright camera frames resampled into a reusable `300x300x3` RGB `ByteBuffer` and classify each localized object crop with the bundled 400+ class Mobile ICA TFLite model, identifying cats in overhead, oblique, walking, sitting, or curled postures without requiring frontal facial features.
3. **Preserve `CatDetector` Contract & Robot Self-Exclusion (`US3` / `FR-002`, `FR-003`, `FR-007`–`FR-010`)**: Keep the exact `CatDetector.detectCat(lumaBytes, width, height, timestampMs, excludedMarkerCornersPx): DetectedCat?` signature, clamp bounding boxes to `[0..width, 0..height]`, mask out any detection overlapping the expanded $1.5\times$ ArUco robot chassis exclusion zone ($\ge 15\%$ overlap), and return the highest-confidence cat detection on the asynchronous ~5 Hz coroutine without impacting 30 FPS ArUco marker tracking.

## Technical Context

**Language/Version**: Kotlin 2.2.10 (JVM target 11)  
**Primary Dependencies**: Google ML Kit Bundled Object Detection (`com.google.mlkit:object-detection:17.0.2`) & Bundled Image Labeling (`com.google.mlkit:image-labeling:17.0.9`), AndroidX CameraX (`1.4.1`), Jetpack Compose Material3, OpenCV Android SDK (`4.10.0` for ArUco marker detection), Kotlin Coroutines & StateFlow (`1.9.0`)  
**Storage**: Bundled quantized TFLite models (`localizer_with_validation.tflite` & `mobile_ica_8bit_with_metadata_tflite`) + `coco_labels.txt` packaged offline in APK `assets/`  
**Testing**: JUnit 4 + `kotlinx-coroutines-test` (`testDebugUnitTest`)  
**Target Platform**: Android (`minSdk = 24`, `targetSdk = 37`), Google Pixel 7 Pro + Apitor Robot J  
**Project Type**: Native Android mobile application (single-module `app`)  
**Performance Goals**: $\le 150\text{ ms}$ per cat inference pass at ~5 Hz conflated cadence while preserving $\ge 15\text{ FPS}$ overall vision frame rate and $\le 80\text{ ms}$ ArUco control loop latency  
**Constraints**: 100% offline execution; zero full-frame `Bitmap` allocations (reuse pre-allocated direct `ByteBuffer` of size `300 * 300 * 3`); preserve `CatDetector` interface and all 300 ms / 3.0 s safety watchdogs  
**Scale/Scope**: `MlCatDetector`, `MlObjectCandidate`, `CatInferenceEngine`, and `MlKitOnDeviceCatInferenceEngine` in `vision/MlCatDetector.kt`, updated `OpenCvCatDetector.kt` & `ControllerScreen.kt`, Gradle `noCompress += "tflite"` & ML Kit bundled dependencies, and JVM unit test suite `MlCatDetectorTest.kt`

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

- **I. Real-Time Vision & Control Latency (< 80 ms)**: **PASS** — ArUco marker detection remains on its fast 30 FPS Y-plane coroutine. `MlCatDetector` reuses a single pre-allocated direct `ByteBuffer` (`270 KB`) without intermediate file I/O or full-frame `Bitmap` allocations, and `imageProxy.close()` remains unconditionally inside `CameraFrameAnalyzer`'s `try-finally` block.
- **II. Multi-Threaded Isolation & Non-Blocking Concurrency**: **PASS** — ML inference executes exclusively inside `CameraFrameAnalyzer`'s conflated ~5 Hz (`isCatProcessing` atomic guard, `200 ms` minimum interval) background coroutine on `Dispatchers.Default`, never blocking the UI thread, CameraX thread, 30 FPS ArUco vision path, 20 Hz PID loop, or BLE GATT thread.
- **III. Floor-Plane Homography & Metric-Space Control**: **PASS** — `DetectedCat.groundContactPx` continues to project through the $3 \times 3$ homography matrix $H$ into metric floor coordinates $(X_{\text{cat}}, Y_{\text{cat}})$ with the $0.15\text{ m}$ retargeting deadband in `ControllerViewModel`.
- **IV. Fail-Safe Hardware & Watchdog Guarantees**: **PASS** — All state machine guards, 300 ms optical loss cutoff, 3.0 s escalation, and Emergency Stop overrides remain untouched.
- **V. Verification-First & Hardware-Decoupled Testability**: **PASS** — `MlCatDetector` decouples neural network inference behind `CatInferenceEngine`, enabling deterministic JVM unit tests (`MlCatDetectorTest`) for `"cat"` class filtering, non-cat class rejection, confidence thresholding, coordinate clamping, $1.5\times$ robot marker chassis exclusion, and multi-cat ranking.

## Project Structure

### Documentation (this feature)

```text
specs/006-ml-overhead-cat-detection/
├── plan.md              # This file (/speckit-plan command output)
├── research.md          # Phase 0 output (/speckit-plan command)
├── data-model.md        # Phase 1 output (/speckit-plan command)
├── quickstart.md        # Phase 1 output (/speckit-plan command)
├── contracts/           # Phase 1 output (/speckit-plan command)
│   └── ml-cat-detector-contract.md
└── tasks.md             # Phase 2 output (/speckit-tasks command)
```

### Source Code (repository root)

```text
app/
├── build.gradle.kts
└── src/
    ├── main/
    │   ├── assets/
    │   │   └── coco_labels.txt
    │   └── java/com/example/robotjcontrolerfixedcamera_as/
    │       ├── domain/model/
    │       │   └── DetectedCat.kt
    │       ├── ui/
    │       │   ├── ControllerScreen.kt
    │       │   └── ControllerViewModel.kt
    │       └── vision/
    │           ├── CameraFrameAnalyzer.kt
    │           ├── CatDetector.kt
    │           ├── MlCatDetector.kt
    │           └── OpenCvCatDetector.kt
    └── test/
        └── java/com/example/robotjcontrolerfixedcamera_as/
            ├── ui/
            │   ├── ControllerViewModelCatAutoTargetTest.kt
            │   └── ControllerViewModelRepellentSoundTest.kt
            └── vision/
                └── MlCatDetectorTest.kt
```

**Structure Decision**: Keep the single-module Android architecture under `app/`. Implement `MlCatDetector` (with `CatInferenceEngine` and `MlKitOnDeviceCatInferenceEngine`) in `vision/MlCatDetector.kt`, update `OpenCvCatDetector` and `ControllerScreen` to use the ML detector, and add unit tests in `app/src/test/java/com/example/robotjcontrolerfixedcamera_as/vision/MlCatDetectorTest.kt`.

## Complexity Tracking

No Constitution violations. All five Core Principles pass both pre-research and post-design checks.
