package com.example.robotjcontrolerfixedcamera_as.domain.model

import com.example.robotjcontrolerfixedcamera_as.homography.HomographyMath
import kotlin.math.abs

/**
 * Defines the projective mapping between camera image coordinates and the physical floor plane (FR-HOM-01..07).
 *
 * @property imageCornersPx 4 draggable handle coordinates [p0, p1, p2, p3] (Top-Left, Top-Right, Bottom-Right, Bottom-Left) in image space.
 * @property floorWidthMeters Real-world width of the calibrated floor zone (default 2.0 m; must be > 0.1).
 * @property floorHeightMeters Real-world height/depth of the calibrated floor zone (default 1.5 m; must be > 0.1).
 * @property matrixH Flattened 9-element row-major 3x3 homography matrix mapping image (u, v) -> metric floor (x, y).
 * @property inverseMatrixH Flattened 9-element row-major 3x3 inverse homography matrix mapping metric floor (x, y) -> image (u, v).
 */
data class HomographyCalibration(
    val imageCornersPx: List<Point2D>,
    val floorWidthMeters: Double = DEFAULT_FLOOR_WIDTH_METERS,
    val floorHeightMeters: Double = DEFAULT_FLOOR_HEIGHT_METERS,
    val matrixH: DoubleArray,
    val inverseMatrixH: DoubleArray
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
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is HomographyCalibration) return false
        return imageCornersPx == other.imageCornersPx &&
            floorWidthMeters == other.floorWidthMeters &&
            floorHeightMeters == other.floorHeightMeters &&
            matrixH.contentEquals(other.matrixH) &&
            inverseMatrixH.contentEquals(other.inverseMatrixH)
    }

    override fun hashCode(): Int {
        var result = imageCornersPx.hashCode()
        result = 31 * result + floorWidthMeters.hashCode()
        result = 31 * result + floorHeightMeters.hashCode()
        result = 31 * result + matrixH.contentHashCode()
        result = 31 * result + inverseMatrixH.contentHashCode()
        return result
    }

    companion object {
        const val DEFAULT_FLOOR_WIDTH_METERS = 2.0
        const val DEFAULT_FLOOR_HEIGHT_METERS = 1.5
    }
}
