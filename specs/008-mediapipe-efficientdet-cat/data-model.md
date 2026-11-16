# Phase 1 Data Model: High-Resolution Overhead Cat Detection & Reflection Glare Elimination

**Feature**: `008-mediapipe-efficientdet-cat`  
**Date**: 2026-11-16  
**Spec**: [spec.md](spec.md)

## 1. Model Asset & Configuration Constants

### Bundled Model Asset (`app/src/main/assets/efficientdet_lite2.tflite`)
- **Filename**: `efficientdet_lite2.tflite`
- **Architecture**: Google MediaPipe / TFLite `EfficientDet-Lite2` (COCO 80-class object detector with embedded TFLite Metadata)
- **Native Input Resolution**: `448 x 448` RGB (`MODEL_INPUT_WIDTH = 448`, `MODEL_INPUT_HEIGHT = 448`)
- **Target Category Allowlist**: `listOf("cat")` (`categoryName == "cat"`)
- **Default Confidence Threshold**: `DetectedCat.MIN_CAT_CONFIDENCE = 0.60f` (configurable down to `0.55f`)

---

## 2. Vision Pipeline Entities & Interfaces (`vision/`)

### `CatDetector` (`vision/CatDetector.kt`)
Extended with an optional `argbPixels: IntArray? = null` parameter (defaulting to `null` for backward compatibility with grayscale luminance callers and existing unit tests):

| Method | Signature | Description |
|--------|-----------|-------------|
| `detectCat` | `fun detectCat(lumaBytes: ByteArray, width: Int, height: Int, timestampMs: Long, excludedMarkerCornersPx: List<Point2D>?, argbPixels: IntArray? = null): DetectedCat?` | Evaluates an upright camera frame (`width x height`), using full-color `argbPixels` when provided (or `lumaBytes` fallback), filters strictly for `"cat"` with confidence $\ge$ `minConfidence` (`0.60f`), masks out the robot's `1.5x` expanded ArUco marker footprint, and returns the highest-confidence `DetectedCat?`. |

### `CatInferenceEngine` (`vision/MlCatDetector.kt`)
Hardware-decoupled interface used by `MlCatDetector`:

| Method | Signature | Description |
|--------|-----------|-------------|
| `runInference` | `fun runInference(rgbInputBuffer: ByteBuffer, inputWidth: Int, inputHeight: Int, timestampMs: Long): List<MlObjectCandidate>` | Runs on-device object detection on the resampled `inputWidth x inputHeight` (`448 x 448`) RGB buffer and returns candidate detections (`label`, `confidence`, normalized bounding box `[0..1]`). |

### `MediaPipeOnDeviceCatInferenceEngine` (`vision/MlCatDetector.kt`)
Production Android implementation of `CatInferenceEngine` using `com.google.mediapipe:tasks-vision`:
- Initializes `ObjectDetector` from `efficientdet_lite2.tflite` in `RunningMode.LIVE_STREAM` (using `objectDetector.detectAsync(mpImage, timestampMs)` bridged via `ResultListener`) with fallback to `RunningMode.IMAGE` if timestamps are non-monotonic.
- Configured with:
  - `setScoreThreshold(minConfidence)` (`0.60f`)
  - `setCategoryAllowlist(listOf("cat"))`
  - `setMaxResults(5)`
- Converts each MediaPipe `Detection` whose category is `"cat"` and `score >= minConfidence` into an `MlObjectCandidate`.
