package com.example.robotjcontrolerfixedcamera_as.thermal

import android.os.PowerManager
import com.example.robotjcontrolerfixedcamera_as.domain.model.Point2D
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThermalStatusFormatterTest {

    @Test
    fun `levels below SEVERE format consistently as single-line Thermal OK`() {
        for (level in listOf(-1, 0, 1, 2)) {
            val state = ThermalStatusFormatter.format(level)
            assertEquals("Thermal: OK", state.label)
            assertFalse(state.isThrottled)
            assertTrue(state.label.startsWith("Thermal: "))
            assertFalse(state.label.contains('\n'))
            assertFalse(state.label.contains('\r'))
        }
    }

    @Test
    fun `levels at or above SEVERE format consistently as single-line Thermal Throttled`() {
        for (level in listOf(3, 4, 5, 6)) {
            val state = ThermalStatusFormatter.format(level)
            assertEquals("Thermal: Throttled", state.label)
            assertTrue(state.isThrottled)
            assertTrue(state.label.startsWith("Thermal: "))
            assertFalse(state.label.contains('\n'))
            assertFalse(state.label.contains('\r'))
        }
    }

    @Test
    fun `formatter threshold and throttled state match ThermalAdaptationManager`() {
        assertEquals(PowerManager.THERMAL_STATUS_SEVERE, ThermalStatusFormatter.SEVERE_THERMAL_THRESHOLD)
        val manager = ThermalAdaptationManager()
        for (level in 0..6) {
            val badge = ThermalStatusFormatter.format(level)
            val policy = manager.onThermalStatusChanged(
                thermalStatus = level,
                lastKnownMarkerCentroidPx = Point2D(480.0, 640.0),
                frameWidthPx = 960,
                frameHeightPx = 1280
            )
            assertEquals(policy.isThrottled, badge.isThrottled)
        }
    }
}
