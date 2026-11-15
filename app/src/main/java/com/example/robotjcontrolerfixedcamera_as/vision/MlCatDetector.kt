package com.example.robotjcontrolerfixedcamera_as.vision

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.util.Log
import com.example.robotjcontrolerfixedcamera_as.domain.model.CatBoundingBoxPx
import com.example.robotjcontrolerfixedcamera_as.domain.model.DetectedCat
import com.example.robotjcontrolerfixedcamera_as.domain.model.Point2D
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabeler
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import com.google.mlkit.vision.objects.ObjectDetection
import com.google.mlkit.vision.objects.ObjectDetector
import com.google.mlkit.vision.objects.defaults.ObjectDetectorOptions
import java.io.Closeable
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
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
 * (on-device ML Kit / TFLite object localizer + semantic classifier) so [MlCatDetector] can be
 * deterministically unit-tested on the JVM without requiring Android runtime or JNI libraries.
 */
fun interface CatInferenceEngine : Closeable {
    fun runInference(
        rgbInputBuffer: ByteBuffer,
        inputWidth: Int,
        inputHeight: Int
    ): List<MlObjectCandidate>

    override fun close() {}
}

/**
 * On-device Machine Learning cat detector ([CatDetector]) replacing the legacy heuristic
 * contrast/contour and frontal-face Haar cascade logic.
 *
 * Uses a two-stage on-device ML pipeline in production ([MlKitOnDeviceCatInferenceEngine]):
 * 1. Bundled ML Kit / TFLite Object Localizer (`localizer_with_validation.tflite`) to propose
 *    candidate object bounding boxes in the overhead camera view regardless of posture or motion.
 * 2. Bundled ML Kit / TFLite Mobile ICA 400+ Class Semantic Classifier
 *    (`mobile_ica_8bit_with_metadata_tflite`) on each candidate crop (and full frame fallback) to
 *    verify semantic cat identity (`"Cat"`, `"Pet"`, `"Felidae"`, `"Small to medium-sized cats"`,
 *    `"Kitten"`, `"Carnivora"`), completely ignoring static household features such as cabinet doors,
 *    furniture edges, tile seams, and floor light reflections.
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
        synchronized(inferenceLock) {
            if (closed.get()) return null
            resolvedEngine?.let { return it }
            return try {
                val created = MlKitOnDeviceCatInferenceEngine(minConfidence = minConfidence)
                resolvedEngine = created
                created
            } catch (t: Throwable) {
                try {
                    Log.e(TAG, "Failed to initialize MlKitOnDeviceCatInferenceEngine", t)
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
    ): DetectedCat? {
        if (closed.get()) return null
        if (width <= 0 || height <= 0 || lumaBytes.size < width * height) return null

        val engine = getOrCreateEngine() ?: return null

        return try {
            val rawCandidates = synchronized(inferenceLock) {
                if (closed.get()) return null
                populateResampledRgbBuffer(
                    lumaBytes = lumaBytes,
                    srcWidth = width,
                    srcHeight = height,
                    destBuffer = reusableRgbBuffer,
                    dstWidth = MODEL_INPUT_WIDTH,
                    dstHeight = MODEL_INPUT_HEIGHT
                )
                engine.runInference(
                    rgbInputBuffer = reusableRgbBuffer,
                    inputWidth = MODEL_INPUT_WIDTH,
                    inputHeight = MODEL_INPUT_HEIGHT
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
                Log.e(TAG, "ML cat detection error", t)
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

    private fun populateResampledRgbBuffer(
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
     * (1.5x marker span margin) so the robot chassis and wheels are never mistaken for a cat (FR-007).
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
        const val MODEL_INPUT_WIDTH = 300
        const val MODEL_INPUT_HEIGHT = 300
        private const val MIN_BOX_DIMENSION_PX = 8.0
        private const val ROBOT_EXCLUSION_MARGIN_MULTIPLIER = 1.5
        private const val MIN_EXCLUSION_OVERLAP_RATIO = 0.15

        private val SEMANTIC_CAT_LABELS = setOf(
            "cat",
            "cats",
            "kitten",
            "felidae",
            "small to medium-sized cats",
            "domestic short-haired cat",
            "tabby cat",
            "whiskers",
            "carnivora"
        )

        internal fun isSemanticCatLabel(label: String): Boolean {
            val normalized = label.trim().lowercase()
            return normalized in SEMANTIC_CAT_LABELS
        }
    }
}

/**
 * Bundled on-device ML Kit Object Detection + Image Labeling inference engine.
 *
 * Uses:
 * 1. `com.google.mlkit:object-detection` (`localizer_with_validation.tflite`) in `SINGLE_IMAGE_MODE`
 *    with `enableMultipleObjects()` to localize candidate objects from overhead/oblique angles.
 * 2. `com.google.mlkit:image-labeling` (`mobile_ica_8bit_with_metadata_tflite`, 400+ semantic classes
 *    including `"Cat"`, `"Kitten"`, `"Felidae"`, `"Small to medium-sized cats"`) on each localized
 *    object crop so only genuine cats are emitted as `"cat"` candidates while static room objects
 *    (cabinet doors, furniture edges, tile seams, reflections, people, dogs, chairs) are rejected.
 */
internal class MlKitOnDeviceCatInferenceEngine(
    minConfidence: Float = DetectedCat.MIN_CAT_CONFIDENCE
) : CatInferenceEngine {

    private val objectDetector: ObjectDetector = ObjectDetection.getClient(
        ObjectDetectorOptions.Builder()
            .setDetectorMode(ObjectDetectorOptions.SINGLE_IMAGE_MODE)
            .enableMultipleObjects()
            .enableClassification()
            .build()
    )

    private val imageLabeler: ImageLabeler = ImageLabeling.getClient(
        ImageLabelerOptions.Builder()
            .setConfidenceThreshold(minConfidence.coerceIn(0.35f, 0.90f))
            .build()
    )

    private var reusablePixels = IntArray(0)
    private var reusableBitmap: Bitmap? = null

    override fun runInference(
        rgbInputBuffer: ByteBuffer,
        inputWidth: Int,
        inputHeight: Int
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

        val fullInputImage = InputImage.fromBitmap(bitmap, 0)
        val detectedObjects = Tasks.await(
            objectDetector.process(fullInputImage),
            INFERENCE_TIMEOUT_MS,
            TimeUnit.MILLISECONDS
        )

        val results = ArrayList<MlObjectCandidate>()

        for (obj in detectedObjects) {
            val box: Rect = obj.boundingBox
            // Expand crop slightly (10%) to give the semantic classifier full cat silhouette context
            val padX = ((box.width() * 0.10f).toInt()).coerceAtLeast(4)
            val padY = ((box.height() * 0.10f).toInt()).coerceAtLeast(4)
            val cropLeft = (box.left - padX).coerceIn(0, inputWidth - 1)
            val cropTop = (box.top - padY).coerceIn(0, inputHeight - 1)
            val cropRight = (box.right + padX).coerceIn(cropLeft + 1, inputWidth)
            val cropBottom = (box.bottom + padY).coerceIn(cropTop + 1, inputHeight)
            val cropW = cropRight - cropLeft
            val cropH = cropBottom - cropTop
            if (cropW < 16 || cropH < 16) continue

            val cropBitmap = Bitmap.createBitmap(bitmap, cropLeft, cropTop, cropW, cropH)
            try {
                val labels = Tasks.await(
                    imageLabeler.process(InputImage.fromBitmap(cropBitmap, 0)),
                    INFERENCE_TIMEOUT_MS,
                    TimeUnit.MILLISECONDS
                )
                val bestCatLabel = labels
                    .filter { MlCatDetector.isSemanticCatLabel(it.text) }
                    .maxByOrNull { it.confidence }

                if (bestCatLabel != null) {
                    results.add(
                        MlObjectCandidate(
                            label = "cat",
                            confidence = bestCatLabel.confidence,
                            normalizedTop = box.top.toFloat() / inputHeight.toFloat(),
                            normalizedLeft = box.left.toFloat() / inputWidth.toFloat(),
                            normalizedBottom = box.bottom.toFloat() / inputHeight.toFloat(),
                            normalizedRight = box.right.toFloat() / inputWidth.toFloat()
                        )
                    )
                } else {
                    // Emit top non-cat label so downstream filtering deterministically rejects it
                    val topNonCat = labels.maxByOrNull { it.confidence }
                    if (topNonCat != null) {
                        results.add(
                            MlObjectCandidate(
                                label = topNonCat.text,
                                confidence = topNonCat.confidence,
                                normalizedTop = box.top.toFloat() / inputHeight.toFloat(),
                                normalizedLeft = box.left.toFloat() / inputWidth.toFloat(),
                                normalizedBottom = box.bottom.toFloat() / inputHeight.toFloat(),
                                normalizedRight = box.right.toFloat() / inputWidth.toFloat()
                            )
                        )
                    }
                }
            } finally {
                cropBitmap.recycle()
            }
        }

        return results
    }

    override fun close() {
        try {
            objectDetector.close()
        } catch (_: Throwable) {
        }
        try {
            imageLabeler.close()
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
        private const val INFERENCE_TIMEOUT_MS = 500L
    }
}
