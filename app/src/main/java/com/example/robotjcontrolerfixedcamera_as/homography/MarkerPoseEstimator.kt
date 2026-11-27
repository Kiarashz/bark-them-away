package com.example.robotjcontrolerfixedcamera_as.homography

import com.example.robotjcontrolerfixedcamera_as.domain.model.CameraIntrinsics
import com.example.robotjcontrolerfixedcamera_as.domain.model.Point2D
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Candidate 6-DOF pose of a square ArUco marker in camera coordinates (meters).
 *
 * @property rotationMatrix3x3 Row-major 3x3 rotation matrix R in SO(3) mapping marker -> camera.
 * @property translationMeters 3-element translation vector [tx, ty, tz] in meters in camera frame.
 * @property reprojectionErrorPx RMS corner reprojection error in upright image pixels.
 */
data class PlanarPoseCandidate(
    val rotationMatrix3x3: DoubleArray,
    val translationMeters: DoubleArray,
    val reprojectionErrorPx: Double
) {
    init {
        require(rotationMatrix3x3.size == 9) { "Expected 9-element rotationMatrix3x3" }
        require(translationMeters.size == 3) { "Expected 3-element translationMeters" }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PlanarPoseCandidate) return false
        return rotationMatrix3x3.contentEquals(other.rotationMatrix3x3) &&
            translationMeters.contentEquals(other.translationMeters) &&
            reprojectionErrorPx == other.reprojectionErrorPx
    }

    override fun hashCode(): Int {
        var result = rotationMatrix3x3.contentHashCode()
        result = 31 * result + translationMeters.contentHashCode()
        result = 31 * result + reprojectionErrorPx.hashCode()
        return result
    }
}

/**
 * Hardware-decoupled contract for estimating candidate 6-DOF poses of a square planar ArUco marker.
 */
fun interface MarkerPoseEstimator {
    fun estimateSquarePoseCandidates(
        cornersPx: List<Point2D>,
        markerSizeMeters: Double,
        intrinsics: CameraIntrinsics
    ): List<PlanarPoseCandidate>
}

/**
 * Deterministic pure-Kotlin planar square pose estimator (IPPE-free algebraic decomposition +
 * damped Levenberg-Marquardt 6-DOF refinement) for JVM unit testing and JNI-less fallback.
 *
 * Uses the exact same 3D corner convention as OpenCV `SOLVEPNP_IPPE_SQUARE`:
 * `c0 (TL) = (-s/2, +s/2, 0)`, `c1 (TR) = (+s/2, +s/2, 0)`,
 * `c2 (BR) = (+s/2, -s/2, 0)`, `c3 (BL) = (-s/2, -s/2, 0)`.
 */
object PureKotlinPlanarPoseEstimator : MarkerPoseEstimator {

    internal fun squareObjectPoints(markerSizeMeters: Double): Array<DoubleArray> {
        val h = markerSizeMeters / 2.0
        return arrayOf(
            doubleArrayOf(-h, h, 0.0),
            doubleArrayOf(h, h, 0.0),
            doubleArrayOf(h, -h, 0.0),
            doubleArrayOf(-h, -h, 0.0)
        )
    }

    override fun estimateSquarePoseCandidates(
        cornersPx: List<Point2D>,
        markerSizeMeters: Double,
        intrinsics: CameraIntrinsics
    ): List<PlanarPoseCandidate> {
        if (cornersPx.size != 4 || markerSizeMeters <= 0.0) return emptyList()

        val half = markerSizeMeters / 2.0
        val obj2d = listOf(
            Point2D(-half, half),
            Point2D(half, half),
            Point2D(half, -half),
            Point2D(-half, -half)
        )

        val hObjToImg = try {
            HomographyMath.solvePerspectiveTransform(src = obj2d, dst = cornersPx)
        } catch (_: IllegalArgumentException) {
            return emptyList()
        }

        // Compute K^-1 * H = [m1, m2, m3]
        val invFx = 1.0 / intrinsics.fx
        val invFy = 1.0 / intrinsics.fy
        val cx = intrinsics.cx
        val cy = intrinsics.cy

        fun kInvCol(col: Int): DoubleArray {
            val h0 = hObjToImg[col]
            val h1 = hObjToImg[3 + col]
            val h2 = hObjToImg[6 + col]
            return doubleArrayOf(
                (h0 - cx * h2) * invFx,
                (h1 - cy * h2) * invFy,
                h2
            )
        }

        var m1 = kInvCol(0)
        var m2 = kInvCol(1)
        var m3 = kInvCol(2)

        if (m3[2] < 0.0) {
            m1 = doubleArrayOf(-m1[0], -m1[1], -m1[2])
            m2 = doubleArrayOf(-m2[0], -m2[1], -m2[2])
            m3 = doubleArrayOf(-m3[0], -m3[1], -m3[2])
        }

        val norm1 = norm3(m1)
        val norm2 = norm3(m2)
        val lambda = 0.5 * (norm1 + norm2)
        if (lambda < 1e-9) return emptyList()

        val r1Raw = scale3(m1, 1.0 / lambda)
        val r2Raw = scale3(m2, 1.0 / lambda)
        var t = scale3(m3, 1.0 / lambda)

        // Closest SO(3) polar orthonormalization for (r1Raw, r2Raw)
        var rInit = orthonormalizeFromTwoColumns(r1Raw, r2Raw)
        val objPts = squareObjectPoints(markerSizeMeters)

        // Refine 6-DOF pose (w = [wx, wy, wz], t = [tx, ty, tz]) via damped Gauss-Newton
        var currentR = rInit
        var currentT = t
        var currentErr = computeRmsReprojectionErrorPx(objPts, cornersPx, currentR, currentT, intrinsics)
        var damping = 1e-3

        for (iter in 0 until 20) {
            val residual = DoubleArray(8)
            val jac = Array(8) { DoubleArray(6) }
            val proj = projectCorners(objPts, currentR, currentT, intrinsics) ?: break

            for (i in 0 until 4) {
                residual[i * 2] = cornersPx[i].x - proj[i].x
                residual[i * 2 + 1] = cornersPx[i].y - proj[i].y
            }

            val eps = 1e-5
            for (p in 0 until 6) {
                val delta = DoubleArray(6).apply { this[p] = eps }
                val pertR = HomographyMath.multiply3x3(
                    rodrigues(delta[0], delta[1], delta[2]),
                    currentR
                )
                val pertT = doubleArrayOf(
                    currentT[0] + delta[3],
                    currentT[1] + delta[4],
                    currentT[2] + delta[5]
                )
                val pertProj = projectCorners(objPts, pertR, pertT, intrinsics) ?: break
                for (i in 0 until 4) {
                    jac[i * 2][p] = (pertProj[i].x - proj[i].x) / eps
                    jac[i * 2 + 1][p] = (pertProj[i].y - proj[i].y) / eps
                }
            }

            // Normal equations: (J^T J + damping * I) * step = J^T r
            val jtj = Array(6) { DoubleArray(6) }
            val jtr = DoubleArray(6)
            for (row in 0 until 8) {
                for (c1 in 0 until 6) {
                    jtr[c1] += jac[row][c1] * residual[row]
                    for (c2 in 0 until 6) {
                        jtj[c1][c2] += jac[row][c1] * jac[row][c2]
                    }
                }
            }
            for (i in 0 until 6) {
                jtj[i][i] += damping * (1.0 + jtj[i][i])
            }

            val step = solveLinear6x6(jtj, jtr) ?: break
            val stepNorm = sqrt(step.sumOf { it * it })
            if (stepNorm < 1e-7) break

            val nextR = orthonormalize3x3(
                HomographyMath.multiply3x3(rodrigues(step[0], step[1], step[2]), currentR)
            )
            val nextT = doubleArrayOf(
                currentT[0] + step[3],
                currentT[1] + step[4],
                currentT[2] + step[5]
            )
            val nextErr = computeRmsReprojectionErrorPx(objPts, cornersPx, nextR, nextT, intrinsics)
            if (nextErr < currentErr) {
                val improvement = currentErr - nextErr
                currentR = nextR
                currentT = nextT
                currentErr = nextErr
                damping = (damping * 0.5).coerceAtLeast(1e-6)
                if (improvement < 1e-6) break
            } else {
                damping = (damping * 5.0).coerceAtMost(1e4)
            }
        }

        return listOf(
            PlanarPoseCandidate(
                rotationMatrix3x3 = currentR,
                translationMeters = currentT,
                reprojectionErrorPx = currentErr
            )
        )
    }

    internal fun computeRmsReprojectionErrorPx(
        objPts: Array<DoubleArray>,
        imagePts: List<Point2D>,
        r: DoubleArray,
        t: DoubleArray,
        intrinsics: CameraIntrinsics
    ): Double {
        val projected = projectCorners(objPts, r, t, intrinsics) ?: return Double.MAX_VALUE
        var sqSum = 0.0
        for (i in 0 until 4) {
            val dx = projected[i].x - imagePts[i].x
            val dy = projected[i].y - imagePts[i].y
            sqSum += dx * dx + dy * dy
        }
        return sqrt(sqSum / 4.0)
    }

    private fun projectCorners(
        objPts: Array<DoubleArray>,
        r: DoubleArray,
        t: DoubleArray,
        intrinsics: CameraIntrinsics
    ): List<Point2D>? {
        val out = ArrayList<Point2D>(4)
        val dist = intrinsics.distortionCoeffs
        val hasDist = dist.size == 5
        for (pt in objPts) {
            val xc = r[0] * pt[0] + r[1] * pt[1] + r[2] * pt[2] + t[0]
            val yc = r[3] * pt[0] + r[4] * pt[1] + r[5] * pt[2] + t[1]
            val zc = r[6] * pt[0] + r[7] * pt[1] + r[8] * pt[2] + t[2]
            if (zc <= 1e-4) return null
            val xn = xc / zc
            val yn = yc / zc
            val (xd, yd) = if (hasDist) {
                val r2 = xn * xn + yn * yn
                val r4 = r2 * r2
                val r6 = r4 * r2
                val radial = 1.0 + dist[0] * r2 + dist[1] * r4 + dist[4] * r6
                val xDist = xn * radial + 2.0 * dist[2] * xn * yn + dist[3] * (r2 + 2.0 * xn * xn)
                val yDist = yn * radial + dist[2] * (r2 + 2.0 * yn * yn) + 2.0 * dist[3] * xn * yn
                xDist to yDist
            } else {
                xn to yn
            }
            out.add(
                Point2D(
                    x = intrinsics.fx * xd + intrinsics.cx,
                    y = intrinsics.fy * yd + intrinsics.cy
                )
            )
        }
        return out
    }

    private fun orthonormalizeFromTwoColumns(r1Raw: DoubleArray, r2Raw: DoubleArray): DoubleArray {
        val a = normalize3(r1Raw)
        val b = normalize3(r2Raw)
        val sumNorm = norm3(doubleArrayOf(a[0] + b[0], a[1] + b[1], a[2] + b[2]))
        val diffNorm = norm3(doubleArrayOf(a[0] - b[0], a[1] - b[1], a[2] - b[2]))
        val (r1, r2) = if (sumNorm > 1e-6 && diffNorm > 1e-6) {
            val u = doubleArrayOf((a[0] + b[0]) / sumNorm, (a[1] + b[1]) / sumNorm, (a[2] + b[2]) / sumNorm)
            val v = doubleArrayOf((a[0] - b[0]) / diffNorm, (a[1] - b[1]) / diffNorm, (a[2] - b[2]) / diffNorm)
            val invSqrt2 = 1.0 / sqrt(2.0)
            doubleArrayOf((u[0] + v[0]) * invSqrt2, (u[1] + v[1]) * invSqrt2, (u[2] + v[2]) * invSqrt2) to
                doubleArrayOf((u[0] - v[0]) * invSqrt2, (u[1] - v[1]) * invSqrt2, (u[2] - v[2]) * invSqrt2)
        } else {
            val r2Proj = normalize3(
                doubleArrayOf(
                    b[0] - dot3(a, b) * a[0],
                    b[1] - dot3(a, b) * a[1],
                    b[2] - dot3(a, b) * a[2]
                )
            )
            a to r2Proj
        }
        val r3 = cross3(r1, r2)
        return doubleArrayOf(
            r1[0], r2[0], r3[0],
            r1[1], r2[1], r3[1],
            r1[2], r2[2], r3[2]
        )
    }

    private fun orthonormalize3x3(r: DoubleArray): DoubleArray {
        return orthonormalizeFromTwoColumns(
            doubleArrayOf(r[0], r[3], r[6]),
            doubleArrayOf(r[1], r[4], r[7])
        )
    }

    private fun rodrigues(wx: Double, wy: Double, wz: Double): DoubleArray {
        val theta = sqrt(wx * wx + wy * wy + wz * wz)
        if (theta < 1e-12) {
            return doubleArrayOf(
                1.0, -wz, wy,
                wz, 1.0, -wx,
                -wy, wx, 1.0
            )
        }
        val kx = wx / theta
        val ky = wy / theta
        val kz = wz / theta
        val c = cos(theta)
        val s = sin(theta)
        val v = 1.0 - c
        return doubleArrayOf(
            c + kx * kx * v, kx * ky * v - kz * s, kx * kz * v + ky * s,
            ky * kx * v + kz * s, c + ky * ky * v, ky * kz * v - kx * s,
            kz * kx * v - ky * s, kz * ky * v + kx * s, c + kz * kz * v
        )
    }

    private fun solveLinear6x6(a: Array<DoubleArray>, b: DoubleArray): DoubleArray? {
        val n = 6
        val m = Array(n) { r -> a[r].copyOf() }
        val rhs = b.copyOf()
        for (col in 0 until n) {
            var pivot = col
            var maxVal = abs(m[col][col])
            for (row in (col + 1) until n) {
                val cand = abs(m[row][col])
                if (cand > maxVal) {
                    maxVal = cand
                    pivot = row
                }
            }
            if (maxVal < 1e-12) return null
            if (pivot != col) {
                val tmp = m[col]; m[col] = m[pivot]; m[pivot] = tmp
                val tb = rhs[col]; rhs[col] = rhs[pivot]; rhs[pivot] = tb
            }
            val diag = m[col][col]
            for (row in (col + 1) until n) {
                val f = m[row][col] / diag
                rhs[row] -= f * rhs[col]
                for (k in col until n) {
                    m[row][k] -= f * m[col][k]
                }
            }
        }
        val x = DoubleArray(n)
        for (row in (n - 1) downTo 0) {
            var sum = rhs[row]
            for (col in (row + 1) until n) {
                sum -= m[row][col] * x[col]
            }
            x[row] = sum / m[row][row]
        }
        return x
    }

    private fun norm3(v: DoubleArray): Double = hypot(hypot(v[0], v[1]), v[2])
    private fun scale3(v: DoubleArray, s: Double): DoubleArray = doubleArrayOf(v[0] * s, v[1] * s, v[2] * s)
    private fun dot3(a: DoubleArray, b: DoubleArray): Double = a[0] * b[0] + a[1] * b[1] + a[2] * b[2]
    private fun normalize3(v: DoubleArray): DoubleArray {
        val n = norm3(v).coerceAtLeast(1e-12)
        return scale3(v, 1.0 / n)
    }
    private fun cross3(a: DoubleArray, b: DoubleArray): DoubleArray = doubleArrayOf(
        a[1] * b[2] - a[2] * b[1],
        a[2] * b[0] - a[0] * b[2],
        a[0] * b[1] - a[1] * b[0]
    )
}
