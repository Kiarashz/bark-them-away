package com.example.robotjcontrolerfixedcamera_as.vision

import com.example.robotjcontrolerfixedcamera_as.domain.model.DetectedCat
import com.example.robotjcontrolerfixedcamera_as.domain.model.Point2D

/**
 * Hardware-decoupled contract for detecting a cat in an upright camera frame (FR-005).
 *
 * Implementations must execute without blocking the 30 FPS ArUco marker tracking pipeline
 * and must exclude the robot's detected ArUco marker region so the robot itself is never
 * misclassified as a cat.
 */
fun interface CatDetector {
    fun detectCat(
        lumaBytes: ByteArray,
        width: Int,
        height: Int,
        timestampMs: Long,
        excludedMarkerCornersPx: List<Point2D>?
    ): DetectedCat?

    fun detectCat(
        lumaBytes: ByteArray,
        width: Int,
        height: Int,
        timestampMs: Long,
        excludedMarkerCornersPx: List<Point2D>?,
        argbPixels: IntArray?
    ): DetectedCat? = detectCat(
        lumaBytes = lumaBytes,
        width = width,
        height = height,
        timestampMs = timestampMs,
        excludedMarkerCornersPx = excludedMarkerCornersPx
    )
}
