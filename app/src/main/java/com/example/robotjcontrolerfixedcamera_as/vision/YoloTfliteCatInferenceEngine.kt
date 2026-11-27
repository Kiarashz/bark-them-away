package com.example.robotjcontrolerfixedcamera_as.vision

import android.content.Context
import com.example.robotjcontrolerfixedcamera_as.domain.model.DetectedCat
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Production synchronous LiteRT (`com.google.ai.edge.litert:litert`) implementation of
 * [CatInferenceEngine] running the custom overhead-fine-tuned single-class `"cat"` YOLO11n FP16
 * TFLite model (`cat_detector_yolo11n_fp16.tflite`).
 *
 * Key design properties:
 * - Consumes [MlCatDetector]'s preallocated `448x448x3` RGB [ByteBuffer] directly without
 *   intermediate `Bitmap` allocations or asynchronous `CountDownLatch` stalls.
 * - Preallocates reusable float32 input and output tensors for zero per-frame buffer churn.
 * - Delegates RGB normalization, `[1, 5, N]` / `[1, N, 5]` tensor decoding, and greedy NMS
 *   (`iouThreshold = 0.45f`, `maxResults = 5`) to pure-Kotlin [YoloCatOutputDecoder].
 * - Deterministically releases native LiteRT [Interpreter] resources in [close].
 */
internal class YoloTfliteCatInferenceEngine(
    context: Context,
    modelAssetPath: String = DEFAULT_YOLO_MODEL_ASSET,
    private val minConfidence: Float = DetectedCat.MIN_CAT_CONFIDENCE,
    private val nmsIouThreshold: Float = YoloCatOutputDecoder.DEFAULT_NMS_IOU_THRESHOLD,
    numThreads: Int = DEFAULT_NUM_THREADS
) : CatInferenceEngine {

    private val closed = AtomicBoolean(false)
    private val modelBuffer: MappedByteBuffer = loadAssetModel(context, modelAssetPath)
    private val interpreter: Interpreter = Interpreter(
        modelBuffer,
        Interpreter.Options().apply { setNumThreads(numThreads) }
    )

    private val inputShape: IntArray = interpreter.getInputTensor(0).shape() // [1, H, W, 3]
    private val outputShape: IntArray = interpreter.getOutputTensor(0).shape() // [1, 5, N] or [1, N, 5]
    private val modelHeight: Int = inputShape[1]
    private val modelWidth: Int = inputShape[2]

    private val expectedInputBytes: Int = modelWidth * modelHeight * 3
    private val reusableInputBytes: ByteArray = ByteArray(expectedInputBytes)
    private val reusableInputFloats: FloatArray = FloatArray(expectedInputBytes)
    private val inputFloatBuffer: ByteBuffer = ByteBuffer
        .allocateDirect(expectedInputBytes * Float.SIZE_BYTES)
        .order(ByteOrder.nativeOrder())

    private val outputArray: Array<Array<FloatArray>> = Array(outputShape[0]) {
        Array(outputShape[1]) { FloatArray(outputShape[2]) }
    }

    override fun runInference(
        rgbInputBuffer: ByteBuffer,
        inputWidth: Int,
        inputHeight: Int
    ): List<MlObjectCandidate> {
        if (closed.get()) return emptyList()

        val normalizedOk = YoloCatOutputDecoder.normalizeRgbToFloat(
            rgbInputBuffer = rgbInputBuffer,
            inputWidth = inputWidth,
            inputHeight = inputHeight,
            modelWidth = modelWidth,
            modelHeight = modelHeight,
            reusableBytes = reusableInputBytes,
            reusableFloats = reusableInputFloats,
            destFloatBuffer = inputFloatBuffer
        )
        if (!normalizedOk) return emptyList()

        interpreter.run(inputFloatBuffer, outputArray)

        return YoloCatOutputDecoder.decode(
            output = outputArray[0],
            modelWidth = modelWidth,
            modelHeight = modelHeight,
            minConfidence = minConfidence,
            nmsIouThreshold = nmsIouThreshold
        )
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        try {
            interpreter.close()
        } catch (_: Throwable) {
        }
    }

    companion object {
        const val DEFAULT_YOLO_MODEL_ASSET = "cat_detector_yolo11n_fp16.tflite"
        const val DEFAULT_NUM_THREADS = 4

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
