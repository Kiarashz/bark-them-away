package com.example.robotjcontrolerfixedcamera_as.vision

import android.content.Context
import com.example.robotjcontrolerfixedcamera_as.domain.model.DetectedCat
import com.example.robotjcontrolerfixedcamera_as.domain.model.Point2D
import java.io.Closeable

/**
 * Compatibility wrapper around [MlCatDetector] delegating all overhead cat detection calls
 * to the custom fine-tuned YOLO11n FP16 LiteRT detector (`cat_detector_yolo11n_fp16.tflite`,
 * default confidence threshold `0.45f`) so stationary and moving top-down cats are detected
 * reliably while empty floors, cabinet glare, furniture, and people are ignored.
 */
class OpenCvCatDetector(
    appContext: Context? = null,
    minConfidence: Float = DetectedCat.MIN_CAT_CONFIDENCE,
    inferenceEngine: CatInferenceEngine? = null
) : CatDetector, Closeable {

    private val delegate = MlCatDetector(
        appContext = appContext,
        minConfidence = minConfidence,
        inferenceEngine = inferenceEngine
    )

    override fun detectCat(
        lumaBytes: ByteArray,
        width: Int,
        height: Int,
        timestampMs: Long,
        excludedMarkerCornersPx: List<Point2D>?
    ): DetectedCat? {
        return delegate.detectCat(
            lumaBytes = lumaBytes,
            width = width,
            height = height,
            timestampMs = timestampMs,
            excludedMarkerCornersPx = excludedMarkerCornersPx
        )
    }

    override fun close() {
        delegate.close()
    }
}
