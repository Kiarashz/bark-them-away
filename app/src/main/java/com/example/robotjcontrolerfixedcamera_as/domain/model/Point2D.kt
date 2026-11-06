package com.example.robotjcontrolerfixedcamera_as.domain.model

import kotlin.math.atan2
import kotlin.math.hypot

/**
 * Represents a 2D coordinate in image pixel space (u, v),
 * normalized floor space [0.0, 1.0]^2, or metric ground space (x, y) in meters.
 */
data class Point2D(
    val x: Double,
    val y: Double
) {
    /**
     * Euclidean distance from this point to [other].
     */
    fun distanceTo(other: Point2D): Double = hypot(other.x - x, other.y - y)

    /**
     * Angle in radians [-pi, pi] from this point to [other].
     */
    fun angleTo(other: Point2D): Double = atan2(other.y - y, other.x - x)

    companion object {
        val ZERO = Point2D(0.0, 0.0)
    }
}
