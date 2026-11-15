# Vision Contract: On-Device ML Cat Detection (`CatDetector` & `MlCatDetector`)

**Feature**: `006-ml-overhead-cat-detection`  
**Date**: 2026-11-14

## 1. Preserved `CatDetector` Functional Interface (`vision/CatDetector.kt`)

```kotlin
package com.example.robotjcontrolerfixedcamera_as.vision

import com.example.robotjcontrolerfixedcamera_as.domain.model.DetectedCat
import com.example.robotjcontrolerfixedcamera_as.domain.model.Point2D

fun interface CatDetector {
    fun detectCat(
        lumaBytes: ByteArray,
        width: Int,
        height: Int,
        timestampMs: Long,
        excludedMarkerCornersPx: List<Point2D>?
    ): DetectedCat?
}
```

- **Contract Invariants**:
  - Must be safe to invoke from `Dispatchers.Default` inside `CameraFrameAnalyzer`'s conflated ~5 Hz (`200 ms`) cat detection coroutine without blocking 30 FPS ArUco marker tracking.
  - Must return `null` when no `"cat"` object meets `minConfidence` (`0.45f`), when inputs are invalid (`width <= 0`, `height <= 0`, `lumaBytes.size < width * height`), or when all candidate cat bounding boxes overlap the excluded robot chassis footprint (`excludedMarkerCornersPx`).
  - When one or more valid cats are detected, must return the single `DetectedCat` with the highest `confidence`, with `boundingBoxPx` clamped to `[0.0..width, 0.0..height]` and `groundContactPx` set in upright pixel coordinates.

---

## 2. `MlCatDetector` Implementation Contract (`vision/MlCatDetector.kt`)

```kotlin
class MlCatDetector(
    private val appContext: Context? = null,
    private val minConfidence: Float = DetectedCat.MIN_CAT_CONFIDENCE,
    private val inferenceEngine: CatInferenceEngine? = null
) : CatDetector
```

- **Bundled Model Assets (`app/src/main/assets/`)**:
  - `coco_ssd_mobilenet_v1.tflite`: Quantized 8-bit COCO SSD MobileNet V1 TFLite model (`300x300x3` `UINT8` input tensor; 4 float output tensors: `locations`, `classes`, `scores`, `numDetections`).
  - `coco_labels.txt`: Standard 90-line COCO label map where `"cat"` is mapped to its corresponding class index.
  - Configured with `noCompress += "tflite"` in `app/build.gradle.kts` so `AssetManager.openFd("coco_ssd_mobilenet_v1.tflite")` memory-maps the model directly via `MappedByteBuffer`.
- **Resource Lifecycle**:
  - Uses a pre-allocated reusable direct `ByteBuffer` (`1 * 300 * 300 * 3` bytes) synchronized across single-flight invocations so zero full-frame `Bitmap` or per-frame tensor buffers are allocated on the heap.
  - Provides `close()` to release the underlying TFLite `Interpreter` when the detector is disposed.

---

## 3. Integration Contract with `ControllerScreen` & `OpenCvCatDetector`

- `ControllerScreen` instantiates `MlCatDetector(appContext = context.applicationContext)` and passes it to `CameraFrameAnalyzer(catDetector = ...)`.
- `OpenCvCatDetector` is updated to delegate to `MlCatDetector` (removing the naive `absdiff` 45x45 box filter contrast heuristic and frontal-face Haar cascade) so any caller referencing `OpenCvCatDetector` or `MlCatDetector` receives the on-device ML cat detector behavior.
