package com.example.robotjcontrolerfixedcamera_as.homography

import com.example.robotjcontrolerfixedcamera_as.domain.model.ArUcoCalibrationSample
import com.example.robotjcontrolerfixedcamera_as.domain.model.CalibrationMode
import com.example.robotjcontrolerfixedcamera_as.domain.model.CalibrationQuality
import com.example.robotjcontrolerfixedcamera_as.domain.model.CameraIntrinsics
import com.example.robotjcontrolerfixedcamera_as.domain.model.HomographyCalibration
import com.example.robotjcontrolerfixedcamera_as.domain.model.Point2D
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

sealed interface AutoCalibrationSolveResult {
    data class Success(
        val calibration: HomographyCalibration,
        val planeNormalCamera: DoubleArray,
        val cameraHeightMeters: Double,
        val qualityWarning: String?
    ) : AutoCalibrationSolveResult {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is Success) return false
            return calibration == other.calibration &&
                planeNormalCamera.contentEquals(other.planeNormalCamera) &&
                cameraHeightMeters == other.cameraHeightMeters &&
                qualityWarning == other.qualityWarning
        }

        override fun hashCode(): Int {
            var result = calibration.hashCode()
            result = 31 * result + planeNormalCamera.contentHashCode()
            result = 31 * result + cameraHeightMeters.hashCode()
            result = 31 * result + (qualityWarning?.hashCode() ?: 0)
            return result
        }
    }

    data class Failure(val reason: String) : AutoCalibrationSolveResult
}

/**
 * Pure-Kotlin 3D floor-plane solver that turns 1..3 [ArUcoCalibrationSample] observations and
 * upright [CameraIntrinsics] into a metric [HomographyCalibration] (`CalibrationMode.ARUCO_AUTO`).
 *
 * Key properties:
 * - Resolves planar IPPE ambiguity across 2..3 samples by evaluating all `<= 8` pose combinations
 *   for 3D coplanarity and locking metric scale against the known marker side length.
 * - Anchors the metric floor origin [O_floor] independently of [safeBoundaryCornersPx] so dragging
 *   safe boundary handles later causes 0.0 mm drift in metric floor coordinates.
 */
class ArUcoFloorCalibrator(
    private val poseEstimator: MarkerPoseEstimator = PureKotlinPlanarPoseEstimator
) {

    fun calibrateFloor(
        samples: List<ArUcoCalibrationSample>,
        intrinsics: CameraIntrinsics,
        safeBoundaryCornersPx: List<Point2D>
    ): AutoCalibrationSolveResult {
        if (samples.isEmpty()) {
            return AutoCalibrationSolveResult.Failure("Capture at least 1 ArUco marker sample first.")
        }
        if (samples.size > HomographyCalibration.MAX_SAMPLE_COUNT) {
            return AutoCalibrationSolveResult.Failure(
                "At most ${HomographyCalibration.MAX_SAMPLE_COUNT} calibration samples are supported."
            )
        }
        if (safeBoundaryCornersPx.size != 4 || !HomographyMath.isStrictlyConvexQuad(safeBoundaryCornersPx)) {
            return AutoCalibrationSolveResult.Failure(
                "Safe drive boundary corners must form a valid convex quadrilateral."
            )
        }

        val perSampleCandidates = ArrayList<List<PlanarPoseCandidate>>(samples.size)
        for ((idx, sample) in samples.withIndex()) {
            val rawCandidates = poseEstimator.estimateSquarePoseCandidates(
                cornersPx = sample.averagedCornersPx,
                markerSizeMeters = sample.markerSizeMeters,
                intrinsics = intrinsics
            )
            val plausible = rawCandidates.filter { isPhysicallyPlausible(it) }
            if (plausible.isEmpty()) {
                return AutoCalibrationSolveResult.Failure(
                    "Sample #${idx + 1} has an implausible or overly tilted marker angle. Place the marker flat in clear view and try again."
                )
            }
            perSampleCandidates.add(plausible.take(2))
        }

        val (planeNormal, planeD, meanReprojPx) = if (samples.size == 1) {
            val best = perSampleCandidates[0].minBy { it.reprojectionErrorPx }
            val rawNormal = doubleArrayOf(
                best.rotationMatrix3x3[2],
                best.rotationMatrix3x3[5],
                best.rotationMatrix3x3[8]
            )
            val n = orientNormalTowardCamera(normalize3(rawNormal))
            val d = dot3(n, best.translationMeters)
            Triple(n, d, best.reprojectionErrorPx)
        } else {
            solveJointMultiSpotPlane(samples, perSampleCandidates, intrinsics)
                ?: return AutoCalibrationSolveResult.Failure(
                    "Could not fit a consistent flat floor plane across samples. Ensure all spots lie on the same floor."
                )
        }

        val cameraHeightMeters = -planeD
        if (cameraHeightMeters <= MIN_CAMERA_HEIGHT_METERS || abs(planeNormal[2]) < MIN_ABS_NORMAL_Z) {
            return AutoCalibrationSolveResult.Failure(
                "Solved floor plane is too steep or too close (${"%.2f".format(cameraHeightMeters)} m). Reposition marker and retry."
            )
        }
        if (meanReprojPx > MAX_ACCEPTABLE_REPROJECTION_ERROR_PX) {
            return AutoCalibrationSolveResult.Failure(
                "Marker corner alignment error is too high (${"%.1f".format(meanReprojPx)} px). Check marker size and lighting."
            )
        }

        // Camera-aligned orthonormal floor basis (e_x: image right, e_y: image down)
        val rawEx = doubleArrayOf(1.0 - planeNormal[0] * planeNormal[0], -planeNormal[0] * planeNormal[1], -planeNormal[0] * planeNormal[2])
        val ex = normalize3(rawEx)
        var ey = normalize3(cross3(planeNormal, ex))
        if (ey[1] < 0.0) {
            ey = doubleArrayOf(-ey[0], -ey[1], -ey[2])
        }

        // Fixed floor origin independent of safeBoundaryCornersPx
        val originFloor = resolveFixedFloorOrigin(intrinsics, planeNormal, planeD, ex, ey)
            ?: return AutoCalibrationSolveResult.Failure(
                "Camera view horizon prevents projecting a valid floor coordinate frame."
            )

        val hFloorToImg = buildFloorToImageHomography(intrinsics, ex, ey, originFloor)
        val matrixH = try {
            HomographyMath.invert3x3(hFloorToImg)
        } catch (_: IllegalArgumentException) {
            return AutoCalibrationSolveResult.Failure("Floor plane projection matrix is singular.")
        }

        val projectedBoundary = safeBoundaryCornersPx.map { HomographyMath.imageToFloor(it, matrixH) }
        val minX = projectedBoundary.minOf { it.x }
        val maxX = projectedBoundary.maxOf { it.x }
        val minY = projectedBoundary.minOf { it.y }
        val maxY = projectedBoundary.maxOf { it.y }
        val floorW = (maxX - minX).coerceAtLeast(0.15)
        val floorH = (maxY - minY).coerceAtLeast(0.15)

        val quality = classifyQuality(
            reprojectionErrorPx = meanReprojPx,
            absNormalZ = abs(planeNormal[2]),
            sampleCount = samples.size,
            isEstimatedIntrinsics = intrinsics.isEstimated
        )

        val warning = buildQualityWarning(
            quality = quality,
            sampleCount = samples.size,
            absNormalZ = abs(planeNormal[2]),
            intrinsics = intrinsics
        )

        val calibration = HomographyCalibration(
            imageCornersPx = safeBoundaryCornersPx.toList(),
            floorWidthMeters = floorW,
            floorHeightMeters = floorH,
            matrixH = matrixH,
            inverseMatrixH = hFloorToImg,
            calibrationMode = CalibrationMode.ARUCO_AUTO,
            markerSizeCm = samples.last().markerSizeMeters * 100.0,
            sampleCount = samples.size,
            reprojectionErrorPx = meanReprojPx,
            quality = quality,
            calibratedFrameWidthPx = intrinsics.frameWidthPx,
            calibratedFrameHeightPx = intrinsics.frameHeightPx
        )

        return AutoCalibrationSolveResult.Success(
            calibration = calibration,
            planeNormalCamera = planeNormal,
            cameraHeightMeters = cameraHeightMeters,
            qualityWarning = warning
        )
    }

    private fun isPhysicallyPlausible(candidate: PlanarPoseCandidate): Boolean {
        val tz = candidate.translationMeters[2]
        val nz = candidate.rotationMatrix3x3[8]
        return tz > MIN_CAMERA_HEIGHT_METERS &&
            nz < -MIN_ABS_NORMAL_Z &&
            candidate.reprojectionErrorPx <= MAX_ACCEPTABLE_REPROJECTION_ERROR_PX
    }

    private fun solveJointMultiSpotPlane(
        samples: List<ArUcoCalibrationSample>,
        perSampleCandidates: List<List<PlanarPoseCandidate>>,
        intrinsics: CameraIntrinsics
    ): Triple<DoubleArray, Double, Double>? {
        val combinations = enumerateCombinations(perSampleCandidates)
        var bestScore = Double.MAX_VALUE
        var bestNormal: DoubleArray? = null
        var bestD = 0.0
        var bestMeanReproj = 0.0

        for (combo in combinations) {
            val allCornerPts3d = ArrayList<DoubleArray>(samples.size * 4)
            val normals = ArrayList<DoubleArray>(samples.size)
            var reprojSum = 0.0

            for (i in samples.indices) {
                val cand = combo[i]
                reprojSum += cand.reprojectionErrorPx
                val r = cand.rotationMatrix3x3
                val t = cand.translationMeters
                normals.add(orientNormalTowardCamera(normalize3(doubleArrayOf(r[2], r[5], r[8]))))
                val objPts = PureKotlinPlanarPoseEstimator.squareObjectPoints(samples[i].markerSizeMeters)
                for (obj in objPts) {
                    allCornerPts3d.add(
                        doubleArrayOf(
                            r[0] * obj[0] + r[1] * obj[1] + r[2] * obj[2] + t[0],
                            r[3] * obj[0] + r[4] * obj[1] + r[5] * obj[2] + t[1],
                            r[6] * obj[0] + r[7] * obj[1] + r[8] * obj[2] + t[2]
                        )
                    )
                }
            }

            val (fittedN, fittedD, rmsPlaneResidual) = fitPlane3D(allCornerPts3d) ?: continue
            val meanNormalDev = normals.sumOf { n ->
                val cross = cross3(n, fittedN)
                hypot(hypot(cross[0], cross[1]), cross[2])
            } / normals.size.toDouble()
            val meanReproj = reprojSum / samples.size.toDouble()

            val score = rmsPlaneResidual * 100.0 + meanNormalDev * 2.0 + meanReproj * 0.25
            if (score < bestScore) {
                bestScore = score
                bestNormal = fittedN
                bestD = fittedD
                bestMeanReproj = meanReproj
            }
        }

        val finalNormal = bestNormal ?: return null
        val scaleAdjustedD = refineScaleAgainstPhysicalMarkerSize(samples, intrinsics, finalNormal, bestD)
        return Triple(finalNormal, scaleAdjustedD, bestMeanReproj)
    }

    private fun refineScaleAgainstPhysicalMarkerSize(
        samples: List<ArUcoCalibrationSample>,
        intrinsics: CameraIntrinsics,
        planeNormal: DoubleArray,
        initialD: Double
    ): Double {
        if (abs(initialD) < 1e-6) return initialD
        var ratioSum = 0.0
        var ratioCount = 0

        for (sample in samples) {
            val projected3d = sample.averagedCornersPx.map { ptPx ->
                intersectRayWithPlane(ptPx, intrinsics, planeNormal, initialD) ?: return@map null
            }
            if (projected3d.any { it == null }) continue
            val pts = projected3d.filterNotNull()
            var measuredPerimeter = 0.0
            for (i in 0 until 4) {
                val a = pts[i]
                val b = pts[(i + 1) % 4]
                measuredPerimeter += hypot(hypot(b[0] - a[0], b[1] - a[1]), b[2] - a[2])
            }
            val avgMeasuredSide = measuredPerimeter / 4.0
            if (avgMeasuredSide > 1e-6) {
                ratioSum += sample.markerSizeMeters / avgMeasuredSide
                ratioCount++
            }
        }
        return if (ratioCount > 0) initialD * (ratioSum / ratioCount.toDouble()) else initialD
    }

    private fun fitPlane3D(points: List<DoubleArray>): Triple<DoubleArray, Double, Double>? {
        if (points.size < 3) return null
        val nPts = points.size.toDouble()
        val mean = doubleArrayOf(
            points.sumOf { it[0] } / nPts,
            points.sumOf { it[1] } / nPts,
            points.sumOf { it[2] } / nPts
        )
        // Symmetric 3x3 covariance matrix
        val cov = Array(3) { DoubleArray(3) }
        for (p in points) {
            val dx = p[0] - mean[0]
            val dy = p[1] - mean[1]
            val dz = p[2] - mean[2]
            cov[0][0] += dx * dx; cov[0][1] += dx * dy; cov[0][2] += dx * dz
            cov[1][0] += dy * dx; cov[1][1] += dy * dy; cov[1][2] += dy * dz
            cov[2][0] += dz * dx; cov[2][1] += dz * dy; cov[2][2] += dz * dz
        }

        val smallestEigVec = jacobiSmallestEigenvector3x3(cov)
        val n = orientNormalTowardCamera(normalize3(smallestEigVec))
        val d = dot3(n, mean)
        val sqErrSum = points.sumOf { p ->
            val dist = dot3(n, p) - d
            dist * dist
        }
        return Triple(n, d, sqrt(sqErrSum / nPts))
    }

    private fun jacobiSmallestEigenvector3x3(sym: Array<DoubleArray>): DoubleArray {
        val a = Array(3) { r -> sym[r].copyOf() }
        val v = arrayOf(
            doubleArrayOf(1.0, 0.0, 0.0),
            doubleArrayOf(0.0, 1.0, 0.0),
            doubleArrayOf(0.0, 0.0, 1.0)
        )
        for (sweep in 0 until 20) {
            var p = 0
            var q = 1
            var maxOff = abs(a[0][1])
            if (abs(a[0][2]) > maxOff) { p = 0; q = 2; maxOff = abs(a[0][2]) }
            if (abs(a[1][2]) > maxOff) { p = 1; q = 2; maxOff = abs(a[1][2]) }
            if (maxOff < 1e-12) break

            val app = a[p][p]
            val aqq = a[q][q]
            val apq = a[p][q]
            val phi = 0.5 * atan2(2.0 * apq, aqq - app)
            val c = cos(phi)
            val s = sin(phi)

            a[p][p] = c * c * app - 2.0 * s * c * apq + s * s * aqq
            a[q][q] = s * s * app + 2.0 * s * c * apq + c * c * aqq
            a[p][q] = 0.0
            a[q][p] = 0.0
            for (r in 0 until 3) {
                if (r != p && r != q) {
                    val arp = a[r][p]
                    val arq = a[r][q]
                    a[r][p] = c * arp - s * arq
                    a[p][r] = a[r][p]
                    a[r][q] = s * arp + c * arq
                    a[q][r] = a[r][q]
                }
                val vrp = v[r][p]
                val vrq = v[r][q]
                v[r][p] = c * vrp - s * vrq
                v[r][q] = s * vrp + c * vrq
            }
        }

        var minIdx = 0
        if (a[1][1] < a[minIdx][minIdx]) minIdx = 1
        if (a[2][2] < a[minIdx][minIdx]) minIdx = 2
        return doubleArrayOf(v[0][minIdx], v[1][minIdx], v[2][minIdx])
    }

    private fun resolveFixedFloorOrigin(
        intrinsics: CameraIntrinsics,
        planeNormal: DoubleArray,
        planeD: Double,
        ex: DoubleArray,
        ey: DoubleArray
    ): DoubleArray? {
        val refPx = Point2D(intrinsics.frameWidthPx * 0.15, intrinsics.frameHeightPx * 0.15)
        intersectRayWithPlane(refPx, intrinsics, planeNormal, planeD)?.let { return it }

        val centerPx = Point2D(intrinsics.frameWidthPx * 0.5, intrinsics.frameHeightPx * 0.5)
        val center3d = intersectRayWithPlane(centerPx, intrinsics, planeNormal, planeD) ?: return null
        return doubleArrayOf(
            center3d[0] - ex[0] - ey[0],
            center3d[1] - ex[1] - ey[1],
            center3d[2] - ex[2] - ey[2]
        )
    }

    private fun intersectRayWithPlane(
        pointPx: Point2D,
        intrinsics: CameraIntrinsics,
        planeNormal: DoubleArray,
        planeD: Double
    ): DoubleArray? {
        val ray = doubleArrayOf(
            (pointPx.x - intrinsics.cx) / intrinsics.fx,
            (pointPx.y - intrinsics.cy) / intrinsics.fy,
            1.0
        )
        val denom = dot3(planeNormal, ray)
        if (denom >= -1e-4) return null
        val t = planeD / denom
        if (t <= 0.05) return null
        return doubleArrayOf(t * ray[0], t * ray[1], t * ray[2])
    }

    private fun buildFloorToImageHomography(
        intrinsics: CameraIntrinsics,
        ex: DoubleArray,
        ey: DoubleArray,
        originFloor: DoubleArray
    ): DoubleArray {
        val k = doubleArrayOf(
            intrinsics.fx, 0.0, intrinsics.cx,
            0.0, intrinsics.fy, intrinsics.cy,
            0.0, 0.0, 1.0
        )
        val basis = doubleArrayOf(
            ex[0], ey[0], originFloor[0],
            ex[1], ey[1], originFloor[1],
            ex[2], ey[2], originFloor[2]
        )
        val raw = HomographyMath.multiply3x3(k, basis)
        val scale = if (abs(raw[8]) > 1e-12) 1.0 / raw[8] else 1.0
        return DoubleArray(9) { i -> raw[i] * scale }
    }

    private fun classifyQuality(
        reprojectionErrorPx: Double,
        absNormalZ: Double,
        sampleCount: Int,
        isEstimatedIntrinsics: Boolean
    ): CalibrationQuality {
        return when {
            reprojectionErrorPx <= 1.5 && (sampleCount >= 2 || absNormalZ >= 0.55) && !isEstimatedIntrinsics ->
                CalibrationQuality.HIGH
            reprojectionErrorPx <= 3.5 && absNormalZ >= 0.30 ->
                CalibrationQuality.MEDIUM
            else ->
                CalibrationQuality.LOW
        }
    }

    private fun buildQualityWarning(
        quality: CalibrationQuality,
        sampleCount: Int,
        absNormalZ: Double,
        intrinsics: CameraIntrinsics
    ): String? {
        if (quality == CalibrationQuality.LOW) {
            return "Low calibration confidence — move the marker to a clearer spot or tap Add Sample."
        }
        if (intrinsics.isEstimated && sampleCount == 1) {
            return "Using estimated lens optics — tap Add Sample at 1–2 more floor spots for best accuracy."
        }
        if (absNormalZ < 0.35 && sampleCount == 1) {
            return "Steep camera tilt detected — adding a 2nd/3rd sample across the floor is recommended."
        }
        return null
    }

    private fun enumerateCombinations(lists: List<List<PlanarPoseCandidate>>): List<List<PlanarPoseCandidate>> {
        var acc: List<List<PlanarPoseCandidate>> = listOf(emptyList())
        for (list in lists) {
            val next = ArrayList<List<PlanarPoseCandidate>>(acc.size * list.size)
            for (prefix in acc) {
                for (item in list) {
                    next.add(prefix + item)
                }
            }
            acc = next
        }
        return acc
    }

    private fun orientNormalTowardCamera(n: DoubleArray): DoubleArray {
        return if (n[2] > 0.0) doubleArrayOf(-n[0], -n[1], -n[2]) else n
    }

    private fun dot3(a: DoubleArray, b: DoubleArray): Double = a[0] * b[0] + a[1] * b[1] + a[2] * b[2]
    private fun normalize3(v: DoubleArray): DoubleArray {
        val len = hypot(hypot(v[0], v[1]), v[2]).coerceAtLeast(1e-12)
        return doubleArrayOf(v[0] / len, v[1] / len, v[2] / len)
    }
    private fun cross3(a: DoubleArray, b: DoubleArray): DoubleArray = doubleArrayOf(
        a[1] * b[2] - a[2] * b[1],
        a[2] * b[0] - a[0] * b[2],
        a[0] * b[1] - a[1] * b[0]
    )

    companion object {
        const val MIN_CAMERA_HEIGHT_METERS = 0.15
        const val MIN_ABS_NORMAL_Z = 0.20
        const val MAX_ACCEPTABLE_REPROJECTION_ERROR_PX = 6.0
    }
}
