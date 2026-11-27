package com.example.robotjcontrolerfixedcamera_as.homography

import com.example.robotjcontrolerfixedcamera_as.domain.model.HomographyCalibration
import com.example.robotjcontrolerfixedcamera_as.domain.model.Point2D
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * Pure-Kotlin 8-DOF projective homography solver and coordinate transformer (FR-HOM-03..06).
 * Matches OpenCV's getPerspectiveTransform to within machine precision while remaining 100% JVM-testable.
 */
object HomographyMath : HomographySolver {

    override fun computeHomography(
        imageCornersPx: List<Point2D>,
        floorWidthMeters: Double,
        floorHeightMeters: Double
    ): HomographyCalibration {
        require(imageCornersPx.size == 4) {
            "Expected 4 corner points [p0, p1, p2, p3], got ${imageCornersPx.size}"
        }
        require(floorWidthMeters > 0.1 && floorHeightMeters > 0.1) {
            "Floor dimensions must be > 0.1 m (got ${floorWidthMeters}m x ${floorHeightMeters}m)"
        }
        require(isStrictlyConvexQuad(imageCornersPx)) {
            "Calibration quad [p0, p1, p2, p3] must be strictly convex"
        }

        val dstFloorCorners = listOf(
            Point2D(0.0, 0.0),
            Point2D(floorWidthMeters, 0.0),
            Point2D(floorWidthMeters, floorHeightMeters),
            Point2D(0.0, floorHeightMeters)
        )

        val matrixH = solvePerspectiveTransform(src = imageCornersPx, dst = dstFloorCorners)
        val inverseMatrixH = invert3x3(matrixH)

        return HomographyCalibration(
            imageCornersPx = imageCornersPx,
            floorWidthMeters = floorWidthMeters,
            floorHeightMeters = floorHeightMeters,
            matrixH = matrixH,
            inverseMatrixH = inverseMatrixH
        )
    }

    override fun imageToFloor(pointPx: Point2D, matrixH: DoubleArray): Point2D {
        return projectPoint(pointPx, matrixH)
    }

    override fun floorToImage(pointMeters: Point2D, inverseMatrixH: DoubleArray): Point2D {
        return projectPoint(pointMeters, inverseMatrixH)
    }

    /**
     * Projects both the marker centroid P_center(u, v) and a forward orientation point
     * P_forward(u + cos(theta_px), v + sin(theta_px)) through H into floor coordinates
     * to compute true ground heading angle theta_floor (FR-HOM-06).
     */
    override fun transformHeading(
        centroidPx: Point2D,
        headingRadPx: Double,
        matrixH: DoubleArray
    ): Double {
        val forwardPx = Point2D(
            x = centroidPx.x + cos(headingRadPx),
            y = centroidPx.y + sin(headingRadPx)
        )
        val centerFloor = projectPoint(centroidPx, matrixH)
        val forwardFloor = projectPoint(forwardPx, matrixH)
        return atan2(
            forwardFloor.y - centerFloor.y,
            forwardFloor.x - centerFloor.x
        )
    }

    const val MIN_CALIBRATION_QUAD_AREA_PX2 = 1000.0

    /**
     * Computes the unsigned polygon area (in square pixels) of a 4-corner quadrilateral using the Shoelace formula.
     */
    fun polygonAreaPx2(corners: List<Point2D>): Double {
        if (corners.size != 4) return 0.0
        var sum = 0.0
        for (i in 0 until 4) {
            val a = corners[i]
            val b = corners[(i + 1) % 4]
            sum += a.x * b.y - b.x * a.y
        }
        return 0.5 * abs(sum)
    }

    /**
     * Checks that the 4-point polygon [p0, p1, p2, p3] is strictly convex (all 4 consecutive
     * edge cross-products have the same non-zero sign, diagonals intersect strictly inside,
     * and polygon area is at least [MIN_CALIBRATION_QUAD_AREA_PX2]).
     */
    fun isStrictlyConvexQuad(corners: List<Point2D>): Boolean {
        if (corners.size != 4) return false
        var positiveCount = 0
        var negativeCount = 0
        for (i in 0 until 4) {
            val a = corners[i]
            val b = corners[(i + 1) % 4]
            val c = corners[(i + 2) % 4]
            val abX = b.x - a.x
            val abY = b.y - a.y
            val bcX = c.x - b.x
            val bcY = c.y - b.y
            val cross = abX * bcY - abY * bcX
            if (cross > 1e-6) {
                positiveCount++
            } else if (cross < -1e-6) {
                negativeCount++
            } else {
                return false // Collinear or degenerate edge
            }
        }
        val isConvex = positiveCount == 4 || negativeCount == 4
        return isConvex && polygonAreaPx2(corners) >= MIN_CALIBRATION_QUAD_AREA_PX2
    }

    /**
     * Returns true iff [point] lies inside or on the boundary of the 4-corner convex polygon [quadCorners]
     * (supporting both clockwise and counter-clockwise vertex ordering).
     */
    fun isPointInsideConvexQuad(point: Point2D, quadCorners: List<Point2D>): Boolean {
        if (quadCorners.size != 4) return false
        var hasPositive = false
        var hasNegative = false
        for (i in 0 until 4) {
            val a = quadCorners[i]
            val b = quadCorners[(i + 1) % 4]
            val cross = (b.x - a.x) * (point.y - a.y) - (b.y - a.y) * (point.x - a.x)
            if (cross > 1e-9) {
                hasPositive = true
            } else if (cross < -1e-9) {
                hasNegative = true
            }
            if (hasPositive && hasNegative) return false
        }
        return true
    }

    /**
     * Multiplies two row-major 3x3 matrices [a] * [b].
     */
    fun multiply3x3(a: DoubleArray, b: DoubleArray): DoubleArray {
        require(a.size == 9 && b.size == 9) { "Expected 9-element 3x3 matrices" }
        val out = DoubleArray(9)
        for (row in 0 until 3) {
            val r = row * 3
            for (col in 0 until 3) {
                out[r + col] =
                    a[r] * b[col] +
                    a[r + 1] * b[3 + col] +
                    a[r + 2] * b[6 + col]
            }
        }
        return out
    }

    fun determinant3x3(m: DoubleArray): Double {
        require(m.size == 9) { "Expected 9-element 3x3 matrix" }
        return m[0] * (m[4] * m[8] - m[5] * m[7]) -
            m[1] * (m[3] * m[8] - m[5] * m[6]) +
            m[2] * (m[3] * m[7] - m[4] * m[6])
    }

    fun invert3x3(m: DoubleArray): DoubleArray {
        val det = determinant3x3(m)
        require(abs(det) > 1e-12) { "Cannot invert singular 3x3 homography matrix (det=$det)" }
        val invDet = 1.0 / det
        return doubleArrayOf(
            (m[4] * m[8] - m[5] * m[7]) * invDet,
            (m[2] * m[7] - m[1] * m[8]) * invDet,
            (m[1] * m[5] - m[2] * m[4]) * invDet,
            (m[5] * m[6] - m[3] * m[8]) * invDet,
            (m[0] * m[8] - m[2] * m[6]) * invDet,
            (m[2] * m[3] - m[0] * m[5]) * invDet,
            (m[3] * m[7] - m[4] * m[6]) * invDet,
            (m[1] * m[6] - m[0] * m[7]) * invDet,
            (m[0] * m[4] - m[1] * m[3]) * invDet
        )
    }

    private fun projectPoint(p: Point2D, m: DoubleArray): Point2D {
        val xPrime = m[0] * p.x + m[1] * p.y + m[2]
        val yPrime = m[3] * p.x + m[4] * p.y + m[5]
        val w = m[6] * p.x + m[7] * p.y + m[8]
        val safeW = if (abs(w) < 1e-12) 1e-12 else w
        return Point2D(xPrime / safeW, yPrime / safeW)
    }

    /**
     * Solves the 8x8 linear system A * h = b for the 8 projective parameters h0..h7 (with h8 = 1.0)
     * using Gaussian elimination with partial pivoting.
     */
    internal fun solvePerspectiveTransform(src: List<Point2D>, dst: List<Point2D>): DoubleArray {
        val a = Array(8) { DoubleArray(8) }
        val b = DoubleArray(8)

        for (i in 0 until 4) {
            val u = src[i].x
            val v = src[i].y
            val x = dst[i].x
            val y = dst[i].y

            val r1 = i * 2
            a[r1][0] = u
            a[r1][1] = v
            a[r1][2] = 1.0
            a[r1][3] = 0.0
            a[r1][4] = 0.0
            a[r1][5] = 0.0
            a[r1][6] = -u * x
            a[r1][7] = -v * x
            b[r1] = x

            val r2 = r1 + 1
            a[r2][0] = 0.0
            a[r2][1] = 0.0
            a[r2][2] = 0.0
            a[r2][3] = u
            a[r2][4] = v
            a[r2][5] = 1.0
            a[r2][6] = -u * y
            a[r2][7] = -v * y
            b[r2] = y
        }

        val h = solveLinearSystem8x8(a, b)
        return doubleArrayOf(
            h[0], h[1], h[2],
            h[3], h[4], h[5],
            h[6], h[7], 1.0
        )
    }

    private fun solveLinearSystem8x8(a: Array<DoubleArray>, b: DoubleArray): DoubleArray {
        val n = 8
        for (col in 0 until n) {
            var pivotRow = col
            var maxVal = abs(a[col][col])
            for (row in (col + 1) until n) {
                val candidate = abs(a[row][col])
                if (candidate > maxVal) {
                    maxVal = candidate
                    pivotRow = row
                }
            }
            require(maxVal > 1e-12) { "Singular homography system: points are collinear or degenerate" }

            if (pivotRow != col) {
                val tmpRow = a[col]
                a[col] = a[pivotRow]
                a[pivotRow] = tmpRow
                val tmpB = b[col]
                b[col] = b[pivotRow]
                b[pivotRow] = tmpB
            }

            val pivot = a[col][col]
            for (row in (col + 1) until n) {
                val factor = a[row][col] / pivot
                b[row] -= factor * b[col]
                for (k in col until n) {
                    a[row][k] -= factor * a[col][k]
                }
            }
        }

        val x = DoubleArray(n)
        for (row in (n - 1) downTo 0) {
            var sum = b[row]
            for (col in (row + 1) until n) {
                sum -= a[row][col] * x[col]
            }
            x[row] = sum / a[row][row]
        }
        return x
    }
}
