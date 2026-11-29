package com.example.robotjcontrolerfixedcamera_as.homography

import com.example.robotjcontrolerfixedcamera_as.domain.model.DetectedMarker
import com.example.robotjcontrolerfixedcamera_as.domain.model.Point2D
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CalibrationSampleCollectorTest {

    private fun markerAt(
        centerX: Double = 480.0,
        centerY: Double = 640.0,
        halfSpan: Double = 30.0,
        id: Int = 0,
        timestampMs: Long = 1000L
    ): DetectedMarker {
        val corners = listOf(
            Point2D(centerX - halfSpan, centerY - halfSpan),
            Point2D(centerX + halfSpan, centerY - halfSpan),
            Point2D(centerX + halfSpan, centerY + halfSpan),
            Point2D(centerX - halfSpan, centerY + halfSpan)
        )
        return DetectedMarker(
            id = id,
            cornersPx = corners,
            centroidPx = Point2D(centerX, centerY),
            headingRadPx = 0.0,
            timestampMs = timestampMs,
            detectionLatencyMs = 5L,
            frameWidthPx = 960,
            frameHeightPx = 1280
        )
    }

    @Test
    fun `averages 8 stationary frames into a verified ArUcoCalibrationSample`() {
        val collector = CalibrationSampleCollector(targetFrames = 8, captureTimeoutMs = 3_000L)
        collector.startBurst(
            markerSizeCm = 10.0,
            nowMs = 1_000L,
            frameWidthPx = 960,
            frameHeightPx = 1280
        )

        var lastUpdate: BurstCaptureUpdate? = null
        for (i in 0 until 8) {
            val jitter = if (i % 2 == 0) 0.5 else -0.5
            lastUpdate = collector.onFrame(
                marker = markerAt(centerX = 480.0 + jitter, centerY = 640.0 - jitter, timestampMs = 1_000L + i * 33L),
                nowMs = 1_000L + i * 33L
            )
            if (i < 7) {
                assertTrue(lastUpdate is BurstCaptureUpdate.InProgress)
                assertEquals(i + 1, (lastUpdate as BurstCaptureUpdate.InProgress).collectedFrames)
            }
        }

        assertTrue(lastUpdate is BurstCaptureUpdate.Completed)
        val sample = (lastUpdate as BurstCaptureUpdate.Completed).sample
        assertEquals(0, sample.markerId)
        assertEquals(8, sample.frameCount)
        assertEquals(0.10, sample.markerSizeMeters, 1e-6)
        assertEquals(480.0, sample.centroidPx.x, 1e-6)
        assertEquals(640.0, sample.centroidPx.y, 1e-6)
        assertTrue(sample.maxCornerJitterPx <= 1.0)
    }

    @Test
    fun `rejects burst when marker moves more than 4 px`() {
        val collector = CalibrationSampleCollector(targetFrames = 8, captureTimeoutMs = 3_000L)
        collector.startBurst(10.0, nowMs = 1_000L, frameWidthPx = 960, frameHeightPx = 1280)

        collector.onFrame(markerAt(centerX = 480.0, centerY = 640.0), nowMs = 1_030L)
        val update = collector.onFrame(markerAt(centerX = 500.0, centerY = 640.0), nowMs = 1_060L)

        assertTrue(update is BurstCaptureUpdate.Failed)
        assertTrue((update as BurstCaptureUpdate.Failed).reason.contains("moved", ignoreCase = true))
        assertTrue(!collector.isActive)
    }

    @Test
    fun `times out after 3000 ms when no marker appears`() {
        val collector = CalibrationSampleCollector(targetFrames = 8, captureTimeoutMs = 3_000L)
        collector.startBurst(10.0, nowMs = 1_000L, frameWidthPx = 960, frameHeightPx = 1280)

        val progress = collector.onFrame(null, nowMs = 2_500L)
        assertTrue(progress is BurstCaptureUpdate.InProgress)

        val timeout = collector.onFrame(null, nowMs = 4_001L)
        assertTrue(timeout is BurstCaptureUpdate.Failed)
        assertTrue((timeout as BurstCaptureUpdate.Failed).reason.contains("Timed out", ignoreCase = true))
    }

    @Test
    fun `rejects markers smaller than 20 px span`() {
        val collector = CalibrationSampleCollector()
        collector.startBurst(10.0, nowMs = 1_000L, frameWidthPx = 960, frameHeightPx = 1280)

        val update = collector.onFrame(markerAt(halfSpan = 5.0), nowMs = 1_030L)
        assertTrue(update is BurstCaptureUpdate.Failed)
        assertTrue((update as BurstCaptureUpdate.Failed).reason.contains("too small", ignoreCase = true))
    }

    @Test
    fun `rejects duplicate spot closer than 12 percent of frame diagonal`() {
        val collector = CalibrationSampleCollector()
        collector.startBurst(10.0, nowMs = 1_000L, frameWidthPx = 960, frameHeightPx = 1280)
        var firstSample: com.example.robotjcontrolerfixedcamera_as.domain.model.ArUcoCalibrationSample? = null
        for (i in 0 until 8) {
            val upd = collector.onFrame(markerAt(centerX = 480.0, centerY = 640.0), nowMs = 1_000L + i * 33L)
            if (upd is BurstCaptureUpdate.Completed) firstSample = upd.sample
        }
        val prior = listOf(firstSample!!)

        // Frame diagonal of 960x1280 = 1600 px; 12% = 192 px. Shift only 60 px -> rejected!
        collector.startBurst(
            markerSizeCm = 10.0,
            nowMs = 5_000L,
            frameWidthPx = 960,
            frameHeightPx = 1280,
            existingSamples = prior
        )
        val tooClose = collector.onFrame(markerAt(centerX = 540.0, centerY = 640.0), nowMs = 5_033L)
        assertTrue(tooClose is BurstCaptureUpdate.Failed)
        assertTrue((tooClose as BurstCaptureUpdate.Failed).reason.contains("different floor location", ignoreCase = true))

        // Shift 300 px (> 192 px) -> accepted!
        collector.startBurst(
            markerSizeCm = 10.0,
            nowMs = 6_000L,
            frameWidthPx = 960,
            frameHeightPx = 1280,
            existingSamples = prior
        )
        val distinct = collector.onFrame(markerAt(centerX = 780.0, centerY = 640.0), nowMs = 6_033L)
        assertTrue(distinct is BurstCaptureUpdate.InProgress)
    }
}
