package com.example.robotjcontrolerfixedcamera_as.vision

import android.content.Context
import com.example.robotjcontrolerfixedcamera_as.domain.model.DetectedCat
import com.example.robotjcontrolerfixedcamera_as.domain.model.Point2D
import java.io.Closeable

/**
 * Compatibility wrapper around [MlCatDetector] replacing the legacy heuristic `absdiff` 45x45
 * box filter contrast detector and frontal-face Haar cascade (`haarcascade_frontalcatface_extended.xml`).
 *
 * Delegates all cat detection calls to the on-device Machine Learning object detector ([MlCatDetector])
 * so stationary and moving cats viewed from an overhead camera angle are accurately detected while
 * static floor features (cabinet doors, furniture edges, tile seams, and floor reflections) are ignored.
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
