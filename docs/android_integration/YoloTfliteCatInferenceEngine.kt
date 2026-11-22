package com.example.robotjcontrolerfixedcamera_as.vision

import android.content.Context
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import kotlin.math.max
import kotlin.math.min

/**
 * Reference LiteRT (`com.google.ai.edge.litert:litert`) implementation of [CatInferenceEngine]
 * for the fine-tuned YOLO11n single-class `"cat"` TFLite model (`cat_detector_yolo11n_fp16.tflite`).
 *
 * Plug directly into `MlCatDetector.kt` when ready to integrate:
 * - Consumes `MlCatDetector`'s existing `448x448x3` RGB `ByteBuffer` directly (no intermediate Bitmap
 *   allocation or async CountDownLatch needed).
 * - Decodes YOLO output tensor `[1, 5, N]` (normalized `[cx, cy, w, h, score]`) + greedy NMS.
 * - Emits [MlObjectCandidate] with `label = "cat"` and normalized `[top, left, bottom, right]`.
 */
internal class YoloTfliteCatInferenceEngine(
    context: Context,
    modelAssetPath: String = DEFAULT_YOLO_MODEL_ASSET,
    private val minConfidence: Float = 0.60f,
    private val nmsIouThreshold: Float = 0.45f,
    numThreads: Int = 4
) : CatInferenceEngine {

    private val modelBuffer: MappedByteBuffer = loadAssetModel(context, modelAssetPath)
    private val interpreter: Interpreter = Interpreter(
        modelBuffer,
        Interpreter.Options().apply { setNumThreads(numThreads) }
    )

    private val inputShape: IntArray = interpreter.getInputTensor(0).shape() // [1, H, W, 3]
    private val outputShape: IntArray = interpreter.getOutputTensor(0).shape() // [1, 5, N] or [1, N, 5]
    private val modelHeight: Int = inputShape[1]
    private val modelWidth: Int = inputShape[2]

    private val inputFloatBuffer: ByteBuffer = ByteBuffer
        .allocateDirect(modelWidth * modelHeight * 3 * 4)
        .order(ByteOrder.nativeOrder())

    private val outputArray: Array<Array<FloatArray>> = Array(outputShape[0]) {
        Array(outputShape[1]) { FloatArray(outputShape[2]) }
    }

    override fun runInference(
        rgbInputBuffer: ByteBuffer,
        inputWidth: Int,
        inputHeight: Int
    ): List<MlObjectCandidate> {
        if (inputWidth != modelWidth || inputHeight != modelHeight) {
            return emptyList()
        }
        val expectedBytes = modelWidth * modelHeight * 3
        if (rgbInputBuffer.capacity() < expectedBytes) {
            return emptyList()
        }

        rgbInputBuffer.rewind()
        inputFloatBuffer.clear()
        for (i in 0 until expectedBytes) {
            val u8 = rgbInputBuffer.get().toInt() and 0xFF
            inputFloatBuffer.putFloat(u8 / 255.0f)
        }
        inputFloatBuffer.rewind()

        interpreter.run(inputFloatBuffer, outputArray)

        val dim1 = outputShape[1]
        val dim2 = outputShape[2]
        val channelsFirst = dim1 < dim2 && dim1 >= 5 // [1, 5, N]
        val numAnchors = if (channelsFirst) dim2 else dim1
        val out = outputArray[0]

        val rawCandidates = ArrayList<MlObjectCandidate>()
        for (i in 0 until numAnchors) {
            val score = if (channelsFirst) out[4][i] else out[i][4]
            if (score < minConfidence) continue

            var cx = if (channelsFirst) out[0][i] else out[i][0]
            var cy = if (channelsFirst) out[1][i] else out[i][1]
            var bw = if (channelsFirst) out[2][i] else out[i][2]
            var bh = if (channelsFirst) out[3][i] else out[i][3]

            // Handle either [0, 1] normalized or [0, modelWidth] pixel coordinates
            if (max(max(cx, cy), max(bw, bh)) > 1.5f) {
                cx /= modelWidth.toFloat()
                cy /= modelHeight.toFloat()
                bw /= modelWidth.toFloat()
                bh /= modelHeight.toFloat()
            }

            val left = (cx - bw * 0.5f).coerceIn(0f, 1f)
            val top = (cy - bh * 0.5f).coerceIn(0f, 1f)
            val right = (cx + bw * 0.5f).coerceIn(0f, 1f)
            val bottom = (cy + bh * 0.5f).coerceIn(0f, 1f)
            if (right <= left || bottom <= top) continue

            rawCandidates.add(
                MlObjectCandidate(
                    label = MlCatDetector.CAT_CATEGORY_NAME,
                    confidence = score.coerceIn(0f, 1f),
                    normalizedTop = top,
                    normalizedLeft = left,
                    normalizedBottom = bottom,
                    normalizedRight = right
                )
            )
        }

        return applyNms(rawCandidates)
    }

    private fun applyNms(candidates: List<MlObjectCandidate>): List<MlObjectCandidate> {
        val sorted = candidates.sortedByDescending { it.confidence }
        val kept = ArrayList<MlObjectCandidate>()
        for (cand in sorted) {
            val suppressed = kept.any { existing -> iou(cand, existing) >= nmsIouThreshold }
            if (!suppressed) {
                kept.add(cand)
                if (kept.size >= MAX_DETECTION_RESULTS) break
            }
        }
        return kept
    }

    private fun iou(a: MlObjectCandidate, b: MlObjectCandidate): Float {
        val interLeft = max(a.normalizedLeft, b.normalizedLeft)
        val interTop = max(a.normalizedTop, b.normalizedTop)
        val interRight = min(a.normalizedRight, b.normalizedRight)
        val interBottom = min(a.normalizedBottom, b.normalizedBottom)
        val interW = max(0f, interRight - interLeft)
        val interH = max(0f, interBottom - interTop)
        val interArea = interW * interH
        if (interArea <= 0f) return 0f
        val areaA = (a.normalizedRight - a.normalizedLeft) * (a.normalizedBottom - a.normalizedTop)
        val areaB = (b.normalizedRight - b.normalizedLeft) * (b.normalizedBottom - b.normalizedTop)
        val denom = areaA + areaB - interArea
        return if (denom > 0f) interArea / denom else 0f
    }

    override fun close() {
        try {
            interpreter.close()
        } catch (_: Throwable) {
        }
    }

    companion object {
        const val DEFAULT_YOLO_MODEL_ASSET = "cat_detector_yolo11n_fp16.tflite"
        private const val MAX_DETECTION_RESULTS = 5

        private fun loadAssetModel(context: Context, assetPath: String): MappedByteBuffer {
            context.assets.openFd(assetPath).use { afd ->
                FileInputStream(afd.fileDescriptor).use { fis ->
                    return fis.channel.map(
                        FileChannel.MapMode.READ_ONLY,
                        afd.startOffset,
                        afd.declaredLength
                    )
                }
            }
        }
    }
}
