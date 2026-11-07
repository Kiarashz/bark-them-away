package com.example.robotjcontrolerfixedcamera_as.domain.model

/**
 * Configured origin and destination points on the calibrated floor plane.
 */
data class NavigationWaypoints(
    val pointAMeters: Point2D? = null,
    val pointBMeters: Point2D? = null,
    /** Arrival threshold R_target (default 0.05 m / 5 cm; configurable 0.02..0.50 m) */
    val toleranceRadiusMeters: Double = DEFAULT_TOLERANCE_RADIUS_METERS,
    /** Approach deceleration ramp radius D_ramp (default 0.30 m) */
    val rampDistanceMeters: Double = DEFAULT_RAMP_DISTANCE_METERS
) {
    init {
        require(toleranceRadiusMeters in MIN_TOLERANCE_RADIUS_METERS..MAX_TOLERANCE_RADIUS_METERS) {
            "toleranceRadiusMeters ($toleranceRadiusMeters) must be within [$MIN_TOLERANCE_RADIUS_METERS, $MAX_TOLERANCE_RADIUS_METERS]"
        }
        require(rampDistanceMeters > 0.0) {
            "rampDistanceMeters ($rampDistanceMeters) must be > 0.0"
        }
    }

    /**
     * Both pointAMeters and pointBMeters are non-null and have non-negative metric coordinates.
     * Use [isCompleteWithinBounds] to validate against a specific calibrated floor size [0, W] x [0, H].
     */
    val isComplete: Boolean
        get() = pointAMeters != null &&
            pointBMeters != null &&
            pointAMeters.x >= 0.0 &&
            pointAMeters.y >= 0.0 &&
            pointBMeters.x >= 0.0 &&
            pointBMeters.y >= 0.0

    /**
     * Both pointAMeters and pointBMeters are non-null and lie within [0, floorWidthMeters] x [0, floorHeightMeters].
     */
    fun isCompleteWithinBounds(
        floorWidthMeters: Double = 2.0,
        floorHeightMeters: Double = 1.5
    ): Boolean {
        val a = pointAMeters ?: return false
        val b = pointBMeters ?: return false
        return a.x in 0.0..floorWidthMeters &&
            a.y in 0.0..floorHeightMeters &&
            b.x in 0.0..floorWidthMeters &&
            b.y in 0.0..floorHeightMeters
    }

    companion object {
        const val DEFAULT_TOLERANCE_RADIUS_METERS = 0.05
        const val MIN_TOLERANCE_RADIUS_METERS = 0.02
        const val MAX_TOLERANCE_RADIUS_METERS = 0.50
        const val DEFAULT_RAMP_DISTANCE_METERS = 0.30
    }
}
