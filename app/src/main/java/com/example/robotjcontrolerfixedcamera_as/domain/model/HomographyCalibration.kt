package com.example.robotjcontrolerfixedcamera_as.domain.model

import com.example.robotjcontrolerfixedcamera_as.homography.HomographyMath
import kotlin.math.abs

/**
 * Defines the projective mapping between camera image coordinates and the physical floor plane,
 * together with the decoupled 4-corner convex safe drive boundary (keep-in zone).
 *
 * @property imageCornersPx 4 draggable handle coordinates [p0, p1, p2, p3] defining the safe drive boundary in upright image space.
 * @property floorWidthMeters Bounding metric width of the calibrated safe drive zone (must be > 0.1).
 * @property floorHeightMeters Bounding metric height/depth of the calibrated safe drive zone (must be > 0.1).
 * @property matrixH Flattened 9-element row-major 3x3 homography matrix mapping image (u, v) -> metric floor (x, y).
 * @property inverseMatrixH Flattened 9-element row-major 3x3 inverse homography matrix mapping metric floor (x, y) -> image (u, v).
 */
data class HomographyCalibration(
    val imageCornersPx: List<Point2D>,
    val floorWidthMeters: Double = DEFAULT_FLOOR_WIDTH_METERS,
    val floorHeightMeters: Double = DEFAULT_FLOOR_HEIGHT_METERS,
    val matrixH: DoubleArray,
    val inverseMatrixH: DoubleArray,
    val calibrationMode: CalibrationMode = CalibrationMode.LEGACY_RECTANGLE,
    val markerSizeCm: Double = DEFAULT_MARKER_SIZE_CM,
    val sampleCount: Int = 0,
    val reprojectionErrorPx: Double = 0.0,
    val quality: CalibrationQuality = CalibrationQuality.MEDIUM,
    val calibratedFrameWidthPx: Int = 0,
    val calibratedFrameHeightPx: Int = 0
) {
    init {
        require(imageCornersPx.size == 4) {
            "HomographyCalibration requires exactly 4 corner points, got ${imageCornersPx.size}"
        }
        require(floorWidthMeters > 0.1) {
            "floorWidthMeters must be > 0.1 m, got $floorWidthMeters"
        }
        require(floorHeightMeters > 0.1) {
            "floorHeightMeters must be > 0.1 m, got $floorHeightMeters"
        }
        require(matrixH.size == 9) {
            "matrixH must contain 9 elements (3x3 row-major)"
        }
        require(inverseMatrixH.size == 9) {
            "inverseMatrixH must contain 9 elements (3x3 row-major)"
        }
        require(HomographyMath.isStrictlyConvexQuad(imageCornersPx)) {
            "Polygon formed by [p0, p1, p2, p3] must be strictly convex"
        }
        require(abs(HomographyMath.determinant3x3(matrixH)) > 1e-12) {
            "Homography matrix H must be non-degenerate (det(H) != 0)"
        }
        require(markerSizeCm in MIN_MARKER_SIZE_CM..MAX_MARKER_SIZE_CM) {
            "markerSizeCm must be in $MIN_MARKER_SIZE_CM..$MAX_MARKER_SIZE_CM, got $markerSizeCm"
        }
        require(sampleCount in 0..MAX_SAMPLE_COUNT) {
            "sampleCount must be in 0..$MAX_SAMPLE_COUNT, got $sampleCount"
        }
        require(reprojectionErrorPx >= 0.0) {
            "reprojectionErrorPx must be >= 0.0, got $reprojectionErrorPx"
        }
    }

    val isConfirmedAutoCalibrated: Boolean
        get() = calibrationMode == CalibrationMode.ARUCO_AUTO && sampleCount >= 1

    val safeBoundaryCornersMeters: List<Point2D>
        get() = imageCornersPx.map { HomographyMath.imageToFloor(it, matrixH) }

    fun isImagePointInSafeBoundary(pointPx: Point2D): Boolean {
        return HomographyMath.isPointInsideConvexQuad(pointPx, imageCornersPx)
    }

    fun isFloorPointInSafeBoundary(pointMeters: Point2D): Boolean {
        return HomographyMath.isPointInsideConvexQuad(pointMeters, safeBoundaryCornersMeters)
    }

    /**
     * Returns an updated calibration with new [newCornersPx] safe drive boundary handles while keeping
     * [matrixH] and [inverseMatrixH] bitwise identical (zero metric drift).
     */
    fun withUpdatedSafeBoundary(newCornersPx: List<Point2D>): HomographyCalibration {
        require(newCornersPx.size == 4) {
            "Safe drive boundary requires 4 corners, got ${newCornersPx.size}"
        }
        require(HomographyMath.isStrictlyConvexQuad(newCornersPx)) {
            "Safe drive boundary corners must form a strictly convex quadrilateral"
        }
        val projected = newCornersPx.map { HomographyMath.imageToFloor(it, matrixH) }
        val minX = projected.minOf { it.x }
        val maxX = projected.maxOf { it.x }
        val minY = projected.minOf { it.y }
        val maxY = projected.maxOf { it.y }
        return copy(
            imageCornersPx = newCornersPx.toList(),
            floorWidthMeters = (maxX - minX).coerceAtLeast(0.15),
            floorHeightMeters = (maxY - minY).coerceAtLeast(0.15)
        )
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is HomographyCalibration) return false
        return imageCornersPx == other.imageCornersPx &&
            floorWidthMeters == other.floorWidthMeters &&
            floorHeightMeters == other.floorHeightMeters &&
            matrixH.contentEquals(other.matrixH) &&
            inverseMatrixH.contentEquals(other.inverseMatrixH) &&
            calibrationMode == other.calibrationMode &&
            markerSizeCm == other.markerSizeCm &&
            sampleCount == other.sampleCount &&
            reprojectionErrorPx == other.reprojectionErrorPx &&
            quality == other.quality &&
            calibratedFrameWidthPx == other.calibratedFrameWidthPx &&
            calibratedFrameHeightPx == other.calibratedFrameHeightPx
    }

    override fun hashCode(): Int {
        var result = imageCornersPx.hashCode()
        result = 31 * result + floorWidthMeters.hashCode()
        result = 31 * result + floorHeightMeters.hashCode()
        result = 31 * result + matrixH.contentHashCode()
        result = 31 * result + inverseMatrixH.contentHashCode()
        result = 31 * result + calibrationMode.hashCode()
        result = 31 * result + markerSizeCm.hashCode()
        result = 31 * result + sampleCount
        result = 31 * result + reprojectionErrorPx.hashCode()
        result = 31 * result + quality.hashCode()
        result = 31 * result + calibratedFrameWidthPx
        result = 31 * result + calibratedFrameHeightPx
        return result
    }

    companion object {
        const val DEFAULT_FLOOR_WIDTH_METERS = 2.0
        const val DEFAULT_FLOOR_HEIGHT_METERS = 1.5
        const val DEFAULT_MARKER_SIZE_CM = 10.0
        const val MIN_MARKER_SIZE_CM = 2.0
        const val MAX_MARKER_SIZE_CM = 100.0
        const val MAX_SAMPLE_COUNT = 3
    }
}
