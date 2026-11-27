package com.example.robotjcontrolerfixedcamera_as.vision

import android.content.Context
import android.util.Log
import com.example.robotjcontrolerfixedcamera_as.domain.model.CatBoundingBoxPx
import com.example.robotjcontrolerfixedcamera_as.domain.model.DetectedCat
import com.example.robotjcontrolerfixedcamera_as.domain.model.Point2D
import java.io.Closeable
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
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
 * (on-device Google LiteRT + custom overhead-fine-tuned YOLO11n FP16 cat detector) so [MlCatDetector]
 * can be deterministically unit-tested on the JVM without requiring Android runtime or JNI libraries.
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
 * On-device Machine Learning cat detector ([CatDetector]) powered by Google LiteRT
 * (`com.google.ai.edge.litert:litert`) and the bundled overhead-fine-tuned single-class YOLO11n FP16
 * model (`cat_detector_yolo11n_fp16.tflite`, `448x448` RGB input) to reliably track top-down cats
 * while rejecting empty rooms, cabinet glare, furniture, and people with zero false alarms
 * (`010 FR-001..FR-007`).
 *
 * Key properties:
 * 1. Runs synchronous direct-buffer inference with zero intermediate `Bitmap` copies or async stalls.
 * 2. Accepts strictly `categoryName == "cat"` and enforces default `minConfidence = 0.45f`
 *    ([DetectedCat.MIN_CAT_CONFIDENCE]), with custom thresholds supported.
 * 3. Consumes upright full-color `argbPixels` from CameraX `YUV_420_888` `ImageProxy` frames
 *    (with grayscale `lumaBytes` fallback for unit tests).
 * 4. Clamps bounding boxes to frame bounds, enforces minimum box size (`>= 8.0 px`), and excludes
 *    any candidate overlapping the `1.5x`-expanded robot ArUco marker footprint (`>= 15%`).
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
                val created = YoloTfliteCatInferenceEngine(
                    context = ctx.applicationContext,
                    minConfidence = minConfidence
                )
                resolvedEngine = created
                created
            } catch (t: Throwable) {
                try {
                    Log.e(TAG, "Failed to initialize YoloTfliteCatInferenceEngine", t)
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
                Log.e(TAG, "YOLO11n LiteRT cat detection error", t)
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
     * (1.5x marker span margin) so the robot chassis and wheels are never mistaken for a cat.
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
        const val YOLO_CAT_MODEL_ASSET = YoloTfliteCatInferenceEngine.DEFAULT_YOLO_MODEL_ASSET
        const val MODEL_INPUT_WIDTH = 448
        const val MODEL_INPUT_HEIGHT = 448
        const val CAT_CATEGORY_NAME = "cat"
        private const val MIN_BOX_DIMENSION_PX = 8.0
        private const val ROBOT_EXCLUSION_MARGIN_MULTIPLIER = 1.5
        private const val MIN_EXCLUSION_OVERLAP_RATIO = 0.15

        /**
         * Strictly matches ONLY `categoryName == "cat"` (case-insensitive).
         */
        internal fun isSemanticCatLabel(label: String): Boolean {
            return label.trim().equals(CAT_CATEGORY_NAME, ignoreCase = true)
        }
    }
}
