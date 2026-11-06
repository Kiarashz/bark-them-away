package com.example.robotjcontrolerfixedcamera_as.vision

import android.graphics.Rect
import android.os.SystemClock
import android.util.Log
import com.example.robotjcontrolerfixedcamera_as.domain.model.DetectedMarker
import com.example.robotjcontrolerfixedcamera_as.domain.model.Point2D
import java.util.concurrent.atomic.AtomicBoolean
import org.opencv.android.OpenCVLoader
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.objdetect.ArucoDetector
import org.opencv.objdetect.DetectorParameters
import org.opencv.objdetect.Objdetect
import org.opencv.core.Rect as CvRect

/**
 * OpenCV ArUco marker detector supporting DICT_4X4_50 and DICT_6X6_250 with sub-pixel
 * corner refinement (CORNER_REFINE_SUBPIX) and deterministic Mat.release() cleanup
 * in try-finally blocks per Constitution Principle I and NFR-REL-02.
 */
class OpenCvArUcoDetector(
    private val primaryDictionaryId: Int = Objdetect.DICT_4X4_50,
    private val enableFallback6x6: Boolean = true,
    private val targetMarkerId: Int? = null
) : MarkerDetector {

    private val initialized = AtomicBoolean(false)
    private var primaryDetector: ArucoDetector? = null
    private var fallbackDetector: ArucoDetector? = null

    private fun ensureInitialized(): Boolean {
        if (initialized.get()) return primaryDetector != null
        synchronized(this) {
            if (initialized.get()) return primaryDetector != null
            return try {
                val loaded = OpenCVLoader.initLocal()
                if (!loaded) {
                    Log.e(TAG, "OpenCVLoader.initLocal() returned false")
                    initialized.set(true)
                    return false
                }
                val params = DetectorParameters().apply {
                    set_cornerRefinementMethod(Objdetect.CORNER_REFINE_SUBPIX)
                    set_cornerRefinementWinSize(5)
                    set_cornerRefinementMaxIterations(30)
                    set_cornerRefinementMinAccuracy(0.1)
                }
                val primaryDict = Objdetect.getPredefinedDictionary(primaryDictionaryId)
                primaryDetector = ArucoDetector(primaryDict, params)

                if (enableFallback6x6 && primaryDictionaryId != Objdetect.DICT_6X6_250) {
                    val fallbackDict = Objdetect.getPredefinedDictionary(Objdetect.DICT_6X6_250)
                    fallbackDetector = ArucoDetector(fallbackDict, params)
                }
                initialized.set(true)
                true
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to initialize OpenCV ArucoDetector", t)
                initialized.set(true)
                false
            }
        }
    }

    override fun detectMarker(
        lumaBytes: ByteArray,
        width: Int,
        height: Int,
        timestampMs: Long,
        roiPx: Rect?
    ): DetectedMarker? {
        if (width <= 0 || height <= 0 || lumaBytes.size < width * height) return null
        if (!ensureInitialized()) return null

        val startTimeMs = SystemClock.elapsedRealtime()
        var grayMat: Mat? = null
        var roiSubMat: Mat? = null

        return try {
            grayMat = Mat(height, width, CvType.CV_8UC1)
            grayMat.put(0, 0, lumaBytes, 0, width * height)

            val validRoi = roiPx?.let { r ->
                val left = r.left.coerceIn(0, width - 1)
                val top = r.top.coerceIn(0, height - 1)
                val right = r.right.coerceIn(left + 1, width)
                val bottom = r.bottom.coerceIn(top + 1, height)
                if (right - left >= MIN_ROI_DIMENSION_PX && bottom - top >= MIN_ROI_DIMENSION_PX) {
                    Rect(left, top, right, bottom)
                } else {
                    null
                }
            }

            val analysisMat: Mat
            val offsetX: Double
            val offsetY: Double

            if (validRoi != null) {
                roiSubMat = Mat(
                    grayMat,
                    CvRect(
                        validRoi.left,
                        validRoi.top,
                        validRoi.width(),
                        validRoi.height()
                    )
                )
                analysisMat = roiSubMat
                offsetX = validRoi.left.toDouble()
                offsetY = validRoi.top.toDouble()
            } else {
                analysisMat = grayMat
                offsetX = 0.0
                offsetY = 0.0
            }

            val primaryResult = primaryDetector?.let { detector ->
                runSingleDetector(
                    detector = detector,
                    inputMat = analysisMat,
                    offsetX = offsetX,
                    offsetY = offsetY,
                    frameWidthPx = width,
                    frameHeightPx = height,
                    timestampMs = timestampMs,
                    startTimeMs = startTimeMs
                )
            }

            if (primaryResult != null) {
                return primaryResult
            }

            fallbackDetector?.let { detector ->
                runSingleDetector(
                    detector = detector,
                    inputMat = analysisMat,
                    offsetX = offsetX,
                    offsetY = offsetY,
                    frameWidthPx = width,
                    frameHeightPx = height,
                    timestampMs = timestampMs,
                    startTimeMs = startTimeMs
                )
            }
        } catch (t: Throwable) {
            Log.e(TAG, "ArUco marker detection error", t)
            null
        } finally {
            try {
                roiSubMat?.release()
            } catch (_: Throwable) {}
            try {
                grayMat?.release()
            } catch (_: Throwable) {}
        }
    }

    private fun runSingleDetector(
        detector: ArucoDetector,
        inputMat: Mat,
        offsetX: Double,
        offsetY: Double,
        frameWidthPx: Int,
        frameHeightPx: Int,
        timestampMs: Long,
        startTimeMs: Long
    ): DetectedMarker? {
        val cornersList = ArrayList<Mat>()
        val idsMat = Mat()
        try {
            detector.detectMarkers(inputMat, cornersList, idsMat)
            val count = idsMat.rows()
            if (count <= 0 || cornersList.isEmpty()) {
                return null
            }

            var selectedIndex = 0
            if (targetMarkerId != null) {
                selectedIndex = -1
                for (i in 0 until count) {
                    val idVal = idsMat.get(i, 0)?.firstOrNull()?.toInt() ?: continue
                    if (idVal == targetMarkerId) {
                        selectedIndex = i
                        break
                    }
                }
                if (selectedIndex < 0) return null
            }

            val markerId = idsMat.get(selectedIndex, 0)?.firstOrNull()?.toInt() ?: return null
            val cornerMat = cornersList.getOrNull(selectedIndex) ?: return null
            if (cornerMat.cols() < 4) return null

            val cornersPx = ArrayList<Point2D>(4)
            for (c in 0 until 4) {
                val xy = cornerMat.get(0, c) ?: return null
                if (xy.size < 2) return null
                cornersPx.add(
                    Point2D(
                        x = xy[0] + offsetX,
                        y = xy[1] + offsetY
                    )
                )
            }

            val latencyMs = (SystemClock.elapsedRealtime() - startTimeMs).coerceAtLeast(1L)
            return ArUcoPoseExtractor.extractDetectedMarker(
                id = markerId,
                cornersPx = cornersPx,
                timestampMs = timestampMs,
                detectionLatencyMs = latencyMs,
                frameWidthPx = frameWidthPx,
                frameHeightPx = frameHeightPx
            )
        } finally {
            for (mat in cornersList) {
                try {
                    mat.release()
                } catch (_: Throwable) {}
            }
            try {
                idsMat.release()
            } catch (_: Throwable) {}
        }
    }

    companion object {
        private const val TAG = "OpenCvArUcoDetector"
        private const val MIN_ROI_DIMENSION_PX = 32
    }
}
