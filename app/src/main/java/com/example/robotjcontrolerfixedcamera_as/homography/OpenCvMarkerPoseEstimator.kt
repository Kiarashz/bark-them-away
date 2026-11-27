package com.example.robotjcontrolerfixedcamera_as.homography

import android.util.Log
import com.example.robotjcontrolerfixedcamera_as.domain.model.CameraIntrinsics
import com.example.robotjcontrolerfixedcamera_as.domain.model.Point2D
import java.util.concurrent.atomic.AtomicBoolean
import org.opencv.android.OpenCVLoader
import org.opencv.calib3d.Calib3d
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfDouble
import org.opencv.core.MatOfPoint2f
import org.opencv.core.MatOfPoint3f
import org.opencv.core.Point
import org.opencv.core.Point3

/**
 * Production OpenCV `Calib3d.solvePnPGeneric(SOLVEPNP_IPPE_SQUARE)` implementation of [MarkerPoseEstimator].
 * Releases every native OpenCV [Mat] inside `try-finally` blocks per Constitution Principle I.
 */
class OpenCvMarkerPoseEstimator(
    private val fallbackEstimator: MarkerPoseEstimator = PureKotlinPlanarPoseEstimator
) : MarkerPoseEstimator {

    private val initAttempted = AtomicBoolean(false)
    @Volatile
    private var openCvAvailable = false

    private fun ensureOpenCvLoaded(): Boolean {
        if (initAttempted.get()) return openCvAvailable
        synchronized(this) {
            if (initAttempted.get()) return openCvAvailable
            openCvAvailable = try {
                OpenCVLoader.initLocal()
            } catch (_: Throwable) {
                false
            }
            initAttempted.set(true)
            return openCvAvailable
        }
    }

    override fun estimateSquarePoseCandidates(
        cornersPx: List<Point2D>,
        markerSizeMeters: Double,
        intrinsics: CameraIntrinsics
    ): List<PlanarPoseCandidate> {
        if (cornersPx.size != 4 || markerSizeMeters <= 0.0) return emptyList()
        if (!ensureOpenCvLoaded()) {
            return fallbackEstimator.estimateSquarePoseCandidates(cornersPx, markerSizeMeters, intrinsics)
        }

        val half = markerSizeMeters / 2.0
        var objPts: MatOfPoint3f? = null
        var imgPts: MatOfPoint2f? = null
        var cameraMat: Mat? = null
        var distMat: MatOfDouble? = null
        var rvecGuess: Mat? = null
        var tvecGuess: Mat? = null
        var reprojMat: Mat? = null
        val rvecs = ArrayList<Mat>(2)
        val tvecs = ArrayList<Mat>(2)

        return try {
            objPts = MatOfPoint3f(
                Point3(-half, half, 0.0),
                Point3(half, half, 0.0),
                Point3(half, -half, 0.0),
                Point3(-half, -half, 0.0)
            )
            imgPts = MatOfPoint2f(
                Point(cornersPx[0].x, cornersPx[0].y),
                Point(cornersPx[1].x, cornersPx[1].y),
                Point(cornersPx[2].x, cornersPx[2].y),
                Point(cornersPx[3].x, cornersPx[3].y)
            )
            cameraMat = Mat(3, 3, CvType.CV_64FC1).apply {
                put(
                    0,
                    0,
                    intrinsics.fx, 0.0, intrinsics.cx,
                    0.0, intrinsics.fy, intrinsics.cy,
                    0.0, 0.0, 1.0
                )
            }
            distMat = if (intrinsics.distortionCoeffs.size == 5) {
                MatOfDouble(*intrinsics.distortionCoeffs)
            } else {
                MatOfDouble()
            }
            rvecGuess = Mat()
            tvecGuess = Mat()
            reprojMat = Mat()

            val solutionCount = Calib3d.solvePnPGeneric(
                objPts,
                imgPts,
                cameraMat,
                distMat,
                rvecs,
                tvecs,
                false,
                Calib3d.SOLVEPNP_IPPE_SQUARE,
                rvecGuess,
                tvecGuess,
                reprojMat
            )

            if (solutionCount <= 0 || rvecs.isEmpty() || tvecs.isEmpty()) {
                return fallbackEstimator.estimateSquarePoseCandidates(cornersPx, markerSizeMeters, intrinsics)
            }

            val objPtsPure = PureKotlinPlanarPoseEstimator.squareObjectPoints(markerSizeMeters)
            val candidates = ArrayList<PlanarPoseCandidate>(solutionCount)
            val count = minOf(solutionCount, rvecs.size, tvecs.size)

            for (i in 0 until count) {
                var rotMat: Mat? = null
                try {
                    rotMat = Mat()
                    Calib3d.Rodrigues(rvecs[i], rotMat)
                    val rotArray = DoubleArray(9)
                    rotMat.get(0, 0, rotArray)

                    val tArray = DoubleArray(3)
                    tvecs[i].get(0, 0, tArray)

                    val reprojErr = PureKotlinPlanarPoseEstimator.computeRmsReprojectionErrorPx(
                        objPts = objPtsPure,
                        imagePts = cornersPx,
                        r = rotArray,
                        t = tArray,
                        intrinsics = intrinsics
                    )
                    candidates.add(
                        PlanarPoseCandidate(
                            rotationMatrix3x3 = rotArray,
                            translationMeters = tArray,
                            reprojectionErrorPx = reprojErr
                        )
                    )
                } finally {
                    try {
                        rotMat?.release()
                    } catch (_: Throwable) {}
                }
            }

            candidates.sortedBy { it.reprojectionErrorPx }
        } catch (t: Throwable) {
            try {
                Log.w(TAG, "OpenCV solvePnPGeneric failed; falling back to pure-Kotlin estimator", t)
            } catch (_: Throwable) {}
            fallbackEstimator.estimateSquarePoseCandidates(cornersPx, markerSizeMeters, intrinsics)
        } finally {
            for (m in rvecs) {
                try { m.release() } catch (_: Throwable) {}
            }
            for (m in tvecs) {
                try { m.release() } catch (_: Throwable) {}
            }
            try { reprojMat?.release() } catch (_: Throwable) {}
            try { tvecGuess?.release() } catch (_: Throwable) {}
            try { rvecGuess?.release() } catch (_: Throwable) {}
            try { distMat?.release() } catch (_: Throwable) {}
            try { cameraMat?.release() } catch (_: Throwable) {}
            try { imgPts?.release() } catch (_: Throwable) {}
            try { objPts?.release() } catch (_: Throwable) {}
        }
    }

    companion object {
        private const val TAG = "OpenCvMarkerPoseEstimator"
    }
}
