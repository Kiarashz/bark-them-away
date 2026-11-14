# Phase 1 Data Model: On-Device ML Cat Detection for Overhead Camera

**Feature**: `006-ml-overhead-cat-detection`  
**Date**: 2026-11-14  
**Spec**: [spec.md](spec.md)

## 1. Domain & Vision Entities

### `MlObjectCandidate` (`vision/MlCatDetector.kt`)
Represents a raw candidate object bounding box emitted by the on-device ML object detection inference engine before semantic class filtering, confidence thresholding, coordinate scaling, or robot exclusion masking.

| Field | Type | Constraints & Semantics |
|-------|------|-------------------------|
| `label` | `String` | Normalized semantic class label from the COCO label map (e.g., `"cat"`, `"chair"`, `"person"`, `"dog"`). |
| `confidence` | `Float` | Model prediction score in `[0.0f, 1.0f]`. |
| `normalizedTop` | `Float` | Top edge in normalized `[0.0, 1.0]` model input coordinates. |
| `normalizedLeft` | `Float` | Left edge in normalized `[0.0, 1.0]` model input coordinates. |
| `normalizedBottom` | `Float` | Bottom edge in normalized `[0.0, 1.0]` model input coordinates. |
| `normalizedRight` | `Float` | Right edge in normalized `[0.0, 1.0]` model input coordinates. |

---

### `CatInferenceEngine` (`vision/MlCatDetector.kt`)
Hardware-decoupled functional interface encapsulating the underlying neural network runtime (TFLite `Interpreter`) so `MlCatDetector` can be deterministically unit-tested on the JVM without native JNI dependencies.

| Method | Signature | Description |
|--------|-----------|-------------|
| `runInference` | `fun runInference(rgbInputBuffer: ByteBuffer, inputWidth: Int, inputHeight: Int): List<MlObjectCandidate>` | Executes object detection on the `300x300x3` RGB `ByteBuffer` and returns raw candidate detections. |

---

### `DetectedCat` (`domain/model/DetectedCat.kt` — Preserved Existing Model)
Represents a validated cat detection in upright camera frame pixel coordinates.

| Field | Type | Validation Rules |
|-------|------|------------------|
| `boundingBoxPx` | `CatBoundingBoxPx` | Clamped to `[0.0..frameWidthPx, 0.0..frameHeightPx]`, `right > left`, `bottom > top`. |
| `groundContactPx` | `Point2D` | Default: `Point2D(x = (left + right) / 2.0, y = bottom * 0.9 + top * 0.1)`. |
| `confidence` | `Float` | In `[0.0f, 1.0f]`, $\ge$ `minConfidence` (default `DetectedCat.MIN_CAT_CONFIDENCE = 0.45f`). |
| `timestampMs` | `Long` | Frame capture timestamp (`SystemClock.elapsedRealtime()`). |
| `frameWidthPx` | `Int` | Upright frame width in pixels ($> 0$). |
| `frameHeightPx` | `Int` | Upright frame height in pixels ($> 0$). |
| `floorPositionMeters` | `Point2D?` | Populated by `ControllerViewModel` via `homographySolver.imageToFloor(groundContactPx, matrixH)`. |

---

## 2. Filtering, Clamping, and Robot Self-Exclusion Rules (`MlCatDetector`)

For each upright camera frame `(lumaBytes, width, height, timestampMs, excludedMarkerCornersPx)`:

1. **Input Dimension & Buffer Guard**:
   - If `width <= 0 || height <= 0 || lumaBytes.size < width * height`, immediately return `null`.
2. **Downscale & Tensor Population**:
   - Resample the `width x height` frame into the model's `300 x 300` input grid using area/bilinear sampling into a reusable direct `ByteBuffer` (`300 * 300 * 3` bytes) with $(R, G, B)$ channels populated from the frame without allocating full-frame `Bitmap` objects.
3. **Semantic Class & Confidence Filtering (`FR-005`, `FR-006`)**:
   - Evaluate candidates returned by `CatInferenceEngine.runInference(...)`.
   - Retain **only** candidates where `label.equals("cat", ignoreCase = true)` and `confidence >= minConfidence` (`0.45f`).
   - All non-cat COCO classes (e.g., `"chair"`, `"couch"`, `"dining table"`, `"tv"`, `"refrigerator"`, `"person"`, `"bed"`, `"potted plant"`) and background detections are rejected.
4. **Coordinate Projection & Boundary Clamping (`FR-009`)**:
   - Scale normalized box coordinates `[normalizedLeft, normalizedTop, normalizedRight, normalizedBottom]` by `(width, height)` and clamp to `[0.0..width, 0.0..height]` via `CatBoundingBoxPx.clamped(...)`.
   - Reject degenerate boxes (`right <= left`, `bottom <= top`, or width/height $< 8\text{ px}$).
5. **Robot Chassis Exclusion Masking (`FR-007`)**:
   - When `excludedMarkerCornersPx` is non-empty, compute the expanded robot chassis bounding box around the 4 ArUco marker corners (`margin = 1.5 * max(markerWidth, markerHeight).coerceAtLeast(24.0)`).
   - Reject any candidate cat bounding box whose intersection area with the robot chassis box is $\ge 15\%$ of the smaller box's area (`interArea / minBoxArea >= 0.15`).
6. **Highest-Confidence Selection (`FR-008`)**:
   - If multiple valid `"cat"` detections remain, return `candidates.maxByOrNull { it.confidence }`.
   - If none remain, return `null`.
