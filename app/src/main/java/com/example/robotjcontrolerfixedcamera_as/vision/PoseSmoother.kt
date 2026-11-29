package com.example.robotjcontrolerfixedcamera_as.vision

import com.example.robotjcontrolerfixedcamera_as.domain.model.DetectedMarker
import com.example.robotjcontrolerfixedcamera_as.domain.model.Point2D
import com.example.robotjcontrolerfixedcamera_as.domain.model.RobotPose

/**
 * Exponential Moving Average (EMA) filter for 2D coordinates and circular heading angles
 * (handling wrap-around at ±π per FR-DET-04).
 *
 * @property alpha Smoothing factor in (0.0, 1.0]. Higher values weight newer observations more heavily.
 */
class PoseSmoother(
    val alpha: Double = DEFAULT_ALPHA
) {
    init {
        require(alpha > 0.0 && alpha <= 1.0) {
            "EMA alpha must be in (0.0, 1.0], got $alpha"
        }
    }

    private var smoothedPoint: Point2D? = null
    private var smoothedHeadingRad: Double? = null
    private var smoothedCorners: List<Point2D>? = null
    private var lastMarkerId: Int? = null

    /**
     * Smooths a 2D coordinate using EMA. First observation initializes the state directly.
     */
    fun smoothPoint(current: Point2D): Point2D {
        val prev = smoothedPoint
        val next = if (prev == null) {
            current
        } else {
            Point2D(
                x = prev.x + alpha * (current.x - prev.x),
                y = prev.y + alpha * (current.y - prev.y)
            )
        }
        smoothedPoint = next
        return next
    }

    /**
     * Smooths a circular angle in radians ∈ [-π, π] using shortest-arc angular residual so that
     * transitions across the +π / -π boundary never wrap the long way around 0.
     */
    fun smoothAngle(currentRad: Double): Double {
        val normalizedCurrent = ArUcoPoseExtractor.normalizeAngleRad(currentRad)
        val prev = smoothedHeadingRad
        val next = if (prev == null) {
            normalizedCurrent
        } else {
            val delta = ArUcoPoseExtractor.normalizeAngleRad(normalizedCurrent - prev)
            ArUcoPoseExtractor.normalizeAngleRad(prev + alpha * delta)
        }
        smoothedHeadingRad = next
        return next
    }

    /**
     * Applies EMA smoothing to a [DetectedMarker] (centroid, corners, and heading).
     * Resets filter state if the detected marker ID changes.
     */
    fun smoothMarker(marker: DetectedMarker): DetectedMarker {
        if (lastMarkerId != null && lastMarkerId != marker.id) {
            reset()
        }
        lastMarkerId = marker.id

        val filteredCentroid = smoothPoint(marker.centroidPx)
        val filteredHeading = smoothAngle(marker.headingRadPx)
        val prevCorners = smoothedCorners
        val filteredCorners = if (prevCorners == null || prevCorners.size != marker.cornersPx.size) {
            marker.cornersPx
        } else {
            marker.cornersPx.mapIndexed { index, corner ->
                val prev = prevCorners[index]
                Point2D(
                    x = prev.x + alpha * (corner.x - prev.x),
                    y = prev.y + alpha * (corner.y - prev.y)
                )
            }
        }
        smoothedCorners = filteredCorners

        return marker.copy(
            cornersPx = filteredCorners,
            centroidPx = filteredCentroid,
            headingRadPx = filteredHeading
        )
    }

    /**
     * Applies EMA smoothing to a ground-projected [RobotPose].
     */
    fun smoothPose(
        pose: RobotPose,
        floorWidthMeters: Double = 2.0,
        floorHeightMeters: Double = 1.5,
        isWithinSafeBoundaryCheck: ((Point2D) -> Boolean)? = null
    ): RobotPose {
        if (lastMarkerId != null && lastMarkerId != pose.markerId) {
            reset()
        }
        lastMarkerId = pose.markerId

        val filteredPos = smoothPoint(pose.positionMeters)
        val filteredHeading = smoothAngle(pose.headingRadFloor)
        val normalizedPos = if (floorWidthMeters > 0.0 && floorHeightMeters > 0.0) {
            Point2D(
                x = filteredPos.x / floorWidthMeters,
                y = filteredPos.y / floorHeightMeters
            )
        } else {
            pose.normalizedPosition
        }
        val withinBoundary = isWithinSafeBoundaryCheck?.invoke(filteredPos) ?: pose.isWithinSafeBoundary

        return pose.copy(
            positionMeters = filteredPos,
            normalizedPosition = normalizedPos,
            headingRadFloor = filteredHeading,
            isWithinSafeBoundary = withinBoundary
        )
    }

    /**
     * Clears accumulated filter state (e.g., after optical tracking loss or reset).
     */
    fun reset() {
        smoothedPoint = null
        smoothedHeadingRad = null
        smoothedCorners = null
        lastMarkerId = null
    }

    companion object {
        const val DEFAULT_ALPHA: Double = 0.45
    }
}
