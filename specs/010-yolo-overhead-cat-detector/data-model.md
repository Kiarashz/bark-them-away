# Data Model: Custom Fine-Tuned Overhead Cat Detector

**Feature**: `010-yolo-overhead-cat-detector` (`feature/switch-tflite-model`)  
**Date**: 2026-11-22  
**Spec**: [spec.md](spec.md)

## Entities & Value Objects

### 1. Custom Overhead Cat Detection Model Asset (`cat_detector_yolo11n_fp16.tflite`)

**Location**: `app/src/main/assets/cat_detector_yolo11n_fp16.tflite`  
**Packaging**: Uncompressed (`androidResources { noCompress += "tflite" }`)  
**Size**: `5,315,920` bytes (~5.07 MB; 56.2% smaller than retired `efficientdet_lite2.tflite` at 12,138,859 bytes)

| Tensor | Index | Shape | Data Type | Semantics |
|---|---:|---|---|---|
| Input | 0 | `[1, 448, 448, 3]` | `FLOAT32` | Upright RGB image normalized linearly from `[0, 255]` uint8 to `[0.0f, 1.0f]` (`R, G, B` channel order) |
| Output | 0 | `[1, 5, 4116]` (decoder also supports `[1, N, 5]`) | `FLOAT32` | Single-class `"cat"` predictions per anchor: `[cx, cy, w, h, score]` in normalized `[0, 1]` or pixel `[0, 448]` coordinates |

---

### 2. `YoloCatOutputDecoder` (Pure-Kotlin Tensor Codec & Post-Processor)

**Package**: `com.example.robotjcontrolerfixedcamera_as.vision`  
**Kind**: Stateless `internal object` (zero Android or LiteRT imports; 100% JVM-testable)

| Constant / Parameter | Type | Default / Value | Description |
|---|---|---|---|
| `DEFAULT_NMS_IOU_THRESHOLD` | `Float` | `0.45f` | Greedy NMS suppression IoU threshold (FR-004) |
| `MAX_DETECTION_RESULTS` | `Int` | `5` | Hard cap on post-NMS candidates returned per frame (FR-004) |
| `PIXEL_COORD_THRESHOLD` | `Float` | `1.5f` | If `max(cx, cy, w, h) > 1.5f`, coordinates are treated as pixel-scaled and divided by `modelWidth` / `modelHeight` (FR-003) |
| `U8_TO_UNIT_FLOAT` | `FloatArray(256)` | `i / 255.0f` | Precomputed lookup table for zero-division RGB byte normalization |

**Validation & Transformation Rules**:
1. **Input RGB Normalization (`normalizeRgbToFloat`)**:
   - Requires `inputWidth == modelWidth`, `inputHeight == modelHeight`, `modelWidth > 0`, `modelHeight > 0`.
   - Requires `rgbInputBuffer.capacity() >= expectedBytes` and `rgbInputBuffer.limit() >= expectedBytes` where `expectedBytes = modelWidth * modelHeight * 3`.
   - Returns `false` safely without throwing if any dimension or buffer check fails.
   - Rewinds `rgbInputBuffer`, converts each unsigned byte `u8` to `U8_TO_UNIT_FLOAT[u8]` in `[0.0f, 1.0f]`, writes into destination float buffer, and rewinds destination buffer.
2. **Output Layout Resolution (`isChannelsFirst`)**:
   - Given `dim1 = output.size` and `dim2 = output.firstOrNull()?.size ?: 0`:
     - If `dim1 <= 0 || dim2 <= 0 || max(dim1, dim2) < 5` → invalid/empty (return `emptyList()`).
     - If `dim1 == 5 && dim2 != 5` → `true` (`[1, 5, N]`, channel-first).
     - If `dim2 == 5 && dim1 != 5` → `false` (`[1, N, 5]`, channel-last).
     - If `dim1 == 5 && dim2 == 5` → `true` (default channel-first unless explicitly overridden).
     - Otherwise → `dim1 < dim2 && dim1 >= 5`.
3. **Candidate Decoding & Clamping (`decode`)**:
   - Rejects any anchor with non-finite values (`!isFinite()`) or `score < minConfidence`.
   - Normalizes pixel-scaled boxes when `max(max(cx, cy), max(bw, bh)) > 1.5f` using `modelWidth.toFloat()` and `modelHeight.toFloat()`.
   - Converts center-size `(cx, cy, bw, bh)` to corners `(left, top, right, bottom)` clamped to `[0f, 1f]`.
   - Discards degenerate boxes where `right <= left || bottom <= top`.
   - Emits `MlObjectCandidate(label = "cat", confidence = score.coerceIn(0f, 1f), normalizedTop = top, normalizedLeft = left, normalizedBottom = bottom, normalizedRight = right)`.
4. **Greedy Non-Maximum Suppression (`applyNms`)**:
   - Sorts candidates strictly descending by `confidence`.
   - Iterates in score order: keeps candidate if `iou(candidate, existing) < nmsIouThreshold` for all previously kept candidates.
   - Stops once `kept.size >= maxResults` (`5`).

---

### 3. `YoloTfliteCatInferenceEngine` (Synchronous LiteRT Adapter)

**Package**: `com.example.robotjcontrolerfixedcamera_as.vision`  
**Kind**: `internal class` implementing `CatInferenceEngine` (`Closeable`)

| Field / Resource | Type | Lifecycle / Ownership | Description |
|---|---|---|---|
| `modelBuffer` | `MappedByteBuffer` | Read-only mmap from APK asset | Zero-copy model weights (`cat_detector_yolo11n_fp16.tflite`) |
| `interpreter` | `org.tensorflow.lite.Interpreter` | Created in init; released in `close()` | LiteRT CPU interpreter configured with `numThreads = 4` |
| `modelHeight`, `modelWidth` | `Int` | Derived from `inputTensor(0).shape()` | Expected `448`, `448` |
| `outputShape` | `IntArray` | Derived from `outputTensor(0).shape()` | Expected `[1, 5, 4116]` (or `[1, N, 5]`) |
| `reusableInputBytes` | `ByteArray` | Preallocated once (`W * H * 3`) | Bulk read target from `rgbInputBuffer` |
| `reusableInputFloats` | `FloatArray` | Preallocated once (`W * H * 3`) | LUT-normalized float32 RGB staging array |
| `inputFloatBuffer` | `ByteBuffer` (direct, native order) | Preallocated once (`W * H * 3 * 4`) | Direct float32 input tensor passed to `interpreter.run(...)` |
| `outputArray` | `Array<Array<FloatArray>>` | Preallocated once (`[B, D1, D2]`) | Output tensor target passed to `interpreter.run(...)` |
| `closed` | `AtomicBoolean` | Starts `false`; transitions `false -> true` | Guards `runInference` against post-close native calls and makes `close()` idempotent |

**State Transitions**:

```text
          init (mmap asset + Interpreter(4 threads))
[UNINIT] ────────────────────────────────────────────► [READY]
                                                        │   ▲
                                   runInference()       │   │ synchronous:
                                   (if !closed)         └───┘ validate -> LUT normalize
                                                        │     -> interpreter.run()
                                                        │     -> YoloCatOutputDecoder.decode()
                              close() (idempotent)      ▼
                                                    [CLOSED]
                                         (interpreter.close(); future calls return emptyList())
```

---

### 4. `MlObjectCandidate` (Existing Intermediate Value Object — Unchanged)

**Package**: `com.example.robotjcontrolerfixedcamera_as.vision`  
**Fields**: `label: String` (always `"cat"` from YOLO engine), `confidence: Float`, `normalizedTop: Float`, `normalizedLeft: Float`, `normalizedBottom: Float`, `normalizedRight: Float`.

---

### 5. `DetectedCat` & `CatBoundingBoxPx` (Domain Model — Threshold Updated)

**Package**: `com.example.robotjcontrolerfixedcamera_as.domain.model`

| Property / Constant | Previous Value | New Value | Validation / Invariant |
|---|---|---|---|
| `DetectedCat.MIN_CAT_CONFIDENCE` | `0.60f` | **`0.45f`** | Default confidence threshold for `MlCatDetector` and `YoloTfliteCatInferenceEngine` (FR-005) |
| `boundingBoxPx` | `CatBoundingBoxPx` | Unchanged | Clamped to `[0..frameWidthPx, 0..frameHeightPx]`, `widthPx >= 8.0 && heightPx >= 8.0` |
| `groundContactPx` | `Point2D` | Unchanged | `x = (left + right) / 2`, `y = bottom * 0.9 + top * 0.1` |
| `confidence` | `Float` | Unchanged | Must be in `[0.0f, 1.0f]` and `>= minConfidence` |
| `floorPositionMeters` | `Point2D?` | Unchanged | Projected via homography $H$ in `ControllerViewModel` |

---

### End-to-End Frame Data Flow

```text
CameraFrameAnalyzer (CameraX YUV_420_888, ~5 Hz conflated on visionScope)
  │  upright full-color argbPixels + upright lumaBytes + smoothed robot marker corners
  ▼
MlCatDetector.detectCat(...) [synchronized on inferenceLock]
  │  resamples into reusable 448x448x3 direct RGB ByteBuffer
  ▼
YoloTfliteCatInferenceEngine.runInference(rgbInputBuffer, 448, 448) [synchronous]
  │  1. YoloCatOutputDecoder.normalizeRgbToFloat(...) -> direct float32 [0.0, 1.0] buffer
  │  2. LiteRT Interpreter.run(inputFloatBuffer, outputArray) [4 CPU threads]
  │  3. YoloCatOutputDecoder.decode(outputArray[0], ...) -> threshold >= minConfidence + greedy NMS (0.45 IoU, max 5)
  ▼
List<MlObjectCandidate> (label = "cat", normalized [0, 1] boxes)
  ▼
MlCatDetector downstream filters [unchanged]
  │  1. isSemanticCatLabel("cat") & confidence >= minConfidence (default 0.45f)
  │  2. Scale to frameWidthPx x frameHeightPx & clamp via CatBoundingBoxPx.clamped(...)
  │  3. Enforce MIN_BOX_DIMENSION_PX (8.0 px)
  │  4. Reject >= 15% overlap with 1.5x expanded robot ArUco chassis box
  │  5. Select maxByOrNull { it.confidence }
  ▼
DetectedCat? -> ControllerViewModel.onCatDetectionProcessed(...)
  ├─ Manual & Auto modes: 100%-volume random repellent sound + 15s holdover (Feature 007)
  └─ Auto mode only: project groundContactPx via H -> update Point B (15 cm deadband) -> navigate
```
