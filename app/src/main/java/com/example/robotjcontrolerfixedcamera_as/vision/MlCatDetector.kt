package com.example.robotjcontrolerfixedcamera_as.vision

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.RectF
import android.util.Log
import com.example.robotjcontrolerfixedcamera_as.domain.model.CatBoundingBoxPx
import com.example.robotjcontrolerfixedcamera_as.domain.model.DetectedCat
import com.example.robotjcontrolerfixedcamera_as.domain.model.Point2D
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.objectdetector.ObjectDetector
import com.google.mediapipe.tasks.vision.objectdetector.ObjectDetectorResult
import java.io.Closeable
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.max
import kotlin.math.min

/**
 * Raw candidate object detection emitted by the on-device ML inference engine before
 * semantic class filtering, confidence thresholding, coordinate clamping, or robot exclusion masking.
 */
data class MlObjectCandidate(
    val label: String,
    val confidence: Float,
    val normalizedTop: Float,
    val normalizedLeft: Float,
    val normalizedBottom: Float,
    val normalizedRight: Float
)

/**
 * Hardware-decoupled functional interface encapsulating the underlying neural network runtime
 * (on-device MediaPipe Tasks Vision + EfficientDet-Lite2 object detector) so [MlCatDetector] can be
 * deterministically unit-tested on the JVM without requiring Android runtime or JNI libraries.
 */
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

/**
 * On-device Machine Learning cat detector ([CatDetector]) powered by Google MediaPipe Tasks Vision
 * (`com.google.mediapipe:tasks-vision`) and the bundled `efficientdet_lite2.tflite` model (`448x448`
 * input resolution) to reliably track top-down cats while eliminating cabinet glare and reflection
 * false positives (`008 FR-001..FR-007`).
 *
 * Key properties:
 * 1. Filters strictly for `categoryName == "cat"` (`categoryAllowlist = listOf("cat")`).
 * 2. Enforces `scoreThreshold = 0.60f` (`DetectedCat.MIN_CAT_CONFIDENCE`) to drop low-confidence
 *    glare hallucinations.
 * 3. Accepts full-color upright `argbPixels` from CameraX `YUV_420_888` `ImageProxy` frames (as well
 *    as grayscale `lumaBytes` fallback for unit tests).
 * 4. Excludes any candidate overlapping the `1.5x`-expanded robot ArUco marker footprint (`>= 15%`).
 */
class MlCatDetector(
    private val appContext: Context? = null,
    private val minConfidence: Float = DetectedCat.MIN_CAT_CONFIDENCE,
    private val inferenceEngine: CatInferenceEngine? = null
) : CatDetector, Closeable {

    private val closed = AtomicBoolean(false)
    private val inferenceLock = Any()
    private val reusableRgbBuffer: ByteBuffer =
        ByteBuffer.allocateDirect(MODEL_INPUT_WIDTH * MODEL_INPUT_HEIGHT * 3)
            .order(ByteOrder.nativeOrder())

    @Volatile
    private var resolvedEngine: CatInferenceEngine? = inferenceEngine

    private fun getOrCreateEngine(): CatInferenceEngine? {
        if (closed.get()) return null
        val existing = resolvedEngine
        if (existing != null) return existing
        val ctx = appContext ?: return null
        synchronized(inferenceLock) {
            if (closed.get()) return null
            resolvedEngine?.let { return it }
            return try {
                val created = MediaPipeOnDeviceCatInferenceEngine(
                    context = ctx.applicationContext,
                    minConfidence = minConfidence
                )
                resolvedEngine = created
                created
            } catch (t: Throwable) {
                try {
                    Log.e(TAG, "Failed to initialize MediaPipeOnDeviceCatInferenceEngine", t)
                } catch (_: Throwable) {}
                null
            }
        }
    }

    override fun detectCat(
        lumaBytes: ByteArray,
        width: Int,
        height: Int,
        timestampMs: Long,
        excludedMarkerCornersPx: List<Point2D>?
    ): DetectedCat? = detectCat(
        lumaBytes = lumaBytes,
        width = width,
        height = height,
        timestampMs = timestampMs,
        excludedMarkerCornersPx = excludedMarkerCornersPx,
        argbPixels = null
    )

    override fun detectCat(
        lumaBytes: ByteArray,
        width: Int,
        height: Int,
        timestampMs: Long,
        excludedMarkerCornersPx: List<Point2D>?,
        argbPixels: IntArray?
    ): DetectedCat? {
        if (closed.get()) return null
        val hasValidColor = argbPixels != null && argbPixels.size >= width * height
        if (width <= 0 || height <= 0 || (!hasValidColor && lumaBytes.size < width * height)) {
            return null
        }

        val engine = getOrCreateEngine() ?: return null

        return try {
            val rawCandidates = synchronized(inferenceLock) {
                if (closed.get()) return null
                if (hasValidColor && argbPixels != null) {
                    populateResampledRgbBufferFromArgb(
                        argbPixels = argbPixels,
                        srcWidth = width,
                        srcHeight = height,
                        destBuffer = reusableRgbBuffer,
                        dstWidth = MODEL_INPUT_WIDTH,
                        dstHeight = MODEL_INPUT_HEIGHT
                    )
                } else {
                    populateResampledRgbBufferFromLuma(
                        lumaBytes = lumaBytes,
                        srcWidth = width,
                        srcHeight = height,
                        destBuffer = reusableRgbBuffer,
                        dstWidth = MODEL_INPUT_WIDTH,
                        dstHeight = MODEL_INPUT_HEIGHT
                    )
                }
                engine.runInference(
                    rgbInputBuffer = reusableRgbBuffer,
                    inputWidth = MODEL_INPUT_WIDTH,
                    inputHeight = MODEL_INPUT_HEIGHT,
                    timestampMs = timestampMs
                )
            }

            val excludedRobotBox = computeExcludedRobotChassisBox(
                markerCornersPx = excludedMarkerCornersPx,
                frameWidthPx = width,
                frameHeightPx = height
            )

            val validCats = ArrayList<DetectedCat>()
            for (candidate in rawCandidates) {
                if (!isSemanticCatLabel(candidate.label)) continue
                if (candidate.confidence < minConfidence) continue

                val leftPx = candidate.normalizedLeft.toDouble() * width.toDouble()
                val topPx = candidate.normalizedTop.toDouble() * height.toDouble()
                val rightPx = candidate.normalizedRight.toDouble() * width.toDouble()
                val bottomPx = candidate.normalizedBottom.toDouble() * height.toDouble()

                val clampedBox = CatBoundingBoxPx.clamped(
                    left = leftPx,
                    top = topPx,
                    right = rightPx,
                    bottom = bottomPx,
                    frameWidthPx = width,
                    frameHeightPx = height
                ) ?: continue

                if (clampedBox.widthPx < MIN_BOX_DIMENSION_PX ||
                    clampedBox.heightPx < MIN_BOX_DIMENSION_PX
                ) {
                    continue
                }

                if (excludedRobotBox != null && overlaps(clampedBox, excludedRobotBox)) {
                    continue
                }

                validCats.add(
                    DetectedCat(
                        boundingBoxPx = clampedBox,
                        confidence = candidate.confidence.coerceIn(0.0f, 1.0f),
                        timestampMs = timestampMs,
                        frameWidthPx = width,
                        frameHeightPx = height
                    )
                )
            }

            validCats.maxByOrNull { it.confidence }
        } catch (t: Throwable) {
            try {
                Log.e(TAG, "MediaPipe EfficientDet-Lite2 cat detection error", t)
            } catch (_: Throwable) {}
            null
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        synchronized(inferenceLock) {
            try {
                resolvedEngine?.close()
            } catch (_: Throwable) {
            } finally {
                resolvedEngine = null
            }
        }
    }

    private fun populateResampledRgbBufferFromArgb(
        argbPixels: IntArray,
        srcWidth: Int,
        srcHeight: Int,
        destBuffer: ByteBuffer,
        dstWidth: Int,
        dstHeight: Int
    ) {
        destBuffer.clear()
        for (dy in 0 until dstHeight) {
            val sy = (dy * srcHeight) / dstHeight
            val rowOffset = sy * srcWidth
            for (dx in 0 until dstWidth) {
                val sx = (dx * srcWidth) / dstWidth
                val argb = argbPixels[rowOffset + sx]
                destBuffer.put(((argb shr 16) and 0xFF).toByte())
                destBuffer.put(((argb shr 8) and 0xFF).toByte())
                destBuffer.put((argb and 0xFF).toByte())
            }
        }
        destBuffer.rewind()
    }

    private fun populateResampledRgbBufferFromLuma(
        lumaBytes: ByteArray,
        srcWidth: Int,
        srcHeight: Int,
        destBuffer: ByteBuffer,
        dstWidth: Int,
        dstHeight: Int
    ) {
        destBuffer.clear()
        for (dy in 0 until dstHeight) {
            val sy = (dy * srcHeight) / dstHeight
            val rowOffset = sy * srcWidth
            for (dx in 0 until dstWidth) {
                val sx = (dx * srcWidth) / dstWidth
                val luma = lumaBytes[rowOffset + sx]
                destBuffer.put(luma)
                destBuffer.put(luma)
                destBuffer.put(luma)
            }
        }
        destBuffer.rewind()
    }

    /**
     * Computes an expanded exclusion bounding box around the robot's detected ArUco marker
     * (1.5x marker span margin) so the robot chassis and wheels are never mistaken for a cat (FR-005).
     */
    internal fun computeExcludedRobotChassisBox(
        markerCornersPx: List<Point2D>?,
        frameWidthPx: Int,
        frameHeightPx: Int
    ): CatBoundingBoxPx? {
        if (markerCornersPx.isNullOrEmpty()) return null
        val minX = markerCornersPx.minOf { it.x }
        val maxX = markerCornersPx.maxOf { it.x }
        val minY = markerCornersPx.minOf { it.y }
        val maxY = markerCornersPx.maxOf { it.y }
        val span = max(maxX - minX, maxY - minY).coerceAtLeast(24.0)
        val margin = span * ROBOT_EXCLUSION_MARGIN_MULTIPLIER
        return CatBoundingBoxPx.clamped(
            left = minX - margin,
            top = minY - margin,
            right = maxX + margin,
            bottom = maxY + margin,
            frameWidthPx = frameWidthPx,
            frameHeightPx = frameHeightPx
        )
    }

    internal fun overlaps(a: CatBoundingBoxPx, b: CatBoundingBoxPx): Boolean {
        val interLeft = max(a.left, b.left)
        val interTop = max(a.top, b.top)
        val interRight = min(a.right, b.right)
        val interBottom = min(a.bottom, b.bottom)
        if (interRight <= interLeft || interBottom <= interTop) return false
        val interArea = (interRight - interLeft) * (interBottom - interTop)
        val minBoxArea = min(a.widthPx * a.heightPx, b.widthPx * b.heightPx).coerceAtLeast(1.0)
        return (interArea / minBoxArea) >= MIN_EXCLUSION_OVERLAP_RATIO
    }

    companion object {
        private const val TAG = "MlCatDetector"
        const val EFFICIENTDET_LITE2_MODEL_ASSET = "efficientdet_lite2.tflite"
        const val MODEL_INPUT_WIDTH = 448
        const val MODEL_INPUT_HEIGHT = 448
        const val CAT_CATEGORY_NAME = "cat"
        private const val MIN_BOX_DIMENSION_PX = 8.0
        private const val ROBOT_EXCLUSION_MARGIN_MULTIPLIER = 1.5
        private const val MIN_EXCLUSION_OVERLAP_RATIO = 0.15

        /**
         * Strictly matches ONLY `categoryName == "cat"` (case-insensitive) per 008 FR-002.
         */
        internal fun isSemanticCatLabel(label: String): Boolean {
            return label.trim().equals(CAT_CATEGORY_NAME, ignoreCase = true)
        }
    }
}

/**
 * Production on-device Google MediaPipe Tasks Vision (`com.google.mediapipe:tasks-vision`) +
 * EfficientDet-Lite2 (`efficientdet_lite2.tflite`) inference engine (`008 FR-001..FR-004`).
 *
 * Configured with:
 * - `modelAssetPath = "efficientdet_lite2.tflite"`
 * - `RunningMode.LIVE_STREAM` invoking `objectDetector.detectAsync(mpImage, monotonicTimestampMs)`
 * - `scoreThreshold = 0.60f` (`minConfidence`, configurable `0.55f..0.60f`)
 * - `categoryAllowlist = listOf("cat")`
 */
internal class MediaPipeOnDeviceCatInferenceEngine(
    context: Context,
    private val minConfidence: Float = DetectedCat.MIN_CAT_CONFIDENCE
) : CatInferenceEngine {

    private val lastTimestampMs = AtomicLong(0L)
    private val activeLatchRef = AtomicReference<CountDownLatch?>(null)
    private val latestAsyncResultRef = AtomicReference<ObjectDetectorResult?>(null)

    private val liveStreamDetector: ObjectDetector = run {
        val baseOptions = BaseOptions.builder()
            .setModelAssetPath(MlCatDetector.EFFICIENTDET_LITE2_MODEL_ASSET)
            .build()

        val options = ObjectDetector.ObjectDetectorOptions.builder()
            .setBaseOptions(baseOptions)
            .setRunningMode(RunningMode.LIVE_STREAM)
            .setScoreThreshold(minConfidence.coerceIn(0.55f, 0.90f))
            .setCategoryAllowlist(listOf(MlCatDetector.CAT_CATEGORY_NAME))
            .setMaxResults(MAX_DETECTION_RESULTS)
            .setResultListener { result, _ ->
                latestAsyncResultRef.set(result)
                activeLatchRef.get()?.countDown()
            }
            .setErrorListener { error ->
                Log.w(TAG, "MediaPipe LIVE_STREAM ObjectDetector error: ${error.message}")
                activeLatchRef.get()?.countDown()
            }
            .build()

        ObjectDetector.createFromOptions(context, options)
    }

    private var reusablePixels = IntArray(0)
    private var reusableBitmap: Bitmap? = null

    override fun runInference(
        rgbInputBuffer: ByteBuffer,
        inputWidth: Int,
        inputHeight: Int
    ): List<MlObjectCandidate> = runInference(
        rgbInputBuffer = rgbInputBuffer,
        inputWidth = inputWidth,
        inputHeight = inputHeight,
        timestampMs = lastTimestampMs.incrementAndGet()
    )

    override fun runInference(
        rgbInputBuffer: ByteBuffer,
        inputWidth: Int,
        inputHeight: Int,
        timestampMs: Long
    ): List<MlObjectCandidate> {
        if (inputWidth <= 0 || inputHeight <= 0) return emptyList()
        val pixelCount = inputWidth * inputHeight
        if (rgbInputBuffer.remaining() < pixelCount * 3) return emptyList()

        if (reusablePixels.size < pixelCount) {
            reusablePixels = IntArray(pixelCount)
        }
        val bitmap = reusableBitmap?.takeIf {
            !it.isRecycled && it.width == inputWidth && it.height == inputHeight
        } ?: Bitmap.createBitmap(inputWidth, inputHeight, Bitmap.Config.ARGB_8888).also {
            reusableBitmap = it
        }

        rgbInputBuffer.rewind()
        for (i in 0 until pixelCount) {
            val r = rgbInputBuffer.get().toInt() and 0xFF
            val g = rgbInputBuffer.get().toInt() and 0xFF
            val b = rgbInputBuffer.get().toInt() and 0xFF
            reusablePixels[i] = Color.rgb(r, g, b)
        }
        bitmap.setPixels(reusablePixels, 0, inputWidth, 0, 0, inputWidth, inputHeight)

        // Ensure strictly monotonically increasing timestamp required by MediaPipe detectAsync()
        val prevTs = lastTimestampMs.get()
        val monotonicTs = if (timestampMs > prevTs) timestampMs else (prevTs + 1L)
        lastTimestampMs.set(monotonicTs)

        val latch = CountDownLatch(1)
        latestAsyncResultRef.set(null)
        activeLatchRef.set(latch)

        val mpImage = BitmapImageBuilder(bitmap).build()
        liveStreamDetector.detectAsync(mpImage, monotonicTs)
        latch.await(INFERENCE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        activeLatchRef.compareAndSet(latch, null)

        val detectionResult = latestAsyncResultRef.getAndSet(null) ?: return emptyList()
        val candidates = ArrayList<MlObjectCandidate>()

        for (detection in detectionResult.detections()) {
            val box: RectF = detection.boundingBox()
            for (category in detection.categories()) {
                val categoryName = category.categoryName() ?: continue
                val score = category.score()
                if (MlCatDetector.isSemanticCatLabel(categoryName) && score >= minConfidence) {
                    candidates.add(
                        MlObjectCandidate(
                            label = MlCatDetector.CAT_CATEGORY_NAME,
                            confidence = score,
                            normalizedTop = box.top / inputHeight.toFloat(),
                            normalizedLeft = box.left / inputWidth.toFloat(),
                            normalizedBottom = box.bottom / inputHeight.toFloat(),
                            normalizedRight = box.right / inputWidth.toFloat()
                        )
                    )
                }
            }
        }

        return candidates
    }

    override fun close() {
        try {
            liveStreamDetector.close()
        } catch (_: Throwable) {
        }
        reusableBitmap?.let {
            if (!it.isRecycled) {
                it.recycle()
            }
        }
        reusableBitmap = null
    }

    companion object {
        private const val TAG = "MediaPipeCatEngine"
        private const val MAX_DETECTION_RESULTS = 5
        private const val INFERENCE_TIMEOUT_MS = 500L
    }
}
