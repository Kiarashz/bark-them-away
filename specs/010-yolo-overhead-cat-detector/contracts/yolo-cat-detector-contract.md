# Interface, Tensor & Build Contracts: Custom Fine-Tuned Overhead Cat Detector

**Feature**: `010-yolo-overhead-cat-detector` (`feature/switch-tflite-model`)  
**Date**: 2026-11-22  
**Spec**: [spec.md](../spec.md)

## 1. Model Asset & Tensor I/O Contract

- **Asset Path**: `app/src/main/assets/cat_detector_yolo11n_fp16.tflite` (`MlCatDetector.YOLO_CAT_MODEL_ASSET` / `YoloTfliteCatInferenceEngine.DEFAULT_YOLO_MODEL_ASSET`)
- **APK Packaging**: Uncompressed via `androidResources { noCompress += "tflite" }` so `AssetManager.openFd(...)` succeeds for read-only memory mapping (`FileChannel.MapMode.READ_ONLY`).
- **Input Tensor `[0]`**:
  - Shape: `[1, 448, 448, 3]` (`NHWC`)
  - Type: `FLOAT32`, native byte order
  - Value Range: `[0.0f, 1.0f]` (`uint8 / 255.0f`), RGB channel order
- **Output Tensor `[0]`**:
  - Shape: `[1, 5, 4116]` (production YOLO11n FP16 export) or `[1, N, 5]` (alternate channel-last export)
  - Type: `FLOAT32`
  - Channel Layout: `[0] = cx`, `[1] = cy`, `[2] = w`, `[3] = h`, `[4] = score` (single class `"cat"`)
  - Coordinate Space: Either normalized `[0.0, 1.0]` or pixel-scaled `[0.0, 448.0]` (auto-normalized whenever `max(cx, cy, w, h) > 1.5f`).

---

## 2. Internal Kotlin API Contracts

### `CatInferenceEngine` (`com.example.robotjcontrolerfixedcamera_as.vision`)

Preserved without breaking changes:

```kotlin
fun interface CatInferenceEngine : Closeable {
    fun runInference(
        rgbInputBuffer: ByteBuffer,
        inputWidth: Int,
        inputHeight: Int
    ): List<MlObjectCandidate>

    fun runInference(
        rgbInputBuffer: ByteBuffer,
        inputWidth: Int,
        inputHeight: Int,
        timestampMs: Long
    ): List<MlObjectCandidate> = runInference(
        rgbInputBuffer = rgbInputBuffer,
        inputWidth = inputWidth,
        inputHeight = inputHeight
    )

    override fun close() {}
}
```

### `YoloCatOutputDecoder` (`com.example.robotjcontrolerfixedcamera_as.vision`)

Pure-Kotlin (zero Android/LiteRT imports) decoding & preprocessing contract:

```kotlin
internal object YoloCatOutputDecoder {
    const val DEFAULT_NMS_IOU_THRESHOLD: Float = 0.45f
    const val MAX_DETECTION_RESULTS: Int = 5

    fun normalizeRgbToFloat(
        rgbInputBuffer: ByteBuffer,
        inputWidth: Int,
        inputHeight: Int,
        modelWidth: Int,
        modelHeight: Int,
        reusableBytes: ByteArray,
        reusableFloats: FloatArray,
        destFloatBuffer: ByteBuffer
    ): Boolean

    fun decode(
        output: Array<FloatArray>,
        modelWidth: Int,
        modelHeight: Int,
        minConfidence: Float = DetectedCat.MIN_CAT_CONFIDENCE,
        nmsIouThreshold: Float = DEFAULT_NMS_IOU_THRESHOLD,
        maxResults: Int = MAX_DETECTION_RESULTS,
        channelsFirstOverride: Boolean? = null
    ): List<MlObjectCandidate>

    fun applyNms(
        candidates: List<MlObjectCandidate>,
        iouThreshold: Float = DEFAULT_NMS_IOU_THRESHOLD,
        maxResults: Int = MAX_DETECTION_RESULTS
    ): List<MlObjectCandidate>

    fun iou(a: MlObjectCandidate, b: MlObjectCandidate): Float
}
```

**Behavioral Guarantees**:
- `normalizeRgbToFloat(...)`:
  - Returns `false` if `modelWidth <= 0`, `modelHeight <= 0`, `inputWidth != modelWidth`, `inputHeight != modelHeight`, or `rgbInputBuffer.capacity() < expectedBytes` or `rgbInputBuffer.limit() < expectedBytes`.
  - When valid, converts `R, G, B` uint8 bytes to `[0.0f, 1.0f]` floats in `destFloatBuffer` (rewound and ready for `Interpreter.run`) and returns `true`.
- `decode(...)`:
  - Handles both `[5, N]` (channel-first) and `[N, 5]` (channel-last) matrices cleanly (including small synthetic `N < 5`).
  - Filters out non-finite values, scores `< minConfidence`, and degenerate boxes (`right <= left || bottom <= top`).
  - Auto-normalizes pixel-scaled boxes (`max(cx, cy, bw, bh) > 1.5f`) by `modelWidth` / `modelHeight`.
  - Clamps all corners to `[0.0f, 1.0f]` and labels every candidate `MlCatDetector.CAT_CATEGORY_NAME` (`"cat"`).
  - Applies greedy NMS (`iou >= nmsIouThreshold` suppressed) sorted descending by confidence and capped at `maxResults` (`5`).

### `YoloTfliteCatInferenceEngine` (`com.example.robotjcontrolerfixedcamera_as.vision`)

```kotlin
internal class YoloTfliteCatInferenceEngine(
    context: Context,
    modelAssetPath: String = DEFAULT_YOLO_MODEL_ASSET,
    private val minConfidence: Float = DetectedCat.MIN_CAT_CONFIDENCE,
    private val nmsIouThreshold: Float = YoloCatOutputDecoder.DEFAULT_NMS_IOU_THRESHOLD,
    numThreads: Int = DEFAULT_NUM_THREADS
) : CatInferenceEngine {
    companion object {
        const val DEFAULT_YOLO_MODEL_ASSET = "cat_detector_yolo11n_fp16.tflite"
        const val DEFAULT_NUM_THREADS = 4
    }
}
```

**Behavioral Guarantees**:
- Executes synchronously in `runInference(...)` with zero `Bitmap` allocations and zero `CountDownLatch`/async callbacks (FR-001, FR-002).
- Returns `emptyList()` safely when closed, when input dimensions mismatch `[modelWidth, modelHeight]`, or when `rgbInputBuffer` is undersized (Edge Case: input mismatch).
- `close()` is idempotent, marks the engine closed via `AtomicBoolean`, and calls `interpreter.close()` safely inside `try-catch` (FR-007, Constitution Quality Gate #2).

### `MlCatDetector` & `DetectedCat` Contracts

- `DetectedCat.MIN_CAT_CONFIDENCE`: updated from `0.60f` to **`0.45f`** (FR-005).
- `MlCatDetector`:
  - Default factory inside `getOrCreateEngine()` instantiates `YoloTfliteCatInferenceEngine(context = ctx.applicationContext, minConfidence = minConfidence)`.
  - Preserves public constructor signature `(appContext: Context? = null, minConfidence: Float = DetectedCat.MIN_CAT_CONFIDENCE, inferenceEngine: CatInferenceEngine? = null)` and `CatDetector` / `Closeable` contracts unchanged (FR-006).
  - Preserves `MODEL_INPUT_WIDTH = 448`, `MODEL_INPUT_HEIGHT = 448`, `CAT_CATEGORY_NAME = "cat"`, `MIN_BOX_DIMENSION_PX = 8.0`, `ROBOT_EXCLUSION_MARGIN_MULTIPLIER = 1.5`, `MIN_EXCLUSION_OVERLAP_RATIO = 0.15`, and `isSemanticCatLabel(label)`.
  - Removes `EFFICIENTDET_LITE2_MODEL_ASSET`, `MediaPipeOnDeviceCatInferenceEngine`, and all `com.google.mediapipe.*` imports (FR-008).

---

## 3. Dependency & Asset Manifest Contract

### Gradle Version Catalog (`gradle/libs.versions.toml`) & App Build (`app/build.gradle.kts`)

- **Add**:
  - `[versions]`: `litert = "1.4.0"`
  - `[libraries]`: `litert = { group = "com.google.ai.edge.litert", name = "litert", version.ref = "litert" }`
  - `app/build.gradle.kts`: `implementation(libs.litert)`
- **Remove**:
  - `[versions]`: `mediapipeTasksVision`
  - `[libraries]`: `mediapipe-tasks-vision`
  - `app/build.gradle.kts`: `implementation(libs.mediapipe.tasks.vision)`
- **Preserve**:
  - `androidResources { noCompress += "tflite" }`

### Bundled Production Assets (`app/src/main/assets/`)

| Asset | Action | Verification Rule |
|---|---|---|
| `cat_detector_yolo11n_fp16.tflite` | **Keep** | Present, uncompressed in APK, ~5.07 MB (`5,315,920` bytes) |
| `repellent_sounds/*.mp3` | **Keep** | Unchanged (Feature 005/007) |
| `efficientdet_lite2.tflite` | **Delete** | Must not exist in source tree or packaged APK |
| `coco_labels.txt` | **Delete** | Must not exist in source tree or packaged APK |
| `haarcascade_frontalcatface_extended.xml` | **Delete** | Verified unreferenced; must not exist in source tree or packaged APK |
