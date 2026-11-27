package com.example.robotjcontrolerfixedcamera_as.domain.model

/**
 * Smoothed, ground-projected spatial state of the robot used by the closed-loop motion controller.
 */
data class RobotPose(
    val positionMeters: Point2D,
    val normalizedPosition: Point2D,
    val headingRadFloor: Double,
    val rawCentroidPx: Point2D,
    val rawCornersPx: List<Point2D>,
    val markerId: Int,
    val timestampMs: Long,
    val isWithinSafeBoundary: Boolean? = null
) {
    /**
     * True iff the robot lies inside the active convex safe drive boundary (or legacy [0.0, 1.0]^2
     * normalized floor quad when [isWithinSafeBoundary] is null).
     */
    val isWithinBounds: Boolean
        get() = isWithinSafeBoundary
            ?: (normalizedPosition.x in 0.0..1.0 && normalizedPosition.y in 0.0..1.0)
}
