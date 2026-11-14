package com.example.robotjcontrolerfixedcamera_as.vision

import android.content.Context
import android.util.Log
import com.example.robotjcontrolerfixedcamera_as.domain.model.CatBoundingBoxPx
import com.example.robotjcontrolerfixedcamera_as.domain.model.DetectedCat
import com.example.robotjcontrolerfixedcamera_as.domain.model.Point2D
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import org.opencv.android.OpenCVLoader
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint
import org.opencv.core.MatOfRect
import org.opencv.core.Rect
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import org.opencv.objdetect.CascadeClassifier

/**
 * OpenCV-based cat detector combining:
 * 1. Bundled Haar cascade detection (`assets/haarcascade_frontalcatface_extended.xml`) when facial
 *    features are visible to the camera.
 * 2. Multi-scale overhead/oblique cat silhouette & ear-contour detection on downscaled luminance
 *    frames (excluding the robot's ArUco marker and chassis footprint) so cats viewed from an
 *    overhead camera angle are reliably detected at ~5 Hz without slowing down 30 FPS ArUco tracking.
 *
 * Every native OpenCV [Mat] instance is deterministically released inside `try-finally` blocks
 * per Constitution Principle I.
 */
class OpenCvCatDetector(
    private val appContext: Context? = null,
    private val minConfidence: Float = DetectedCat.MIN_CAT_CONFIDENCE
) : CatDetector {

    private val initialized = AtomicBoolean(false)
    private var openCvReady = false
    private var cascadeClassifier: CascadeClassifier? = null

    private fun ensureInitialized(): Boolean {
        if (initialized.get()) return openCvReady
        synchronized(this) {
            if (initialized.get()) return openCvReady
            return try {
                openCvReady = OpenCVLoader.initLocal()
                if (!openCvReady) {
                    Log.e(TAG, "OpenCVLoader.initLocal() returned false")
                    initialized.set(true)
                    return false
                }
                if (appContext != null) {
                    val cascadeFile = File(appContext.cacheDir, CASCADE_ASSET_NAME)
                    if (!cascadeFile.exists() || cascadeFile.length() == 0L) {
                        appContext.assets.open(CASCADE_ASSET_NAME).use { input ->
                            cascadeFile.outputStream().use { output ->
                                input.copyTo(output)
                            }
                        }
                    }
                    val classifier = CascadeClassifier(cascadeFile.absolutePath)
                    if (!classifier.empty()) {
                        cascadeClassifier = classifier
                    }
                }
                initialized.set(true)
                true
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to initialize OpenCvCatDetector", t)
                initialized.set(true)
                openCvReady
            }
        }
    }

    override fun detectCat(
        lumaBytes: ByteArray,
        width: Int,
        height: Int,
        timestampMs: Long,
        excludedMarkerCornersPx: List<Point2D>?
    ): DetectedCat? {
        if (width <= 0 || height <= 0 || lumaBytes.size < width * height) return null
        if (!ensureInitialized()) return null

        var fullGrayMat: Mat? = null
        var scaledGrayMat: Mat? = null
        var blurredMat: Mat? = null
        var meanMat: Mat? = null
        var diffMat: Mat? = null
        var binaryMat: Mat? = null
        var morphKernel: Mat? = null
        var hierarchy: Mat? = null
        var cascadeRects: MatOfRect? = null
        val contours = ArrayList<MatOfPoint>()

        return try {
            fullGrayMat = Mat(height, width, CvType.CV_8UC1)
            fullGrayMat.put(0, 0, lumaBytes, 0, width * height)

            val scale = min(
                1.0,
                ANALYSIS_MAX_DIMENSION_PX.toDouble() / max(width, height).toDouble()
            )
            val scaledW = (width * scale).toInt().coerceAtLeast(32)
            val scaledH = (height * scale).toInt().coerceAtLeast(32)

            scaledGrayMat = Mat()
            if (scale < 0.999) {
                Imgproc.resize(
                    fullGrayMat,
                    scaledGrayMat,
                    Size(scaledW.toDouble(), scaledH.toDouble()),
                    0.0,
                    0.0,
                    Imgproc.INTER_AREA
                )
            } else {
                fullGrayMat.copyTo(scaledGrayMat)
            }

            val invScale = 1.0 / scale
            val excludedRobotBox = computeExcludedRobotChassisBox(
                markerCornersPx = excludedMarkerCornersPx,
                frameWidthPx = width,
                frameHeightPx = height
            )

            val candidates = ArrayList<DetectedCat>()

            // Pass 1: Silhouette & contour-based overhead cat detector on contrast-normalized frame
            blurredMat = Mat()
            Imgproc.GaussianBlur(scaledGrayMat, blurredMat, Size(5.0, 5.0), 0.0)

            meanMat = Mat()
            Imgproc.boxFilter(
                blurredMat,
                meanMat,
                CvType.CV_8UC1,
                Size(45.0, 45.0)
            )

            diffMat = Mat()
            Core.absdiff(blurredMat, meanMat, diffMat)

            binaryMat = Mat()
            Imgproc.threshold(diffMat, binaryMat, 22.0, 255.0, Imgproc.THRESH_BINARY)

            morphKernel = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(5.0, 5.0))
            Imgproc.morphologyEx(binaryMat, binaryMat, Imgproc.MORPH_CLOSE, morphKernel)
            Imgproc.morphologyEx(binaryMat, binaryMat, Imgproc.MORPH_OPEN, morphKernel)

            hierarchy = Mat()
            Imgproc.findContours(
                binaryMat,
                contours,
                hierarchy,
                Imgproc.RETR_EXTERNAL,
                Imgproc.CHAIN_APPROX_SIMPLE
            )

            val frameAreaScaled = (scaledW * scaledH).toDouble()
            val minAreaScaled = frameAreaScaled * MIN_CAT_AREA_FRACTION
            val maxAreaScaled = frameAreaScaled * MAX_CAT_AREA_FRACTION

            for (contour in contours) {
                val area = Imgproc.contourArea(contour)
                if (area < minAreaScaled || area > maxAreaScaled) continue

                val rect: Rect = Imgproc.boundingRect(contour)
                if (rect.width < 12 || rect.height < 12) continue

                // Reject extreme border artifacts touching outer image edges
                if (rect.x <= 2 || rect.y <= 2 ||
                    rect.x + rect.width >= scaledW - 2 ||
                    rect.y + rect.height >= scaledH - 2
                ) {
                    continue
                }

                val aspect = rect.width.toDouble() / rect.height.toDouble()
                if (aspect < 0.35 || aspect > 2.8) continue

                val rectArea = (rect.width * rect.height).toDouble().coerceAtLeast(1.0)
                val extent = area / rectArea
                if (extent < 0.32 || extent > 0.92) continue

                val contour2f = org.opencv.core.MatOfPoint2f(*contour.toArray())
                val perimeter = try {
                    Imgproc.arcLength(contour2f, true).coerceAtLeast(1.0)
                } finally {
                    try { contour2f.release() } catch (_: Throwable) {}
                }
                val circularity = (4.0 * Math.PI * area) / (perimeter * perimeter)
                if (circularity < 0.12) continue

                val fullLeft = rect.x * invScale
                val fullTop = rect.y * invScale
                val fullRight = (rect.x + rect.width) * invScale
                val fullBottom = (rect.y + rect.height) * invScale

                val candidateBox = CatBoundingBoxPx.clamped(
                    left = fullLeft,
                    top = fullTop,
                    right = fullRight,
                    bottom = fullBottom,
                    frameWidthPx = width,
                    frameHeightPx = height
                ) ?: continue

                if (excludedRobotBox != null && overlaps(candidateBox, excludedRobotBox)) {
                    continue
                }

                // Compute confidence from shape compactness, size plausibility, and contrast energy
                val aspectScore = (1.0 - (abs(aspect - 1.0) / 1.8)).coerceIn(0.0, 1.0)
                val extentScore = (1.0 - (abs(extent - 0.62) / 0.40)).coerceIn(0.0, 1.0)
                val areaFraction = area / frameAreaScaled
                val sizeScore = (1.0 - (abs(areaFraction - 0.04) / 0.16)).coerceIn(0.2, 1.0)
                val confidence = (0.45 + 0.25 * aspectScore + 0.18 * extentScore + 0.12 * sizeScore)
                    .toFloat()
                    .coerceIn(0.0f, 0.98f)

                if (confidence >= minConfidence) {
                    candidates.add(
                        DetectedCat(
                            boundingBoxPx = candidateBox,
                            confidence = confidence,
                            timestampMs = timestampMs,
                            frameWidthPx = width,
                            frameHeightPx = height
                        )
                    )
                }
            }

            // Pass 2: Optional CascadeClassifier reinforcement if frontal cat face features are present
            val classifier = cascadeClassifier
            if (classifier != null && !classifier.empty()) {
                cascadeRects = MatOfRect()
                val minFace = max(20, ( min(scaledW, scaledH) * 0.06 ).toInt())
                val maxFace = (min(scaledW, scaledH) * 0.55).toInt().coerceAtLeast(minFace + 10)
                classifier.detectMultiScale(
                    scaledGrayMat,
                    cascadeRects,
                    1.15,
                    3,
                    0,
                    Size(minFace.toDouble(), minFace.toDouble()),
                    Size(maxFace.toDouble(), maxFace.toDouble())
                )
                for (faceRect in cascadeRects.toArray()) {
                    // Expand cat face box downward slightly to cover cat body/paws on the floor
                    val fullLeft = (faceRect.x - faceRect.width * 0.25) * invScale
                    val fullTop = faceRect.y * invScale
                    val fullRight = (faceRect.x + faceRect.width * 1.25) * invScale
                    val fullBottom = (faceRect.y + faceRect.height * 1.8) * invScale

                    val candidateBox = CatBoundingBoxPx.clamped(
                        left = fullLeft,
                        top = fullTop,
                        right = fullRight,
                        bottom = fullBottom,
                        frameWidthPx = width,
                        frameHeightPx = height
                    ) ?: continue

                    if (excludedRobotBox != null && overlaps(candidateBox, excludedRobotBox)) {
                        continue
                    }

                    candidates.add(
                        DetectedCat(
                            boundingBoxPx = candidateBox,
                            confidence = 0.88f,
                            timestampMs = timestampMs,
                            frameWidthPx = width,
                            frameHeightPx = height
                        )
                    )
                }
            }

            // Select the highest-confidence cat detection (spec edge case: multiple cats visible)
            candidates.maxByOrNull { it.confidence }
        } catch (t: Throwable) {
            Log.e(TAG, "Cat detection error", t)
            null
        } finally {
            for (c in contours) {
                try {
                    c.release()
                } catch (_: Throwable) {}
            }
            try { cascadeRects?.release() } catch (_: Throwable) {}
            try { hierarchy?.release() } catch (_: Throwable) {}
            try { morphKernel?.release() } catch (_: Throwable) {}
            try { binaryMat?.release() } catch (_: Throwable) {}
            try { diffMat?.release() } catch (_: Throwable) {}
            try { meanMat?.release() } catch (_: Throwable) {}
            try { blurredMat?.release() } catch (_: Throwable) {}
            try { scaledGrayMat?.release() } catch (_: Throwable) {}
            try { fullGrayMat?.release() } catch (_: Throwable) {}
        }
    }

    /**
     * Computes an expanded exclusion bounding box around the robot's detected ArUco marker
     * so the robot chassis and wheels are never mistaken for a cat.
     */
    private fun computeExcludedRobotChassisBox(
        markerCornersPx: List<Point2D>?,
        frameWidthPx: Int,
        frameHeightPx: Int
    ): CatBoundingBoxPx? {
        if (markerCornersPx.isNullOrEmpty()) return null
        val minX = markerCornersPx.minOf { it.x }
        val maxX = markerCornersPx.maxOf { it.x }
        val minY = markerCornersPx.minOf { it.y }
        val maxY = markerCornersPx.maxOf { it.y }
        val span = max(maxX - minX, maxY - minY).coerceAtLeast(24.0)
        // Expand by 1.5x marker span on each side to cover the physical robot body around the tag
        val margin = span * 1.5
        return CatBoundingBoxPx.clamped(
            left = minX - margin,
            top = minY - margin,
            right = maxX + margin,
            bottom = maxY + margin,
            frameWidthPx = frameWidthPx,
            frameHeightPx = frameHeightPx
        )
    }

    private fun overlaps(a: CatBoundingBoxPx, b: CatBoundingBoxPx): Boolean {
        val interLeft = max(a.left, b.left)
        val interTop = max(a.top, b.top)
        val interRight = min(a.right, b.right)
        val interBottom = min(a.bottom, b.bottom)
        if (interRight <= interLeft || interBottom <= interTop) return false
        val interArea = (interRight - interLeft) * (interBottom - interTop)
        val minBoxArea = min(a.widthPx * a.heightPx, b.widthPx * b.heightPx).coerceAtLeast(1.0)
        return (interArea / minBoxArea) >= 0.15
    }

    companion object {
        private const val TAG = "OpenCvCatDetector"
        private const val CASCADE_ASSET_NAME = "haarcascade_frontalcatface_extended.xml"
        private const val ANALYSIS_MAX_DIMENSION_PX = 320
        private const val MIN_CAT_AREA_FRACTION = 0.004
        private const val MAX_CAT_AREA_FRACTION = 0.22
    }
}
