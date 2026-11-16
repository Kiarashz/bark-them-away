# Implementation Plan: High-Resolution Overhead Cat Detection & Reflection Glare Elimination

**Branch**: `feature/play-loud-alert` | **Date**: 2026-11-16 | **Spec**: [spec.md](spec.md)

**Input**: Feature specification from `/specs/008-mediapipe-efficientdet-cat/spec.md`

## Summary

Replace the default coarse ML Kit object detector with **Google MediaPipe Tasks Vision (`com.google.mediapipe:tasks-vision`) + EfficientDet-Lite2 (`efficientdet_lite2.tflite`)** to reliably track the cat from a top-down camera angle while eliminating static cabinet glare and floor reflection false positives:
1. **Gradle Dependency & Bundled Model Asset (`gradle/libs.versions.toml`, `app/build.gradle.kts`, `app/src/main/assets/efficientdet_lite2.tflite`)**:
   - Add `com.google.mediapipe:tasks-vision` (`0.10.21`) to `gradle/libs.versions.toml` and `app/build.gradle.kts` (removing the legacy `com.google.mlkit:object-detection` and `com.google.mlkit:image-labeling` dependencies).
   - Download the official metadata-included `efficientdet_lite2.tflite` model from Google's MediaPipe model repository (`https://storage.googleapis.com/mediapipe-models/object_detector/efficientdet_lite2/float16/latest/efficientdet_lite2.tflite`) into `app/src/main/assets/efficientdet_lite2.tflite` with `noCompress += "tflite"`.
2. **MediaPipe ObjectDetector Engine (`MediaPipeCatInferenceEngine` in `MlCatDetector.kt`)**:
   - Configure `com.google.mediapipe.tasks.vision.objectdetector.ObjectDetector` with:
     - `BaseOptions.builder().setModelAssetPath("efficientdet_lite2.tflite")`
     - `setScoreThreshold(0.60f)` (`DEFAULT_CAT_SCORE_THRESHOLD = 0.60f`, configurable `0.55f..0.60f`)
     - `setCategoryAllowlist(listOf("cat"))`
     - Support both `RunningMode.LIVE_STREAM` (`detectAsync(mpImage, timestampMs)`) and synchronous `RunningMode.IMAGE` (`detect(mpImage)`) via `BitmapImageBuilder(uprightRgbBitmap).build()`, filtering strictly for `categoryName().equals("cat", ignoreCase = true)` and `score() >= scoreThreshold`.
3. **Full-Color CameraX `ImageProxy` Extraction & Upright Rotation (`CameraFrameAnalyzer.kt` & `CatDetector.kt`)**:
   - Extract full-color RGB/ARGB pixels from the CameraX `YUV_420_888` `ImageProxy` planes (inside the deterministic `try-finally { imageProxy.close() }` block) when a ~5 Hz cat detection tick is due, rotate to upright orientation (`ImageProcessingOptions` / upright ARGB buffer), and pass into `CatDetector` / `ObjectDetector` so EfficientDet-Lite2 receives real color and texture cues (instead of grayscale luminance) to distinguish cat fur from cabinet glare.
4. **Hardware-Decoupled Verification (`MlCatDetectorTest.kt`)**:
   - Update unit tests to verify strict `"cat"` category allowlist filtering (rejecting non-`"cat"` labels and sub-`0.60f` candidates), `448x448` EfficientDet-Lite2 input resolution handling, full-color + grayscale compatibility, and 1.5x robot ArUco chassis exclusion.

## Technical Context

**Language/Version**: Kotlin 2.x (JVM target 11)  
**Primary Dependencies**: Google MediaPipe Tasks Vision (`com.google.mediapipe:tasks-vision:0.10.21`), AndroidX CameraX (`1.4.1`), Jetpack Compose Material3, OpenCV Android SDK (`4.10.0`), Kotlin Coroutines & StateFlow  
**Storage**: Bundled `app/src/main/assets/efficientdet_lite2.tflite` model (metadata-included COCO EfficientDet-Lite2) + bundled `.mp3` files in `app/src/main/assets/repellent_sounds/`  
**Testing**: JUnit 4 + `kotlinx-coroutines-test` (`testDebugUnitTest`)  
**Target Platform**: Android (`minSdk = 24`, `targetSdk = 37`), Google Pixel 7 Pro  
**Project Type**: Native Android mobile application (single-module `app`)  
**Performance Goals**: Zero false positives on cabinet glare/floor reflections; $\le 150\text{ ms}$ cat detection latency at ~5 Hz conflated cadence; $\ge 15\text{ FPS}$ overall vision rate; $< 80\text{ ms}$ ArUco control loop latency  
**Constraints**: `categoryAllowlist = listOf("cat")`, `scoreThreshold = 0.60f` (`0.55f..0.60f`); 100% offline bundled `.tflite` asset; deterministic `imageProxy.close()` inside `try-finally`; preserve all Feature `007` behaviors (100% volume alert in both Manual & Auto modes; auto robot pursuit in Auto mode; manual tap movement in Manual mode)  
**Scale/Scope**: `gradle/libs.versions.toml`, `app/build.gradle.kts`, `app/src/main/assets/efficientdet_lite2.tflite`, `Domain/DetectedCat.kt`, `vision/CatDetector.kt`, `vision/MlCatDetector.kt`, `vision/CameraFrameAnalyzer.kt`, and `vision/MlCatDetectorTest.kt`

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

- **I. Real-Time Vision & Control Latency (< 80 ms)**: **PASS** — MediaPipe `EfficientDet-Lite2` runs asynchronously on the conflated ~5 Hz (`200 ms` interval) background coroutine path while 30 FPS ArUco detection continues unblocked on `plane[0]` Y-luminance. `imageProxy.close()` remains unconditionally inside `try-finally`.
- **II. Multi-Threaded Isolation & Non-Blocking Concurrency**: **PASS** — Cat detection runs off the UI, Camera, Control (20 Hz), and BLE threads, using an `AtomicBoolean` conflation guard (`isCatProcessing`) so frames are never queued.
- **III. Floor-Plane Homography & Metric-Space Control**: **PASS** — `DetectedCat.groundContactPx` continues to be projected through the $3 \times 3$ floor homography matrix $H$ into metric floor coordinates $(X_{\text{cat}}, Y_{\text{cat}})$.
- **IV. Fail-Safe Hardware & Watchdog Guarantees**: **PASS** — Safety state machine, 300 ms optical watchdog, Emergency Stop, and Manual vs. Auto mode movement boundaries remain strictly enforced.
- **V. Verification-First & Hardware-Decoupled Testability**: **PASS** — `MlCatDetector` retains its hardware-decoupled `CatInferenceEngine` seam so JVM unit tests (`MlCatDetectorTest`, `ControllerViewModelCatAutoTargetTest`, `ControllerViewModelRepellentSoundTest`) deterministically verify `"cat"` category filtering, `0.60f` confidence thresholding, bounding-box clamping, and robot chassis exclusion.

## Project Structure

### Documentation (this feature)

```text
specs/008-mediapipe-efficientdet-cat/
├── plan.md              # This file (/speckit-plan command output)
├── research.md          # Phase 0 output (/speckit-plan command)
├── data-model.md        # Phase 1 output (/speckit-plan command)
├── quickstart.md        # Phase 1 output (/speckit-plan command)
├── contracts/           # Phase 1 output (/speckit-plan command)
│   └── mediapipe-cat-detector-contract.md
└── tasks.md             # Phase 2 output (/speckit-tasks command - NOT created by /speckit-plan)
```

### Source Code (repository root)

```text
gradle/
└── libs.versions.toml

app/
├── build.gradle.kts
└── src/
    ├── main/
    │   ├── assets/
    │   │   └── efficientdet_lite2.tflite
    │   └── java/com/example/robotjcontrolerfixedcamera_as/
    │       ├── domain/model/
    │       │   └── DetectedCat.kt
    │       └── vision/
    │           ├── CameraFrameAnalyzer.kt
    │           ├── CatDetector.kt
    │           └── MlCatDetector.kt
    └── test/
        └── java/com/example/robotjcontrolerfixedcamera_as/vision/
            └── MlCatDetectorTest.kt
```

**Structure Decision**: Replace the ML Kit backend inside `vision/MlCatDetector.kt` with a MediaPipe Tasks Vision `ObjectDetector` implementation backed by `app/src/main/assets/efficientdet_lite2.tflite`, extend `CameraFrameAnalyzer` and `CatDetector` to pass upright color RGB pixel data when analyzing live CameraX `ImageProxy` frames, and keep the `CatInferenceEngine` abstraction for fast JVM unit testing.

## Complexity Tracking

No Constitution violations.
