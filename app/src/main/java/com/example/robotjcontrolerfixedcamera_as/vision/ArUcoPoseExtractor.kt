package com.example.robotjcontrolerfixedcamera_as.vision

import com.example.robotjcontrolerfixedcamera_as.domain.model.DetectedMarker
import com.example.robotjcontrolerfixedcamera_as.domain.model.Point2D
import kotlin.math.PI
import kotlin.math.atan2

/**
 * Pure-Kotlin geometric extractor computing marker centroid (u, v), top-edge heading angle
 * θ_px = atan2(c1.y - c0.y, c1.x - c0.x) ∈ [-π, π], and upright display frame coordinate rotation.
 */
object ArUcoPoseExtractor {

    /**
     * Computes the arithmetic mean centroid (u, v) of the 4 marker corners [c0, c1, c2, c3].
     */
    fun computeCentroid(cornersPx: List<Point2D>): Point2D {
        require(cornersPx.size == DetectedMarker.REQUIRED_CORNER_COUNT) {
            "Expected ${DetectedMarker.REQUIRED_CORNER_COUNT} corners, got ${cornersPx.size}"
        }
        var sumX = 0.0
        var sumY = 0.0
        for (corner in cornersPx) {
            sumX += corner.x
            sumY += corner.y
        }
        return Point2D(
            x = sumX / DetectedMarker.REQUIRED_CORNER_COUNT,
            y = sumY / DetectedMarker.REQUIRED_CORNER_COUNT
        )
    }

    /**
     * Computes image-plane orientation angle θ_px ∈ [-π, π] from the top edge vector (c1 - c0),
     * where c0 is top-left and c1 is top-right of the ArUco tag.
     */
    fun computeHeadingRadPx(cornersPx: List<Point2D>): Double {
        require(cornersPx.size == DetectedMarker.REQUIRED_CORNER_COUNT) {
            "Expected ${DetectedMarker.REQUIRED_CORNER_COUNT} corners, got ${cornersPx.size}"
        }
        val c0 = cornersPx[0]
        val c1 = cornersPx[1]
        val rawAngle = atan2(c1.y - c0.y, c1.x - c0.x)
        return normalizeAngleRad(rawAngle)
    }

    /**
     * Normalizes any angle in radians into the principal interval [-π, π].
     */
    fun normalizeAngleRad(angleRad: Double): Double {
        var angle = (angleRad + PI) % (2.0 * PI)
        if (angle < 0.0) {
            angle += 2.0 * PI
        }
        return angle - PI
    }

    /**
     * Rotates raw sensor pixel coordinates into upright display coordinates when CameraX reports
     * a non-zero sensor rotation (0, 90, 180, or 270 degrees clockwise).
     */
    fun rotatePointToUpright(
        pointPx: Point2D,
        rawWidth: Int,
        rawHeight: Int,
        rotationDegrees: Int
    ): Point2D {
        return when (((rotationDegrees % 360) + 360) % 360) {
            90 -> Point2D(
                x = (rawHeight - 1) - pointPx.y,
                y = pointPx.x
            )
            180 -> Point2D(
                x = (rawWidth - 1) - pointPx.x,
                y = (rawHeight - 1) - pointPx.y
            )
            270 -> Point2D(
                x = pointPx.y,
                y = (rawWidth - 1) - pointPx.x
            )
            else -> pointPx
        }
    }

    /**
     * Constructs a [DetectedMarker] from 4 clockwise corner points [c0, c1, c2, c3].
     */
    fun extractDetectedMarker(
        id: Int,
        cornersPx: List<Point2D>,
        timestampMs: Long,
        detectionLatencyMs: Long,
        frameWidthPx: Int = 0,
        frameHeightPx: Int = 0
    ): DetectedMarker {
        require(cornersPx.size == DetectedMarker.REQUIRED_CORNER_COUNT) {
            "Expected ${DetectedMarker.REQUIRED_CORNER_COUNT} corners, got ${cornersPx.size}"
        }
        val centroid = computeCentroid(cornersPx)
        val headingRad = computeHeadingRadPx(cornersPx)
        return DetectedMarker(
            id = id,
            cornersPx = cornersPx,
            centroidPx = centroid,
            headingRadPx = headingRad,
            timestampMs = timestampMs,
            detectionLatencyMs = detectionLatencyMs,
            frameWidthPx = frameWidthPx,
            frameHeightPx = frameHeightPx
        )
    }
}
