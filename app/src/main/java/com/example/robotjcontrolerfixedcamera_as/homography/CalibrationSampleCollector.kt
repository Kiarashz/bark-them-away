package com.example.robotjcontrolerfixedcamera_as.homography

import com.example.robotjcontrolerfixedcamera_as.domain.model.ArUcoCalibrationSample
import com.example.robotjcontrolerfixedcamera_as.domain.model.DetectedMarker
import com.example.robotjcontrolerfixedcamera_as.domain.model.Point2D
import kotlin.math.hypot
import kotlin.math.max

sealed interface BurstCaptureUpdate {
    data class InProgress(val collectedFrames: Int, val targetFrames: Int) : BurstCaptureUpdate
    data class Completed(val sample: ArUcoCalibrationSample) : BurstCaptureUpdate
    data class Failed(val reason: String) : BurstCaptureUpdate
}

/**
 * Pure-Kotlin stationary burst accumulator that averages [targetFrames] consecutive ArUco marker
 * detections (within [captureTimeoutMs]) while verifying marker span, corner stability, and
 * spatial distinctness from prior calibration samples.
 */
class CalibrationSampleCollector(
    val targetFrames: Int = DEFAULT_TARGET_FRAMES,
    val captureTimeoutMs: Long = DEFAULT_CAPTURE_TIMEOUT_MS,
    val maxCornerJitterPx: Double = ArUcoCalibrationSample.MAX_CORNER_JITTER_PX,
    val minMarkerSpanPx: Double = ArUcoCalibrationSample.MIN_MARKER_SPAN_PX,
    val minDistinctRatioOfDiagonal: Double = DEFAULT_MIN_DISTINCT_DIAGONAL_RATIO
) {
    private var active = false
    private var burstStartMs = 0L
    private var markerSizeMeters = 0.10
    private var frameWidthPx = 960
    private var frameHeightPx = 1280
    private var existingSamples: List<ArUcoCalibrationSample> = emptyList()
    private var activeMarkerId: Int? = null
    private val accumulatedCorners = ArrayList<List<Point2D>>(targetFrames)

    val isActive: Boolean
        get() = active

    fun startBurst(
        markerSizeCm: Double,
        nowMs: Long,
        frameWidthPx: Int,
        frameHeightPx: Int,
        existingSamples: List<ArUcoCalibrationSample> = emptyList()
    ) {
        active = true
        burstStartMs = nowMs
        markerSizeMeters = markerSizeCm / 100.0
        this.frameWidthPx = frameWidthPx.coerceAtLeast(1)
        this.frameHeightPx = frameHeightPx.coerceAtLeast(1)
        this.existingSamples = existingSamples.toList()
        activeMarkerId = null
        accumulatedCorners.clear()
    }

    fun cancel() {
        active = false
        activeMarkerId = null
        accumulatedCorners.clear()
    }

    fun onFrame(marker: DetectedMarker?, nowMs: Long): BurstCaptureUpdate? {
        if (!active) return null

        val elapsed = (nowMs - burstStartMs).coerceAtLeast(0L)
        if (elapsed > captureTimeoutMs) {
            cancel()
            return BurstCaptureUpdate.Failed(
                "Timed out waiting for a steady ArUco marker. Place the marker flat and unobstructed in view."
            )
        }

        if (marker == null) {
            return BurstCaptureUpdate.InProgress(accumulatedCorners.size, targetFrames)
        }

        if (marker.cornersPx.size != 4) {
            return BurstCaptureUpdate.InProgress(accumulatedCorners.size, targetFrames)
        }

        val minX = marker.cornersPx.minOf { it.x }
        val maxX = marker.cornersPx.maxOf { it.x }
        val minY = marker.cornersPx.minOf { it.y }
        val maxY = marker.cornersPx.maxOf { it.y }
        val span = max(maxX - minX, maxY - minY)
        if (span < minMarkerSpanPx) {
            cancel()
            return BurstCaptureUpdate.Failed(
                "ArUco marker is too small in view (%.0f px). Move closer or use a larger marker.".format(span)
            )
        }

        val effectiveW = if (marker.frameWidthPx > 0) marker.frameWidthPx else frameWidthPx
        val effectiveH = if (marker.frameHeightPx > 0) marker.frameHeightPx else frameHeightPx
        val minDistinctPx = minDistinctRatioOfDiagonal * hypot(effectiveW.toDouble(), effectiveH.toDouble())
        for (prior in existingSamples) {
            if (marker.centroidPx.distanceTo(prior.centroidPx) < minDistinctPx) {
                cancel()
                return BurstCaptureUpdate.Failed(
                    "Move the marker to a different floor location before adding another sample."
                )
            }
        }

        if (activeMarkerId != null && activeMarkerId != marker.id) {
            accumulatedCorners.clear()
        }
        activeMarkerId = marker.id
        accumulatedCorners.add(marker.cornersPx)

        val averaged = computeMeanCorners(accumulatedCorners)
        val jitter = computeMaxDeviationPx(accumulatedCorners, averaged)
        if (jitter > maxCornerJitterPx) {
            cancel()
            return BurstCaptureUpdate.Failed(
                "Marker moved during capture (%.1f px shift). Keep the marker stationary and try again.".format(jitter)
            )
        }

        if (accumulatedCorners.size < targetFrames) {
            return BurstCaptureUpdate.InProgress(accumulatedCorners.size, targetFrames)
        }

        val centroid = Point2D(
            x = averaged.sumOf { it.x } / 4.0,
            y = averaged.sumOf { it.y } / 4.0
        )
        val sample = ArUcoCalibrationSample(
            markerId = marker.id,
            averagedCornersPx = averaged,
            centroidPx = centroid,
            markerSizeMeters = markerSizeMeters,
            frameCount = accumulatedCorners.size,
            maxCornerJitterPx = jitter,
            capturedTimestampMs = nowMs
        )
        cancel()
        return BurstCaptureUpdate.Completed(sample)
    }

    private fun computeMeanCorners(frames: List<List<Point2D>>): List<Point2D> {
        val count = frames.size.toDouble()
        return (0 until 4).map { cornerIdx ->
            val sumX = frames.sumOf { it[cornerIdx].x }
            val sumY = frames.sumOf { it[cornerIdx].y }
            Point2D(sumX / count, sumY / count)
        }
    }

    private fun computeMaxDeviationPx(frames: List<List<Point2D>>, meanCorners: List<Point2D>): Double {
        var maxDev = 0.0
        for (frame in frames) {
            for (i in 0 until 4) {
                val dev = frame[i].distanceTo(meanCorners[i])
                if (dev > maxDev) maxDev = dev
            }
        }
        return maxDev
    }

    companion object {
        const val DEFAULT_TARGET_FRAMES = 8
        const val DEFAULT_CAPTURE_TIMEOUT_MS = 3_000L
        const val DEFAULT_MIN_DISTINCT_DIAGONAL_RATIO = 0.12
    }
}
