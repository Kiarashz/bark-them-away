package com.example.robotjcontrolerfixedcamera_as.domain.model

import kotlin.math.max

/**
 * Identifies how the active [HomographyCalibration] was produced.
 */
enum class CalibrationMode {
    ARUCO_AUTO,
    UNCALIBRATED_DEFAULT,
    LEGACY_RECTANGLE
}

/**
 * Origin of camera optical parameters used for ArUco planar pose estimation.
 */
enum class IntrinsicsSource {
    FACTORY_CALIBRATED,
    SENSOR_GEOMETRY_ESTIMATE,
    DEFAULT_FOV_ESTIMATE
}

/**
 * Human-readable confidence tier for a solved automatic floor calibration.
 */
enum class CalibrationQuality {
    HIGH,
    MEDIUM,
    LOW
}

/**
 * Upright camera pinhole intrinsics aligned with [com.example.robotjcontrolerfixedcamera_as.vision.CameraFrameAnalyzer]'s
 * upright image output dimensions.
 */
data class CameraIntrinsics(
    val fx: Double,
    val fy: Double,
    val cx: Double,
    val cy: Double,
    val distortionCoeffs: DoubleArray = DoubleArray(0),
    val frameWidthPx: Int,
    val frameHeightPx: Int,
    val source: IntrinsicsSource = IntrinsicsSource.DEFAULT_FOV_ESTIMATE,
    val activeZoomRatio: Float = 0.5f
) {
    init {
        require(fx > 0.0 && fx.isFinite()) { "fx must be > 0.0, got $fx" }
        require(fy > 0.0 && fy.isFinite()) { "fy must be > 0.0, got $fy" }
        require(frameWidthPx > 0) { "frameWidthPx must be > 0, got $frameWidthPx" }
        require(frameHeightPx > 0) { "frameHeightPx must be > 0, got $frameHeightPx" }
        require(cx > 0.0 && cx < frameWidthPx.toDouble()) {
            "cx must be in (0, $frameWidthPx), got $cx"
        }
        require(cy > 0.0 && cy < frameHeightPx.toDouble()) {
            "cy must be in (0, $frameHeightPx), got $cy"
        }
        require(distortionCoeffs.isEmpty() || distortionCoeffs.size == 5) {
            "distortionCoeffs must have 0 or 5 elements, got ${distortionCoeffs.size}"
        }
    }

    val isEstimated: Boolean
        get() = source != IntrinsicsSource.FACTORY_CALIBRATED

    fun scaledToFrame(newWidthPx: Int, newHeightPx: Int): CameraIntrinsics {
        if (newWidthPx <= 0 || newHeightPx <= 0) return this
        if (newWidthPx == frameWidthPx && newHeightPx == frameHeightPx) return this
        val scaleX = newWidthPx.toDouble() / frameWidthPx.toDouble()
        val scaleY = newHeightPx.toDouble() / frameHeightPx.toDouble()
        return copy(
            fx = fx * scaleX,
            fy = fy * scaleY,
            cx = (cx * scaleX).coerceIn(1.0, (newWidthPx - 1).coerceAtLeast(1).toDouble()),
            cy = (cy * scaleY).coerceIn(1.0, (newHeightPx - 1).coerceAtLeast(1).toDouble()),
            frameWidthPx = newWidthPx,
            frameHeightPx = newHeightPx
        )
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CameraIntrinsics) return false
        return fx == other.fx &&
            fy == other.fy &&
            cx == other.cx &&
            cy == other.cy &&
            distortionCoeffs.contentEquals(other.distortionCoeffs) &&
            frameWidthPx == other.frameWidthPx &&
            frameHeightPx == other.frameHeightPx &&
            source == other.source &&
            activeZoomRatio == other.activeZoomRatio
    }

    override fun hashCode(): Int {
        var result = fx.hashCode()
        result = 31 * result + fy.hashCode()
        result = 31 * result + cx.hashCode()
        result = 31 * result + cy.hashCode()
        result = 31 * result + distortionCoeffs.contentHashCode()
        result = 31 * result + frameWidthPx
        result = 31 * result + frameHeightPx
        result = 31 * result + source.hashCode()
        result = 31 * result + activeZoomRatio.hashCode()
        return result
    }
}

/**
 * Verified stationary observation of a printed square ArUco marker captured during floor calibration.
 */
data class ArUcoCalibrationSample(
    val markerId: Int,
    val averagedCornersPx: List<Point2D>,
    val centroidPx: Point2D,
    val markerSizeMeters: Double,
    val frameCount: Int,
    val maxCornerJitterPx: Double,
    val capturedTimestampMs: Long
) {
    init {
        require(markerId >= 0) { "markerId must be >= 0, got $markerId" }
        require(averagedCornersPx.size == 4) {
            "Expected 4 averaged corners, got ${averagedCornersPx.size}"
        }
        require(markerSizeMeters in MIN_MARKER_SIZE_METERS..MAX_MARKER_SIZE_METERS) {
            "markerSizeMeters must be in $MIN_MARKER_SIZE_METERS..$MAX_MARKER_SIZE_METERS, got $markerSizeMeters"
        }
        require(frameCount >= 1) { "frameCount must be >= 1, got $frameCount" }
        require(maxCornerJitterPx in 0.0..MAX_CORNER_JITTER_PX) {
            "maxCornerJitterPx must be in 0.0..$MAX_CORNER_JITTER_PX, got $maxCornerJitterPx"
        }
        val minX = averagedCornersPx.minOf { it.x }
        val maxX = averagedCornersPx.maxOf { it.x }
        val minY = averagedCornersPx.minOf { it.y }
        val maxY = averagedCornersPx.maxOf { it.y }
        val span = max(maxX - minX, maxY - minY)
        require(span >= MIN_MARKER_SPAN_PX) {
            "Marker span must be >= $MIN_MARKER_SPAN_PX px, got $span"
        }
    }

    companion object {
        const val MIN_MARKER_SIZE_METERS = 0.02
        const val MAX_MARKER_SIZE_METERS = 1.00
        const val MAX_CORNER_JITTER_PX = 4.0
        const val MIN_MARKER_SPAN_PX = 20.0
    }
}

/**
 * Transient state active while the operator is in full-screen ArUco floor calibration mode.
 */
data class AutoCalibrationSessionState(
    val markerSizeInputText: String = "10.0",
    val parsedMarkerSizeCm: Double? = HomographyCalibration.DEFAULT_MARKER_SIZE_CM,
    val markerSizeError: String? = null,
    val isCapturingBurst: Boolean = false,
    val captureProgressFrames: Int = 0,
    val captureTargetFrames: Int = DEFAULT_CAPTURE_TARGET_FRAMES,
    val samples: List<ArUcoCalibrationSample> = emptyList(),
    val candidateCalibration: HomographyCalibration? = null,
    val isMarkerCurrentlyVisible: Boolean = false,
    val intrinsicsWarning: String? = null,
    val statusMessage: String = DEFAULT_STATUS_MESSAGE,
    val isErrorStatus: Boolean = false
) {
    companion object {
        const val DEFAULT_CAPTURE_TARGET_FRAMES = 8
        const val MAX_SAMPLES = 3
        const val DEFAULT_STATUS_MESSAGE =
            "Place the ArUco marker flat on the floor, confirm size (cm), and tap Auto-Calibrate."
    }
}
