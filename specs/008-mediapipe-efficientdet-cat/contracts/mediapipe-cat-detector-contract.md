# Vision Contract: MediaPipe Tasks Vision + EfficientDet-Lite2 Overhead Cat Detector

**Feature**: `008-mediapipe-efficientdet-cat`  
**Date**: 2026-11-16

## 1. Gradle & Asset Packaging Contract

- **Dependency (`gradle/libs.versions.toml` & `app/build.gradle.kts`)**:
  - `com.google.mediapipe:tasks-vision:0.10.21`
- **Bundled Asset (`app/src/main/assets/efficientdet_lite2.tflite`)**:
  - Metadata-equipped `efficientdet_lite2.tflite` model packaged uncompressed (`androidResources { noCompress += "tflite" }`).

---

## 2. MediaPipe `ObjectDetector` Configuration Contract (`vision/MlCatDetector.kt`)

```kotlin
val baseOptions = BaseOptions.builder()
    .setModelAssetPath("efficientdet_lite2.tflite")
    .build()

val options = ObjectDetector.ObjectDetectorOptions.builder()
    .setBaseOptions(baseOptions)
    .setRunningMode(RunningMode.LIVE_STREAM)
    .setScoreThreshold(0.60f)
    .setCategoryAllowlist(listOf("cat"))
    .setMaxResults(5)
    .setResultListener { result, _ -> ... }
    .setErrorListener { error -> ... }
    .build()
```

### Filtering & Validation Rules
1. **Strict Category Match**: `category.categoryName().trim().equals("cat", ignoreCase = true)` — all non-`"cat"` categories are discarded.
2. **Strict Score Threshold**: `category.score() >= minConfidence` where `minConfidence = 0.60f` by default (`DetectedCat.MIN_CAT_CONFIDENCE = 0.60f`).
3. **Robot Self-Exclusion**: Any candidate whose clamped bounding box overlaps the `1.5x`-expanded robot ArUco marker bounding box by $\ge 15\%$ is rejected.
4. **Highest Confidence Selection**: If multiple valid `"cat"` detections remain, the one with the maximum `confidence` score is returned.

---

## 3. Full-Color CameraX `ImageProxy` Extraction Contract (`vision/CameraFrameAnalyzer.kt`)

- On every frame (30 FPS): Extracts `plane[0]` (`Y` luminance) inside `try-finally { imageProxy.close() }` for fast <25 ms OpenCV ArUco marker detection.
- On ~5 Hz cat detection ticks (`isCatDetectionEnabled && (nowMs - lastCatAnalyzedTimestampMs) >= minCatDetectionIntervalMs`):
  - Copies `Y`, `U`, and `V` planes inside the `try-finally { imageProxy.close() }` block before closing `imageProxy`.
  - Converts `YUV_420_888` to upright `ARGB_8888` pixels on the background coroutine and passes `argbPixels` to `catDetector.detectCat(...)` so `EfficientDet-Lite2` receives full-color upright imagery.
