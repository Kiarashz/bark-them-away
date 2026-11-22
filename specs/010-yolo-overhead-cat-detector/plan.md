# Implementation Plan: Custom Fine-Tuned Overhead Cat Detector

**Branch**: `feature/switch-tflite-model` | **Date**: 2026-11-22 | **Spec**: [spec.md](spec.md)

**Input**: Feature specification from `/specs/010-yolo-overhead-cat-detector/spec.md`

## Summary

Replace the on-device Google MediaPipe Tasks Vision + COCO-pretrained EfficientDet-Lite2 cat detection backend (Feature `008`) with our custom overhead-fine-tuned single-class YOLO11n FP16 TFLite model (`app/src/main/assets/cat_detector_yolo11n_fp16.tflite`, 5.07 MB) executing synchronously on Google LiteRT (`com.google.ai.edge.litert:litert`). Extract pure-Kotlin YOLO tensor decoding and greedy NMS (`YoloCatOutputDecoder`) for deterministic JVM testing alongside a direct-buffer synchronous `YoloTfliteCatInferenceEngine` that eliminates per-frame `Bitmap` allocations and `CountDownLatch`/`LIVE_STREAM` async stalls. Lower `DetectedCat.MIN_CAT_CONFIDENCE` from `0.60f` to `0.45f` to match the validated overhead operating point (96.2% recall, 100% precision, 0.0% FPR), remove the retired `com.google.mediapipe:tasks-vision` dependency and unused legacy assets (`efficientdet_lite2.tflite`, `coco_labels.txt`, `haarcascade_frontalcatface_extended.xml`), align active project documentation while marking `specs/008-mediapipe-efficientdet-cat/` as superseded, and verify with both JVM unit tests and an on-device instrumented test.

## Technical Context

**Language/Version**: Kotlin `2.2.10` (Java 11 bytecode target, Android Gradle Plugin `9.5.1`)  
**Primary Dependencies**: Google LiteRT (`com.google.ai.edge.litert:litert:1.4.0`), OpenCV Android SDK (`org.opencv:opencv:4.10.0`), AndroidX CameraX (`1.4.1`), Jetpack Compose, Kotlin Coroutines (`1.9.0`); removes `com.google.mediapipe:tasks-vision`  
**Storage**: Bundled uncompressed read-only TFLite model asset (`app/src/main/assets/cat_detector_yolo11n_fp16.tflite`, `androidResources { noCompress += "tflite" }`); no persistent runtime storage changes  
**Testing**: JUnit 4 (`junit:4.13.2`) JVM unit tests via `.\gradlew.bat :app:testDebugUnitTest`; AndroidX JUnit (`androidx.test.ext:junit:1.3.0`) on-device instrumented tests via `.\gradlew.bat :app:connectedDebugAndroidTest`  
**Target Platform**: Android mobile (`minSdk = 24`, `targetSdk = 37`, `compileSdk = 37`), 100% offline on-device CPU inference (4 threads)  
**Project Type**: Native Android mobile application (single `:app` module)  
**Performance Goals**: >= 50% faster cat-detection CPU inference vs. EfficientDet-Lite2 (~59 ms vs. ~164 ms baseline); >= 90% overhead cat recall (96.2% validated baseline) with 0.0% false positive rate at `0.45f`; uninterrupted 30 FPS ArUco tracking and < 80 ms end-to-end robot control latency  
**Constraints**: Zero intermediate `Bitmap` copies or async callback latches in cat inference; single-class `"cat"` output decoding supporting both `[1, 5, N]` and `[1, N, 5]` layouts and normalized/pixel coordinates; strict `1.5x` robot ArUco chassis exclusion preserved; deterministic `Interpreter.close()` cleanup; zero MediaPipe imports remaining in `app/src/`  
**Scale/Scope**: 2 new production vision files (`YoloCatOutputDecoder.kt`, `YoloTfliteCatInferenceEngine.kt`), targeted updates to `MlCatDetector.kt`, `DetectedCat.kt`, `CameraFrameAnalyzer.kt`, `OpenCvCatDetector.kt`, `gradle/libs.versions.toml`, `app/build.gradle.kts`, 3 deleted legacy assets, documentation alignment, 1 new JVM test class + updates to `MlCatDetectorTest.kt`, and 1 new Android instrumented test class

## Constitution Check

*GATE: Evaluated before Phase 0 research and re-checked after Phase 1 design.*

| Principle / Gate | Pre-Design Status | Post-Design Status | Verification Notes |
|---|---|---|---|
| **I. Real-Time Vision & Control Latency (< 80 ms)** | PASS | PASS | Synchronous LiteRT inference runs on the isolated conflated ~5 Hz `visionScope` coroutine off the 30 FPS ArUco critical path, eliminates per-frame `Bitmap` allocation and `CountDownLatch` stalls, preallocates direct `ByteBuffer`/`FloatBuffer` + LUT conversion, and cuts CPU inference latency from ~164 ms to ~59 ms (~2.8x faster). `ImageProxy` deterministic `try-finally` close in `CameraFrameAnalyzer` is unchanged. |
| **II. Multi-Threaded Isolation & Non-Blocking Concurrency** | PASS | PASS | Cat detection remains isolated on `Dispatchers.Default` (`visionScope`) behind `AtomicBoolean` conflation (`isCatProcessing`) and `MlCatDetector.inferenceLock`. Main/UI, Camera, Control (20 Hz), and BLE Transport threads are untouched and never blocked. |
| **III. Floor-Plane Homography & Metric-Space Control** | PASS | PASS | Unchanged. `DetectedCat.groundContactPx` continues to project through the active $3 \times 3$ homography matrix $H$ inside `ControllerViewModel` before setting Waypoint B in Auto Mode. |
| **IV. Fail-Safe Hardware & Watchdog Guarantees (NON-NEGOTIABLE)** | PASS | PASS | `SystemStateMachine`, 300 ms optical watchdog, 3.0 s escalation, Emergency Stop 3x `[0, 0]` bursts, and `1.5x` robot ArUco chassis exclusion masking are completely preserved. No cat detector failure can crash the app or issue unguarded motor motion (`try-catch` returns `null`). |
| **V. Verification-First & Hardware-Decoupled Testability** | PASS | PASS | Pure-Kotlin `YoloCatOutputDecoder` (zero Android/JNI imports) and existing `CatInferenceEngine` interface enable deterministic JVM unit tests for `[1, 5, N]` & `[1, N, 5]` decoding, pixel/normalized scaling, `0.45f` threshold filtering, greedy NMS (`0.45f` IoU, max 5), buffer validation, and `1.5x` robot exclusion before on-device testing. |
| **Quality Gate #2: Leak-Free Lifecycle Cleanup** | PASS | PASS | `YoloTfliteCatInferenceEngine.close()` deterministically invokes `interpreter.close()` via `MlCatDetector.close()` (triggered in `ControllerScreen`'s `DisposableEffect.onDispose`), with idempotent `AtomicBoolean` closing guard and zero `Bitmap` allocations to recycle. |

**Gate Evaluation**: ALL GATES PASS (0 violations; Complexity Tracking not required).

## Project Structure

### Documentation (this feature)

```text
specs/010-yolo-overhead-cat-detector/
├── spec.md                                 # Feature specification
├── plan.md                                 # This file (/speckit-plan output)
├── research.md                             # Phase 0 LiteRT, decoding, cleanup & test research
├── data-model.md                           # Phase 1 tensor, candidate & lifecycle model
├── quickstart.md                           # Phase 1 JVM, build & on-device validation guide
├── checklists/
│   └── requirements.md                     # Spec quality checklist
└── contracts/
    └── yolo-cat-detector-contract.md       # Phase 1 tensor, Kotlin API & build contracts
```

### Source Code (repository root)

```text
gradle/
└── libs.versions.toml                      # [MODIFY] Add litert = "1.4.0"; remove mediapipeTasksVision

app/
├── build.gradle.kts                        # [MODIFY] Swap mediapipe.tasks.vision -> litert; keep noCompress += "tflite"
└── src/
    ├── main/
    │   ├── assets/
    │   │   ├── cat_detector_yolo11n_fp16.tflite          # [KEEP] Bundled custom 5.07 MB model
    │   │   ├── efficientdet_lite2.tflite                 # [DELETE] Retired 11.58 MB COCO model
    │   │   ├── coco_labels.txt                           # [DELETE] Unused COCO label map
    │   │   └── haarcascade_frontalcatface_extended.xml   # [DELETE] Unreferenced legacy Haar cascade
    │   └── java/com/example/robotjcontrolerfixedcamera_as/
    │       ├── domain/model/
    │       │   └── DetectedCat.kt                        # [MODIFY] Lower MIN_CAT_CONFIDENCE 0.60f -> 0.45f
    │       └── vision/
    │           ├── YoloCatOutputDecoder.kt               # [NEW] Pure-Kotlin RGB->float32 & YOLO tensor decoder + greedy NMS
    │           ├── YoloTfliteCatInferenceEngine.kt       # [NEW] Synchronous LiteRT Interpreter CatInferenceEngine
    │           ├── MlCatDetector.kt                      # [MODIFY] Remove MediaPipe engine/imports; wire YoloTfliteCatInferenceEngine; update KDocs/logs
    │           ├── CameraFrameAnalyzer.kt                # [MODIFY] Update KDoc referencing MediaPipe EfficientDet-Lite2
    │           └── OpenCvCatDetector.kt                  # [MODIFY] Clean up KDoc referencing retired Haar cascade
    ├── test/java/com/example/robotjcontrolerfixedcamera_as/vision/
    │   ├── YoloCatOutputDecoderTest.kt                   # [NEW] Pure JVM tests for [1,5,N], [1,N,5], norm/px, threshold, NMS, malformed inputs
    │   └── MlCatDetectorTest.kt                          # [MODIFY] Update default 0.45f threshold assertions, custom threshold test & KDoc/test names
    └── androidTest/
        ├── assets/cat_test_fixtures/
        │   ├── positive/                                 # [NEW] Overhead cat fixture image(s) (test APK only)
        │   └── negative/                                 # [NEW] Overhead no-cat room fixture image(s) (test APK only)
        └── java/com/example/robotjcontrolerfixedcamera_as/vision/
            └── YoloCatDetectorInstrumentedTest.kt        # [NEW] On-device LiteRT model loading + positive/negative/exclusion/close verification

docs/
├── spec.md                                               # [MODIFY] Document active custom YOLO11n FP16 LiteRT cat detector & 0.45 threshold
├── user-instruction.md                                   # [MODIFY] Document overhead cat detection behavior & offline model note
└── android_integration/                                  # [DELETE] Remove redundant handoff copies after integration

specs/008-mediapipe-efficientdet-cat/
└── spec.md                                               # [MODIFY] Add supersession banner pointing to specs/010-yolo-overhead-cat-detector/spec.md
```

**Structure Decision**: Single native Android `:app` module preserving the established layered packages (`domain/model` for value types, `vision` for camera analysis and ML detection). Splitting pure-Kotlin tensor normalization/decoding/NMS (`YoloCatOutputDecoder.kt`) from the LiteRT Android engine (`YoloTfliteCatInferenceEngine.kt`) keeps all decoding math 100% JVM-testable without Robolectric or native JNI stubs, while preserving `CatDetector`, `CatInferenceEngine`, `CameraFrameAnalyzer`, `ControllerScreen`, and `ControllerViewModel` contracts untouched.

## Complexity Tracking

> No Constitution Check violations — no justification entries required.
