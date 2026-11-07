package com.example.robotjcontrolerfixedcamera_as.thermal

import android.os.PowerManager
import com.example.robotjcontrolerfixedcamera_as.domain.model.Point2D
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThermalAdaptationManagerTest {

    @Test
    fun `normal or moderate thermal status uses full 1280x960 resolution, unthrottled FPS, and full-frame detection`() {
        val manager = ThermalAdaptationManager()

        val policyNone = manager.onThermalStatusChanged(
            thermalStatus = PowerManager.THERMAL_STATUS_NONE,
            lastKnownMarkerCentroidPx = Point2D(500.0, 600.0),
            frameWidthPx = 960,
            frameHeightPx = 1280
        )

        assertFalse(policyNone.isThrottled)
        assertEquals(1280, policyNone.targetCaptureWidthPx)
        assertEquals(960, policyNone.targetCaptureHeightPx)
        assertEquals(0L, policyNone.minFrameIntervalMs)
        assertNull(policyNone.detectionRoiBounds)

        val policyModerate = manager.onThermalStatusChanged(
            thermalStatus = PowerManager.THERMAL_STATUS_MODERATE,
            lastKnownMarkerCentroidPx = Point2D(500.0, 600.0),
            frameWidthPx = 960,
            frameHeightPx = 1280
        )
        assertFalse(policyModerate.isThrottled)
        assertEquals(0L, policyModerate.minFrameIntervalMs)
        assertNull(policyModerate.detectionRoiBounds)
    }

    @Test
    fun `THERMAL_STATUS_SEVERE and CRITICAL trigger 720p downscale, 15 FPS throttle, and ROI crop around last known robot pose`() {
        val manager = ThermalAdaptationManager(roiRadiusPx = 220)

        val severePolicy = manager.onThermalStatusChanged(
            thermalStatus = PowerManager.THERMAL_STATUS_SEVERE,
            lastKnownMarkerCentroidPx = Point2D(400.0, 500.0),
            frameWidthPx = 960,
            frameHeightPx = 1280
        )

        assertTrue(severePolicy.isThrottled)
        assertEquals(PowerManager.THERMAL_STATUS_SEVERE, severePolicy.thermalStatusLevel)
        // 4:3 720p-class capture (960x720)
        assertEquals(960, severePolicy.targetCaptureWidthPx)
        assertEquals(720, severePolicy.targetCaptureHeightPx)
        // 15 FPS throttle (~66 ms minimum interval)
        assertEquals(66L, severePolicy.minFrameIntervalMs)

        val roi = severePolicy.detectionRoiBounds
        assertNotNull(roi)
        assertEquals(180, roi!!.left)
        assertEquals(280, roi.top)
        assertEquals(620, roi.right)
        assertEquals(720, roi.bottom)

        // Verify CRITICAL also enforces throttling and clamps ROI near image border
        val criticalPolicy = manager.onThermalStatusChanged(
            thermalStatus = PowerManager.THERMAL_STATUS_CRITICAL,
            lastKnownMarkerCentroidPx = Point2D(50.0, 80.0),
            frameWidthPx = 960,
            frameHeightPx = 1280
        )
        assertTrue(criticalPolicy.isThrottled)
        val clampedRoi = criticalPolicy.detectionRoiBounds
        assertNotNull(clampedRoi)
        assertEquals(0, clampedRoi!!.left)
        assertEquals(0, clampedRoi.top)
        assertEquals(270, clampedRoi.right)
        assertEquals(300, clampedRoi.bottom)
    }

    @Test
    fun `ROI fallback reverts to full frame when marker is lost during thermal throttling`() {
        val manager = ThermalAdaptationManager(roiRadiusPx = 200)

        val policyWhenMarkerLost = manager.onThermalStatusChanged(
            thermalStatus = PowerManager.THERMAL_STATUS_SEVERE,
            lastKnownMarkerCentroidPx = null,
            frameWidthPx = 960,
            frameHeightPx = 1280
        )

        assertTrue(policyWhenMarkerLost.isThrottled)
        assertEquals(66L, policyWhenMarkerLost.minFrameIntervalMs)
        // When marker is not visible, ROI must be null so full frame is searched to re-acquire tag
        assertNull(policyWhenMarkerLost.detectionRoiBounds)
    }
}
