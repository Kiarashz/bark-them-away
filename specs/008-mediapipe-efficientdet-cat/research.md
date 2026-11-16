# Phase 0 Research: High-Resolution Overhead Cat Detection & Reflection Glare Elimination

**Feature**: `008-mediapipe-efficientdet-cat`  
**Date**: 2026-11-16  
**Spec**: [spec.md](spec.md)

## Research Decisions

### 1. Replacing ML Kit with MediaPipe Tasks Vision + EfficientDet-Lite2
- **Decision**:
  - Replace `com.google.mlkit:object-detection` and `com.google.mlkit:image-labeling` with `com.google.mediapipe:tasks-vision:0.10.21` (or latest stable `0.10.x` on Maven Central / Google Maven).
  - Bundle the official metadata-equipped **EfficientDet-Lite2** model (`efficientdet_lite2.tflite`, Float16 quantized for mobile GPU/CPU efficiency, $448 \times 448$ native input tensor resolution) inside `app/src/main/assets/efficientdet_lite2.tflite` from Google's MediaPipe model repository:
    `https://storage.googleapis.com/mediapipe-models/object_detector/efficientdet_lite2/float16/latest/efficientdet_lite2.tflite`
- **Rationale**:
  - ML Kit's default coarse localizer + crop labeler operated at low spatial resolution and broad hypernym labels (`"Pet"`, `"Carnivora"`, `"Whiskers"`), causing specular cabinet glare and floor reflections to be misclassified as cats.
  - **EfficientDet-Lite2** (`448x448` spatial resolution, trained on the 80-class COCO dataset where class `"cat"` is a dedicated first-class category distinct from `"chair"`, `"couch"`, `"dining table"`, `"tv"`, `"person"`, `"dog"`, etc.) resolves small top-down subjects accurately while rejecting reflections and household fixtures.
- **Alternatives Considered**:
  - *Keeping ML Kit Default Object Detector*: Rejected by user because it confuses static cabinet glare with animals and struggles with top-down camera angles.
  - *EfficientDet-Lite0 (`320x320`)*: Rejected in favor of `EfficientDet-Lite2` (`448x448`) as explicitly requested by the user for superior top-down small-object resolution.

### 2. Strict Category Allowlist (`listOf("cat")`) & Score Threshold (`0.60f`)
- **Decision**:
  - Configure `com.google.mediapipe.tasks.vision.objectdetector.ObjectDetector.ObjectDetectorOptions` with:
    - `.setBaseOptions(BaseOptions.builder().setModelAssetPath("efficientdet_lite2.tflite").build())`
    - `.setCategoryAllowlist(listOf("cat"))`
    - `.setScoreThreshold(0.60f)` (`DetectedCat.DEFAULT_CAT_CONFIDENCE = 0.60f`, configurable `0.55f..0.60f`)
    - `.setMaxResults(5)` (so if the robot chassis and a real cat are both in frame, all candidates up to 5 are returned before applying the robot chassis exclusion mask)
  - In `MlCatDetector.isSemanticCatLabel(label)`: Restrict strictly to `label.trim().equals("cat", ignoreCase = true)` (removing loose synonyms like `"whiskers"` or `"carnivora"`).
- **Rationale**:
  - Enforcing `categoryAllowlist = listOf("cat")` and `scoreThreshold = 0.60f` at both the MediaPipe native graph level and in `MlCatDetector` post-processing guarantees that low-confidence glare hallucinations (`< 0.60f`) and non-cat objects are dropped immediately (`FR-002`, `FR-003`, `SC-001`, `SC-002`).

### 3. Live Stream `detectAsync()` vs. Synchronous `detect()` & Color `ImageProxy` Conversion
- **Decision**:
  - Support MediaPipe's `RunningMode.LIVE_STREAM` (`objectDetector.detectAsync(mpImage, timestampMs)` bridged via a `CompletableDeferred` / result listener) as well as `RunningMode.IMAGE` (`objectDetector.detect(mpImage)`) inside `MediaPipeOnDeviceCatInferenceEngine`.
  - In `CameraFrameAnalyzer.kt`: When a ~5 Hz cat detection cycle is triggered (`isCatDetectionEnabled && (nowMs - lastCatAnalyzedTimestampMs) >= minCatDetectionIntervalMs`), extract full-color `YUV_420_888` (`Y`, `U`, `V` planes) from the `ImageProxy` before `imageProxy.close()`, convert to upright `ARGB_8888` (`IntArray`) on the background coroutine, and pass the upright color pixels into `CatDetector.detectCat(...)`.
- **Rationale**:
  - Previously, `CameraFrameAnalyzer` discarded the `U` and `V` chrominance planes and fed grayscale-replicated `Y` bytes (`R=Y, G=Y, B=Y`) into the detector. In grayscale, a bright white cabinet reflection on a floor looks identical to a white/light-furred cat patch. Preserving full RGB color from the `YUV_420_888` `ImageProxy` gives `EfficientDet-Lite2` full color + texture information, dramatically reducing glare false positives while improving real cat detection (`FR-004`).
  - Only extracting `U`/`V` chrominance on the ~5 Hz cat-detection frame (every `200 ms`) keeps the 30 FPS ArUco path zero-overhead (`Y`-plane only).
