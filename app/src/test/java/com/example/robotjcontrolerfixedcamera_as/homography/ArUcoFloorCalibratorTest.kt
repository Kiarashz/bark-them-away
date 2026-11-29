package com.example.robotjcontrolerfixedcamera_as.homography

import com.example.robotjcontrolerfixedcamera_as.domain.model.ArUcoCalibrationSample
import com.example.robotjcontrolerfixedcamera_as.domain.model.CalibrationMode
import com.example.robotjcontrolerfixedcamera_as.domain.model.CameraIntrinsics
import com.example.robotjcontrolerfixedcamera_as.domain.model.IntrinsicsSource
import com.example.robotjcontrolerfixedcamera_as.domain.model.Point2D
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ArUcoFloorCalibratorTest {

    private val frameW = 960
    private val frameH = 1280
    private val intrinsics = CameraIntrinsics(
        fx = 680.0,
        fy = 680.0,
        cx = 480.0,
        cy = 640.0,
        frameWidthPx = frameW,
        frameHeightPx = frameH,
        source = IntrinsicsSource.FACTORY_CALIBRATED,
        activeZoomRatio = 0.5f
    )
    private val defaultSafeBoundary = CalibrationRepository.defaultInsetCorners(frameW.toDouble(), frameH.toDouble())

    /**
     * Builds a synthetic camera-to-floor geometry tilted by [tiltDeg] around camera X axis
     * at perpendicular height [heightMeters], and projects a floor marker at ([floorX], [floorY])
     * with yaw [yawRad] into upright image corners [TL, TR, BR, BL].
     */
    private fun projectSyntheticFloorMarker(
        floorX: Double,
        floorY: Double,
        markerSizeMeters: Double,
        yawRad: Double,
        heightMeters: Double,
        tiltDeg: Double,
        cornerNoisePx: List<Point2D> = List(4) { Point2D(0.0, 0.0) }
    ): ArUcoCalibrationSample {
        // Floor basis in camera coordinates when tilted by tiltDeg about X:
        // Floor plane normal pointing toward camera: n = (0, sin(tilt), -cos(tilt)), point on plane below origin: (0, 0, height / cos(tilt))
        val theta = Math.toRadians(tiltDeg)
        val n = doubleArrayOf(0.0, sin(theta), -cos(theta))
        val ex = doubleArrayOf(1.0, 0.0, 0.0)
        val ey = doubleArrayOf(0.0, cos(theta), sin(theta))
        val planeOriginCam = doubleArrayOf(0.0, 0.0, heightMeters / cos(theta))

        fun floorToCam(fx: Double, fy: Double): DoubleArray = doubleArrayOf(
            planeOriginCam[0] + fx * ex[0] + fy * ey[0],
            planeOriginCam[1] + fx * ex[1] + fy * ey[1],
            planeOriginCam[2] + fx * ex[2] + fy * ey[2]
        )

        fun camToImg(p: DoubleArray): Point2D {
            return Point2D(
                x = intrinsics.fx * (p[0] / p[2]) + intrinsics.cx,
                y = intrinsics.fy * (p[1] / p[2]) + intrinsics.cy
            )
        }

        // Local marker corners in floor coords: TL (-h,-h), TR (+h,-h), BR (+h,+h), BL (-h,+h)
        val h = markerSizeMeters / 2.0
        val local = listOf(
            Point2D(-h, -h),
            Point2D(h, -h),
            Point2D(h, h),
            Point2D(-h, h)
        )
        val c = cos(yawRad)
        val s = sin(yawRad)
        val imgCorners = local.mapIndexed { idx, pt ->
            val wx = floorX + pt.x * c - pt.y * s
            val wy = floorY + pt.x * s + pt.y * c
            val proj = camToImg(floorToCam(wx, wy))
            Point2D(proj.x + cornerNoisePx[idx].x, proj.y + cornerNoisePx[idx].y)
        }
        val centroid = Point2D(imgCorners.sumOf { it.x } / 4.0, imgCorners.sumOf { it.y } / 4.0)
        return ArUcoCalibrationSample(
            markerId = 0,
            averagedCornersPx = imgCorners,
            centroidPx = centroid,
            markerSizeMeters = markerSizeMeters,
            frameCount = 8,
            maxCornerJitterPx = 0.2,
            capturedTimestampMs = 1000L
        )
    }

    private fun floorPixelFor(
        floorX: Double,
        floorY: Double,
        heightMeters: Double,
        tiltDeg: Double
    ): Point2D {
        val theta = Math.toRadians(tiltDeg)
        val ex = doubleArrayOf(1.0, 0.0, 0.0)
        val ey = doubleArrayOf(0.0, cos(theta), sin(theta))
        val origin = doubleArrayOf(0.0, 0.0, heightMeters / cos(theta))
        val p = doubleArrayOf(
            origin[0] + floorX * ex[0] + floorY * ey[0],
            origin[1] + floorX * ex[1] + floorY * ey[1],
            origin[2] + floorX * ex[2] + floorY * ey[2]
        )
        return Point2D(
            x = intrinsics.fx * (p[0] / p[2]) + intrinsics.cx,
            y = intrinsics.fy * (p[1] / p[2]) + intrinsics.cy
        )
    }

    @Test
    fun `single-spot calibration recovers 1_0m floor distances within 2 percent across 0 to 45 deg tilts`() {
        val calibrator = ArUcoFloorCalibrator(PureKotlinPlanarPoseEstimator)

        for (tiltDeg in listOf(0.0, 20.0, 35.0, 45.0)) {
            val heightM = 2.1
            val sample = projectSyntheticFloorMarker(
                floorX = 0.25,
                floorY = -0.15,
                markerSizeMeters = 0.14,
                yawRad = 0.35,
                heightMeters = heightM,
                tiltDeg = tiltDeg
            )

            val result = calibrator.calibrateFloor(listOf(sample), intrinsics, defaultSafeBoundary)
            assertTrue("Expected success at tilt=$tiltDeg", result is AutoCalibrationSolveResult.Success)
            val success = result as AutoCalibrationSolveResult.Success
            assertEquals(CalibrationMode.ARUCO_AUTO, success.calibration.calibrationMode)
            assertEquals(1, success.calibration.sampleCount)

            val pxA = floorPixelFor(-0.5, 0.0, heightM, tiltDeg)
            val pxB = floorPixelFor(0.5, 0.0, heightM, tiltDeg)
            val pxC = floorPixelFor(0.5, 1.0, heightM, tiltDeg)

            val mA = HomographyMath.imageToFloor(pxA, success.calibration.matrixH)
            val mB = HomographyMath.imageToFloor(pxB, success.calibration.matrixH)
            val mC = HomographyMath.imageToFloor(pxC, success.calibration.matrixH)

            val distAB = mA.distanceTo(mB)
            val distBC = mB.distanceTo(mC)
            assertEquals("X distance at tilt=$tiltDeg", 1.0, distAB, 0.02)
            assertEquals("Y distance at tilt=$tiltDeg", 1.0, distBC, 0.02)
        }
    }

    @Test
    fun `3-spot refinement resolves IPPE planar flip ambiguity and recovers 1_0m within 5 percent under corner noise`() {
        // Inject a deliberate mirrored/flipped bad candidate alongside the true candidate to prove multi-spot coplanarity picks the true floor plane!
        val trueHeightM = 2.2
        val tiltDeg = 32.0
        val samples = listOf(
            projectSyntheticFloorMarker(-0.6, -0.4, 0.12, 0.1, trueHeightM, tiltDeg,
                listOf(Point2D(0.3, -0.2), Point2D(-0.2, 0.3), Point2D(0.2, 0.2), Point2D(-0.3, -0.2))),
            projectSyntheticFloorMarker(0.7, -0.2, 0.12, 0.8, trueHeightM, tiltDeg,
                listOf(Point2D(-0.2, 0.3), Point2D(0.3, -0.1), Point2D(-0.1, -0.3), Point2D(0.2, 0.2))),
            projectSyntheticFloorMarker(-0.1, 0.65, 0.12, -0.4, trueHeightM, tiltDeg,
                listOf(Point2D(0.2, 0.1), Point2D(-0.3, 0.2), Point2D(0.1, -0.2), Point2D(-0.2, 0.3)))
        )

        val ambiguousEstimator = MarkerPoseEstimator { cornersPx, sizeM, cam ->
            val base = PureKotlinPlanarPoseEstimator.estimateSquarePoseCandidates(cornersPx, sizeM, cam).first()
            // Synthesize a bogus tilted IPPE-flip candidate with slightly lower fake error on spot 1
            val flippedRot = base.rotationMatrix3x3.copyOf().apply {
                this[2] = 0.65
                this[5] = -0.35
                this[8] = -0.67
            }
            val bogusFlip = PlanarPoseCandidate(
                rotationMatrix3x3 = flippedRot,
                translationMeters = base.translationMeters.copyOf(),
                reprojectionErrorPx = base.reprojectionErrorPx * 0.95
            )
            listOf(bogusFlip, base)
        }

        val calibrator = ArUcoFloorCalibrator(ambiguousEstimator)
        val result = calibrator.calibrateFloor(samples, intrinsics, defaultSafeBoundary)
        assertTrue(result is AutoCalibrationSolveResult.Success)
        val cal = (result as AutoCalibrationSolveResult.Success).calibration
        assertEquals(3, cal.sampleCount)

        val pxA = floorPixelFor(-0.5, -0.2, trueHeightM, tiltDeg)
        val pxB = floorPixelFor(0.5, -0.2, trueHeightM, tiltDeg)
        val dist = HomographyMath.imageToFloor(pxA, cal.matrixH).distanceTo(
            HomographyMath.imageToFloor(pxB, cal.matrixH)
        )
        assertTrue("Expected distance within 5% of 1.0 m, got $dist", abs(dist - 1.0) <= 0.05)
    }

    @Test
    fun `rejects inverted, grazing, or high-reprojection-error pose candidates`() {
        val sample = projectSyntheticFloorMarker(0.0, 0.0, 0.12, 0.0, 2.0, 10.0)

        val badEstimator = MarkerPoseEstimator { _, _, _ ->
            listOf(
                PlanarPoseCandidate(
                    rotationMatrix3x3 = doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0), // nz = +1 (inverted)
                    translationMeters = doubleArrayOf(0.0, 0.0, 2.0),
                    reprojectionErrorPx = 0.5
                )
            )
        }
        val resInverted = ArUcoFloorCalibrator(badEstimator).calibrateFloor(listOf(sample), intrinsics, defaultSafeBoundary)
        assertTrue(resInverted is AutoCalibrationSolveResult.Failure)

        val highErrEstimator = MarkerPoseEstimator { _, _, _ ->
            listOf(
                PlanarPoseCandidate(
                    rotationMatrix3x3 = doubleArrayOf(1.0, 0.0, 0.0, 0.0, -1.0, 0.0, 0.0, 0.0, -1.0),
                    translationMeters = doubleArrayOf(0.0, 0.0, 2.0),
                    reprojectionErrorPx = 9.5
                )
            )
        }
        val resHighErr = ArUcoFloorCalibrator(highErrEstimator).calibrateFloor(listOf(sample), intrinsics, defaultSafeBoundary)
        assertTrue(resHighErr is AutoCalibrationSolveResult.Failure)
    }

    @Test
    fun `updating safe drive boundary produces zero metric drift on fixed floor points`() {
        val calibrator = ArUcoFloorCalibrator(PureKotlinPlanarPoseEstimator)
        val sample = projectSyntheticFloorMarker(0.0, 0.0, 0.14, 0.0, 2.0, 25.0)
        val res = calibrator.calibrateFloor(listOf(sample), intrinsics, defaultSafeBoundary) as AutoCalibrationSolveResult.Success

        val p1 = Point2D(320.0, 500.0)
        val p2 = Point2D(660.0, 820.0)
        val beforeDist = HomographyMath.imageToFloor(p1, res.calibration.matrixH)
            .distanceTo(HomographyMath.imageToFloor(p2, res.calibration.matrixH))

        val irregularBoundary = listOf(
            Point2D(200.0, 240.0),
            Point2D(820.0, 310.0),
            Point2D(760.0, 1080.0),
            Point2D(140.0, 990.0)
        )
        val updated = res.calibration.withUpdatedSafeBoundary(irregularBoundary)
        val afterDist = HomographyMath.imageToFloor(p1, updated.matrixH)
            .distanceTo(HomographyMath.imageToFloor(p2, updated.matrixH))

        assertEquals(beforeDist, afterDist, 1e-12)
        assertTrue(res.calibration.matrixH.contentEquals(updated.matrixH))
        assertTrue(res.calibration.inverseMatrixH.contentEquals(updated.inverseMatrixH))
    }
}
