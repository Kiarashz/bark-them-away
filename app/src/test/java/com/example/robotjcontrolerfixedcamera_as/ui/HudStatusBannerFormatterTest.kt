package com.example.robotjcontrolerfixedcamera_as.ui

import com.example.robotjcontrolerfixedcamera_as.domain.model.Point2D
import com.example.robotjcontrolerfixedcamera_as.domain.model.RobotPose
import com.example.robotjcontrolerfixedcamera_as.domain.model.SystemState
import com.example.robotjcontrolerfixedcamera_as.domain.model.TelemetrySnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HudStatusBannerFormatterTest {

    @Test
    fun `idle snapshot resolves to IDLE Ready without trailing badge`() {
        val state = HudStatusBannerFormatter.resolve(TelemetrySnapshot())

        assertEquals(HudStatusSeverity.IDLE, state.severity)
        assertEquals(HudStatusBannerFormatter.DEFAULT_IDLE_TEXT, state.primaryText)
        assertNull(state.trailingBadgeText)
    }

    @Test
    fun `blank or whitespace alertMessage falls back to IDLE Ready`() {
        for (blank in listOf("", " ", "   \n\t ")) {
            val state = HudStatusBannerFormatter.resolve(
                TelemetrySnapshot(alertMessage = blank)
            )
            assertEquals(HudStatusSeverity.IDLE, state.severity)
            assertEquals(HudStatusBannerFormatter.DEFAULT_IDLE_TEXT, state.primaryText)
            assertNull(state.trailingBadgeText)
        }
    }

    @Test
    fun `non-blank alertMessage resolves to trimmed INFO banner`() {
        val state = HudStatusBannerFormatter.resolve(
            TelemetrySnapshot(alertMessage = "  BLE connected  ")
        )

        assertEquals(HudStatusSeverity.INFO, state.severity)
        assertEquals("BLE connected", state.primaryText)
        assertNull(state.trailingBadgeText)
    }

    @Test
    fun `TRACKING_LOST overrides INFO alert and formats countdown in seconds`() {
        val state = HudStatusBannerFormatter.resolve(
            TelemetrySnapshot(
                systemState = SystemState.TRACKING_LOST,
                trackingLostRemainingMs = 2450L,
                alertMessage = "Calibration updated"
            )
        )

        assertEquals(HudStatusSeverity.WARNING, state.severity)
        assertEquals(HudStatusBannerFormatter.TRACKING_LOST_TEXT, state.primaryText)
        assertEquals("E-Stop in 2.5s", state.trailingBadgeText)
    }

    @Test
    fun `negative trackingLostRemainingMs clamps to 0_0s countdown`() {
        val state = HudStatusBannerFormatter.resolve(
            TelemetrySnapshot(
                systemState = SystemState.TRACKING_LOST,
                trackingLostRemainingMs = -500L
            )
        )

        assertEquals(HudStatusSeverity.WARNING, state.severity)
        assertEquals(HudStatusBannerFormatter.TRACKING_LOST_TEXT, state.primaryText)
        assertEquals("E-Stop in 0.0s", state.trailingBadgeText)
    }

    @Test
    fun `isOutOfBoundsFault overrides TRACKING_LOST warning and INFO alert`() {
        val state = HudStatusBannerFormatter.resolve(
            TelemetrySnapshot(
                systemState = SystemState.TRACKING_LOST,
                trackingLostRemainingMs = 1500L,
                isOutOfBoundsFault = true,
                alertMessage = "Secondary info"
            )
        )

        assertEquals(HudStatusSeverity.FAULT, state.severity)
        assertEquals(HudStatusBannerFormatter.BOUNDARY_FAULT_TEXT, state.primaryText)
        assertNull(state.trailingBadgeText)
    }

    @Test
    fun `robotPose outside safe boundary triggers FAULT even when flag is false`() {
        val outOfBoundsPose = RobotPose(
            positionMeters = Point2D(2.5, 1.0),
            normalizedPosition = Point2D(1.1, 0.5),
            headingRadFloor = 0.0,
            rawCentroidPx = Point2D(500.0, 500.0),
            rawCornersPx = emptyList(),
            markerId = 0,
            timestampMs = 100L,
            isWithinSafeBoundary = false
        )

        val state = HudStatusBannerFormatter.resolve(
            TelemetrySnapshot(
                systemState = SystemState.TRACKING_LOST,
                trackingLostRemainingMs = 900L,
                isOutOfBoundsFault = false,
                robotPose = outOfBoundsPose,
                alertMessage = "Secondary info"
            )
        )

        assertEquals(HudStatusSeverity.FAULT, state.severity)
        assertEquals(HudStatusBannerFormatter.BOUNDARY_FAULT_TEXT, state.primaryText)
        assertNull(state.trailingBadgeText)
    }
}
