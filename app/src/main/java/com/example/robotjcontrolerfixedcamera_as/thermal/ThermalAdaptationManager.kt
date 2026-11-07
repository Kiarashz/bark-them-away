package com.example.robotjcontrolerfixedcamera_as.thermal

import android.content.Context
import android.graphics.Rect
import android.os.Build
import android.os.PowerManager
import com.example.robotjcontrolerfixedcamera_as.domain.model.Point2D
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Pure-Kotlin rectangular region of interest (ROI) bounds in image pixel coordinates.
 * Provides [toAndroidRect] for CameraX / OpenCV interop while remaining directly testable
 * on standard JVM unit tests without mocked Android Rect fields.
 */
data class RoiBounds(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)

    fun toAndroidRect(): Rect = Rect(left, top, right, bottom)
}

/**
 * Adaptive vision capture & processing policy computed from Android [PowerManager] thermal status.
 */
data class ThermalAdaptationPolicy(
    val thermalStatusLevel: Int = PowerManager.THERMAL_STATUS_NONE,
    val isThrottled: Boolean = false,
    val targetCaptureWidthPx: Int = DEFAULT_CAPTURE_WIDTH_PX,
    val targetCaptureHeightPx: Int = DEFAULT_CAPTURE_HEIGHT_PX,
    val minFrameIntervalMs: Long = UNTHROTTLED_FRAME_INTERVAL_MS,
    val detectionRoiBounds: RoiBounds? = null
) {
    companion object {
        const val DEFAULT_CAPTURE_WIDTH_PX = 1280
        const val DEFAULT_CAPTURE_HEIGHT_PX = 960
        const val THROTTLED_CAPTURE_WIDTH_PX = 960
        const val THROTTLED_CAPTURE_HEIGHT_PX = 720
        const val UNTHROTTLED_FRAME_INTERVAL_MS = 0L
        const val THROTTLED_15FPS_INTERVAL_MS = 66L
    }
}

/**
 * Monitors Android [PowerManager.OnThermalStatusChangedListener] (API 29+), manages lifecycle-bound
 * CPU partial wake locks, and computes adaptive vision pipeline policies per Constitution Principle V
 * and FR-022 / FR-023:
 *
 * - Normal / Light / Moderate thermal status (`< THERMAL_STATUS_SEVERE`):
 *   - Full `1280x960` (4:3) capture resolution
 *   - Unthrottled frame rate (`minFrameIntervalMs = 0L`, ~30 FPS)
 *   - Full-frame ArUco detection (`detectionRoiBounds = null`)
 * - Severe / Critical / Emergency / Shutdown thermal status (`>= THERMAL_STATUS_SEVERE`):
 *   - Downscales target capture resolution to `960x720` (4:3 720p-class)
 *   - Throttles analysis cadence to 15 FPS (`minFrameIntervalMs = 66L`)
 *   - Crops ArUco detection to a bounded ROI (`±roiRadiusPx`) around the last known marker centroid
 *     when available, automatically reverting to full-frame search (`null`) if the marker is lost.
 */
class ThermalAdaptationManager(
    private val roiRadiusPx: Int = DEFAULT_ROI_RADIUS_PX,
    private val onThermalStatusChangedCallback: (Int) -> Unit = {}
) {
    private val _thermalStatusLevel = MutableStateFlow(PowerManager.THERMAL_STATUS_NONE)
    val thermalStatusLevel: StateFlow<Int> = _thermalStatusLevel.asStateFlow()

    private var thermalListener: PowerManager.OnThermalStatusChangedListener? = null
    private var partialWakeLock: PowerManager.WakeLock? = null

    /**
     * Evaluates the thermal adaptation policy for a given [thermalStatus] and optional
     * [lastKnownMarkerCentroidPx] within a frame of dimensions [frameWidthPx] x [frameHeightPx].
     */
    fun onThermalStatusChanged(
        thermalStatus: Int,
        lastKnownMarkerCentroidPx: Point2D?,
        frameWidthPx: Int,
        frameHeightPx: Int
    ): ThermalAdaptationPolicy {
        _thermalStatusLevel.value = thermalStatus
        val isSevereOrHigher = thermalStatus >= PowerManager.THERMAL_STATUS_SEVERE

        if (!isSevereOrHigher) {
            return ThermalAdaptationPolicy(
                thermalStatusLevel = thermalStatus,
                isThrottled = false,
                targetCaptureWidthPx = ThermalAdaptationPolicy.DEFAULT_CAPTURE_WIDTH_PX,
                targetCaptureHeightPx = ThermalAdaptationPolicy.DEFAULT_CAPTURE_HEIGHT_PX,
                minFrameIntervalMs = ThermalAdaptationPolicy.UNTHROTTLED_FRAME_INTERVAL_MS,
                detectionRoiBounds = null
            )
        }

        val roiBounds = if (lastKnownMarkerCentroidPx != null && frameWidthPx > 0 && frameHeightPx > 0) {
            val cx = lastKnownMarkerCentroidPx.x.roundToInt()
            val cy = lastKnownMarkerCentroidPx.y.roundToInt()
            val left = (cx - roiRadiusPx).coerceIn(0, frameWidthPx)
            val top = (cy - roiRadiusPx).coerceIn(0, frameHeightPx)
            val right = (cx + roiRadiusPx).coerceIn(0, frameWidthPx)
            val bottom = (cy + roiRadiusPx).coerceIn(0, frameHeightPx)
            if (right - left >= MIN_ROI_DIMENSION_PX && bottom - top >= MIN_ROI_DIMENSION_PX) {
                RoiBounds(left = left, top = top, right = right, bottom = bottom)
            } else {
                null
            }
        } else {
            null
        }

        return ThermalAdaptationPolicy(
            thermalStatusLevel = thermalStatus,
            isThrottled = true,
            targetCaptureWidthPx = ThermalAdaptationPolicy.THROTTLED_CAPTURE_WIDTH_PX,
            targetCaptureHeightPx = ThermalAdaptationPolicy.THROTTLED_CAPTURE_HEIGHT_PX,
            minFrameIntervalMs = ThermalAdaptationPolicy.THROTTLED_15FPS_INTERVAL_MS,
            detectionRoiBounds = roiBounds
        )
    }

    /**
     * Registers the Android [PowerManager.OnThermalStatusChangedListener] and acquires a
     * lifecycle-scoped partial wake lock while the activity is in the foreground.
     */
    fun onForegroundResume(context: Context) {
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val currentStatus = powerManager.currentThermalStatus
            _thermalStatusLevel.value = currentStatus
            onThermalStatusChangedCallback(currentStatus)

            if (thermalListener == null) {
                val listener = PowerManager.OnThermalStatusChangedListener { status ->
                    _thermalStatusLevel.value = status
                    onThermalStatusChangedCallback(status)
                }
                try {
                    powerManager.addThermalStatusListener(context.mainExecutor, listener)
                    thermalListener = listener
                } catch (_: Throwable) {
                    // Ignore registration failure on unsupported devices
                }
            }
        }

        try {
            if (partialWakeLock == null) {
                partialWakeLock = powerManager.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    WAKE_LOCK_TAG
                ).apply {
                    setReferenceCounted(false)
                }
            }
            if (partialWakeLock?.isHeld == false) {
                partialWakeLock?.acquire(MAX_WAKE_LOCK_TIMEOUT_MS)
            }
        } catch (_: Throwable) {
            // WakeLock permission or OEM restriction fallback
        }
    }

    /**
     * Unregisters the thermal listener and deterministically releases any held wake lock
     * immediately on activity pause/stop per Constitution Principle V.
     */
    fun onBackgroundPause(context: Context) {
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && powerManager != null) {
            thermalListener?.let { listener ->
                try {
                    powerManager.removeThermalStatusListener(listener)
                } catch (_: Throwable) {
                }
            }
            thermalListener = null
        }
        releaseWakeLock()
    }

    fun releaseWakeLock() {
        try {
            if (partialWakeLock?.isHeld == true) {
                partialWakeLock?.release()
            }
        } catch (_: Throwable) {
        }
    }

    companion object {
        const val DEFAULT_ROI_RADIUS_PX = 240
        private const val MIN_ROI_DIMENSION_PX = 64
        private const val WAKE_LOCK_TAG = "RobotJController:NavigationWakeLock"
        private const val MAX_WAKE_LOCK_TIMEOUT_MS = 30 * 60 * 1000L // 30 minutes max safety cap
    }
}
