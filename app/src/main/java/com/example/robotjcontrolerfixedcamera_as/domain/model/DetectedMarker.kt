package com.example.robotjcontrolerfixedcamera_as.domain.model

/**
 * Raw vision pipeline output from a single analyzed camera frame prior to homography projection.
 *
 * @property id Decoded ArUco marker ID.
 * @property cornersPx Exactly 4 sub-pixel refined corner coordinates [c0, c1, c2, c3] in clockwise
 *   order starting from top-left.
 * @property centroidPx Mean of the 4 corner coordinates (u, v).
 * @property headingRadPx Orientation angle θ_px = atan2(c1.y - c0.y, c1.x - c0.x) ∈ [-π, π].
 * @property timestampMs Monotonic frame capture timestamp (SystemClock.elapsedRealtime()).
 * @property detectionLatencyMs Time elapsed from frame capture to marker extraction completion.
 * @property frameWidthPx Upright analyzed frame width in pixels (for UI overlay scaling).
 * @property frameHeightPx Upright analyzed frame height in pixels (for UI overlay scaling).
 */
data class DetectedMarker(
    val id: Int,
    val cornersPx: List<Point2D>,
    val centroidPx: Point2D,
    val headingRadPx: Double,
    val timestampMs: Long,
    val detectionLatencyMs: Long,
    val frameWidthPx: Int = 0,
    val frameHeightPx: Int = 0
) {
    init {
        require(cornersPx.size == REQUIRED_CORNER_COUNT) {
            "DetectedMarker requires exactly $REQUIRED_CORNER_COUNT corner points, got ${cornersPx.size}"
        }
    }

    companion object {
        const val REQUIRED_CORNER_COUNT: Int = 4
    }
}
