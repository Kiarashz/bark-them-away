package com.example.robotjcontrolerfixedcamera_as.vision

import android.content.Context
import android.graphics.Rect
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import android.util.Log
import android.util.SizeF
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.CameraInfo
import com.example.robotjcontrolerfixedcamera_as.domain.model.CameraIntrinsics
import com.example.robotjcontrolerfixedcamera_as.domain.model.IntrinsicsSource
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.tan

/**
 * Extracts upright [CameraIntrinsics] for the active CameraX lens (resolving physical ultra-wide
 * sub-cameras on logical multi-camera devices when `activeZoomRatio < 0.9f`) and rotates
 * `(fx, fy, cx, cy)` into the exact upright coordinate space produced by [CameraFrameAnalyzer].
 */
object Camera2IntrinsicsExtractor {

    private const val TAG = "Camera2Intrinsics"
    private const val ULTRA_WIDE_DEFAULT_HFOV_DEG = 100.0
    private const val WIDE_DEFAULT_HFOV_DEG = 68.0

    @OptIn(ExperimentalCamera2Interop::class)
    fun extractUprightIntrinsics(
        context: Context,
        cameraInfo: CameraInfo,
        activeZoomRatio: Float,
        rawWidthPx: Int,
        rawHeightPx: Int,
        rotationDegrees: Int
    ): CameraIntrinsics {
        val safeRawW = rawWidthPx.coerceAtLeast(16)
        val safeRawH = rawHeightPx.coerceAtLeast(16)

        return try {
            val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
                ?: return buildDefaultFovIntrinsics(safeRawW, safeRawH, rotationDegrees, activeZoomRatio)

            val logicalId = Camera2CameraInfo.from(cameraInfo).cameraId
            val logicalChars = cameraManager.getCameraCharacteristics(logicalId)
            val (selectedChars, usingPhysicalSubCamera) = selectPhysicalCharacteristicsForZoom(
                cameraManager = cameraManager,
                logicalChars = logicalChars,
                activeZoomRatio = activeZoomRatio
            )

            // 1. Primary: Factory-calibrated LENS_INTRINSIC_CALIBRATION (+ LENS_DISTORTION)
            extractFactoryCalibrated(
                characteristics = selectedChars,
                rawWidthPx = safeRawW,
                rawHeightPx = safeRawH,
                rotationDegrees = rotationDegrees,
                activeZoomRatio = activeZoomRatio,
                usingPhysicalSubCamera = usingPhysicalSubCamera
            )?.let { return it }

            // 2. Secondary: Sensor physical size + focal length geometry estimate
            extractSensorGeometryEstimate(
                characteristics = selectedChars,
                rawWidthPx = safeRawW,
                rawHeightPx = safeRawH,
                rotationDegrees = rotationDegrees,
                activeZoomRatio = activeZoomRatio,
                usingPhysicalSubCamera = usingPhysicalSubCamera
            )?.let { return it }

            // 3. Final fallback: Conservative FOV estimate
            buildDefaultFovIntrinsics(safeRawW, safeRawH, rotationDegrees, activeZoomRatio)
        } catch (t: Throwable) {
            Log.w(TAG, "Failed reading Camera2 intrinsics; falling back to FOV estimate", t)
            buildDefaultFovIntrinsics(safeRawW, safeRawH, rotationDegrees, activeZoomRatio)
        }
    }

    private fun selectPhysicalCharacteristicsForZoom(
        cameraManager: CameraManager,
        logicalChars: CameraCharacteristics,
        activeZoomRatio: Float
    ): Pair<CameraCharacteristics, Boolean> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P || activeZoomRatio >= 0.9f) {
            return logicalChars to false
        }

        val physicalIds = logicalChars.physicalCameraIds
        if (physicalIds.isEmpty()) {
            return logicalChars to false
        }

        var bestChars: CameraCharacteristics? = null
        var smallestFocalMm = Float.MAX_VALUE

        for (physId in physicalIds) {
            try {
                val chars = cameraManager.getCameraCharacteristics(physId)
                val facing = chars.get(CameraCharacteristics.LENS_FACING)
                if (facing != null && facing != CameraCharacteristics.LENS_FACING_BACK) continue
                val focals = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
                val minFocal = focals?.minOrNull() ?: continue
                if (minFocal > 0f && minFocal < smallestFocalMm) {
                    smallestFocalMm = minFocal
                    bestChars = chars
                }
            } catch (_: Throwable) {
            }
        }

        return if (bestChars != null) {
            bestChars to true
        } else {
            logicalChars to false
        }
    }

    private fun extractFactoryCalibrated(
        characteristics: CameraCharacteristics,
        rawWidthPx: Int,
        rawHeightPx: Int,
        rotationDegrees: Int,
        activeZoomRatio: Float,
        usingPhysicalSubCamera: Boolean
    ): CameraIntrinsics? {
        val calib = characteristics.get(CameraCharacteristics.LENS_INTRINSIC_CALIBRATION) ?: return null
        if (calib.size < 4 || calib[0] <= 0f || calib[1] <= 0f) return null

        val activeRect: Rect = characteristics.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
            ?: return null
        if (activeRect.width() <= 0 || activeRect.height() <= 0) return null

        // Scale from active array coordinates to raw ImageAnalysis buffer dimensions (accounting for center crop)
        val scale = max(
            rawWidthPx.toDouble() / activeRect.width().toDouble(),
            rawHeightPx.toDouble() / activeRect.height().toDouble()
        )
        val cropWInActive = rawWidthPx.toDouble() / scale
        val cropHInActive = rawHeightPx.toDouble() / scale
        val cropOffsetX = (activeRect.width().toDouble() - cropWInActive) * 0.5
        val cropOffsetY = (activeRect.height().toDouble() - cropHInActive) * 0.5

        val zoomScale = if (!usingPhysicalSubCamera && activeZoomRatio > 1.02f) {
            activeZoomRatio.toDouble()
        } else {
            1.0
        }

        val rawFx = calib[0].toDouble() * scale * zoomScale
        val rawFy = calib[1].toDouble() * scale * zoomScale
        val rawCx = (calib[2].toDouble() - cropOffsetX) * scale
        val rawCy = (calib[3].toDouble() - cropOffsetY) * scale

        // Android LENS_DISTORTION is [k1, k2, k3, p1, p2]; OpenCV expects [k1, k2, p1, p2, k3]
        val distCoeffs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val rawDist = characteristics.get(CameraCharacteristics.LENS_DISTORTION)
            if (rawDist != null && rawDist.size >= 5) {
                doubleArrayOf(
                    rawDist[0].toDouble(),
                    rawDist[1].toDouble(),
                    rawDist[3].toDouble(),
                    rawDist[4].toDouble(),
                    rawDist[2].toDouble()
                )
            } else {
                DoubleArray(0)
            }
        } else {
            DoubleArray(0)
        }

        return rotateIntrinsicsToUpright(
            rawFx = rawFx,
            rawFy = rawFy,
            rawCx = rawCx,
            rawCy = rawCy,
            distortionCoeffs = distCoeffs,
            rawWidthPx = rawWidthPx,
            rawHeightPx = rawHeightPx,
            rotationDegrees = rotationDegrees,
            source = IntrinsicsSource.FACTORY_CALIBRATED,
            activeZoomRatio = activeZoomRatio
        )
    }

    private fun extractSensorGeometryEstimate(
        characteristics: CameraCharacteristics,
        rawWidthPx: Int,
        rawHeightPx: Int,
        rotationDegrees: Int,
        activeZoomRatio: Float,
        usingPhysicalSubCamera: Boolean
    ): CameraIntrinsics? {
        val focalLengths = characteristics.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS) ?: return null
        val physicalSize: SizeF = characteristics.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE) ?: return null
        val focalMm = focalLengths.minOrNull()?.toDouble() ?: return null
        if (focalMm <= 0.0 || physicalSize.width <= 0f || physicalSize.height <= 0f) return null

        val pixelArray = characteristics.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)
        val sensorW = physicalSize.width.toDouble()
        val sensorH = physicalSize.height.toDouble()
        val zoomMultiplier = if (usingPhysicalSubCamera) 1.0 else activeZoomRatio.toDouble().coerceAtLeast(0.4)

        val baseFx = if (pixelArray != null && pixelArray.width > 0 && pixelArray.height > 0) {
            val scale = max(rawWidthPx.toDouble() / pixelArray.width, rawHeightPx.toDouble() / pixelArray.height)
            (focalMm / sensorW) * pixelArray.width * scale * zoomMultiplier
        } else {
            (focalMm / min(sensorW, sensorH)) * min(rawWidthPx, rawHeightPx).toDouble() * zoomMultiplier
        }

        return rotateIntrinsicsToUpright(
            rawFx = baseFx,
            rawFy = baseFx,
            rawCx = rawWidthPx * 0.5,
            rawCy = rawHeightPx * 0.5,
            distortionCoeffs = DoubleArray(0),
            rawWidthPx = rawWidthPx,
            rawHeightPx = rawHeightPx,
            rotationDegrees = rotationDegrees,
            source = IntrinsicsSource.SENSOR_GEOMETRY_ESTIMATE,
            activeZoomRatio = activeZoomRatio
        )
    }

    /**
     * Builds conservative pinhole intrinsics from a default horizontal FOV (`100°` at <= 0.7x ultra-wide,
     * `68°` otherwise) rotated into upright image coordinates.
     */
    fun buildDefaultFovIntrinsics(
        rawWidthPx: Int,
        rawHeightPx: Int,
        rotationDegrees: Int,
        activeZoomRatio: Float = 0.5f
    ): CameraIntrinsics {
        val safeW = rawWidthPx.coerceAtLeast(16)
        val safeH = rawHeightPx.coerceAtLeast(16)
        val fovDeg = if (activeZoomRatio <= 0.7f) ULTRA_WIDE_DEFAULT_HFOV_DEG else WIDE_DEFAULT_HFOV_DEG
        val halfRad = Math.toRadians(fovDeg * 0.5)
        val focalPx = (max(safeW, safeH) * 0.5) / tan(halfRad)
        return rotateIntrinsicsToUpright(
            rawFx = focalPx,
            rawFy = focalPx,
            rawCx = safeW * 0.5,
            rawCy = safeH * 0.5,
            distortionCoeffs = DoubleArray(0),
            rawWidthPx = safeW,
            rawHeightPx = safeH,
            rotationDegrees = rotationDegrees,
            source = IntrinsicsSource.DEFAULT_FOV_ESTIMATE,
            activeZoomRatio = activeZoomRatio
        )
    }

    /**
     * Transforms raw-sensor pinhole intrinsics into upright display coordinates using the exact
     * same pixel rotation convention as [ArUcoPoseExtractor.rotatePointToUpright].
     */
    fun rotateIntrinsicsToUpright(
        rawFx: Double,
        rawFy: Double,
        rawCx: Double,
        rawCy: Double,
        distortionCoeffs: DoubleArray,
        rawWidthPx: Int,
        rawHeightPx: Int,
        rotationDegrees: Int,
        source: IntrinsicsSource,
        activeZoomRatio: Float
    ): CameraIntrinsics {
        val normRot = ((rotationDegrees % 360) + 360) % 360
        val uprightW = if (normRot == 90 || normRot == 270) rawHeightPx else rawWidthPx
        val uprightH = if (normRot == 90 || normRot == 270) rawWidthPx else rawHeightPx

        val (fx, fy, cx, cy) = when (normRot) {
            90 -> Quad(
                rawFy,
                rawFx,
                (rawHeightPx - 1) - rawCy,
                rawCx
            )
            180 -> Quad(
                rawFx,
                rawFy,
                (rawWidthPx - 1) - rawCx,
                (rawHeightPx - 1) - rawCy
            )
            270 -> Quad(
                rawFy,
                rawFx,
                rawCy,
                (rawWidthPx - 1) - rawCx
            )
            else -> Quad(rawFx, rawFy, rawCx, rawCy)
        }

        return CameraIntrinsics(
            fx = fx.coerceAtLeast(1.0),
            fy = fy.coerceAtLeast(1.0),
            cx = cx.coerceIn(1.0, (uprightW - 1).coerceAtLeast(1).toDouble()),
            cy = cy.coerceIn(1.0, (uprightH - 1).coerceAtLeast(1).toDouble()),
            distortionCoeffs = distortionCoeffs,
            frameWidthPx = uprightW,
            frameHeightPx = uprightH,
            source = source,
            activeZoomRatio = activeZoomRatio
        )
    }

    private data class Quad(val fx: Double, val fy: Double, val cx: Double, val cy: Double)
}
