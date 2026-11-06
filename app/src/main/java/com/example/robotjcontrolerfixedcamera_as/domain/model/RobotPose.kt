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
    val timestampMs: Long
) {
    /**
     * True iff normalizedPosition lies inside the calibrated floor quad [0.0, 1.0] x [0.0, 1.0].
     */
    val isWithinBounds: Boolean
        get() = normalizedPosition.x in 0.0..1.0 && normalizedPosition.y in 0.0..1.0
}
