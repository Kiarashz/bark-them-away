package com.example.robotjcontrolerfixedcamera_as.control

import com.example.robotjcontrolerfixedcamera_as.domain.model.SystemState
import com.example.robotjcontrolerfixedcamera_as.domain.state.SystemStateMachine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SystemStateMachineTest {

    private lateinit var stateMachine: SystemStateMachine

    @Before
    fun setUp() {
        stateMachine = SystemStateMachine()
    }

    @Test
    fun `initial state is DISCONNECTED`() {
        assertEquals(SystemState.DISCONNECTED, stateMachine.state.value)
    }

    @Test
    fun `connect transition requires BLE enabled and moves DISCONNECTED to CONNECTING to IDLE_UNSET`() {
        assertFalse(stateMachine.onConnectRequested(bleEnabled = false))
        assertEquals(SystemState.DISCONNECTED, stateMachine.state.value)

        assertTrue(stateMachine.onConnectRequested(bleEnabled = true))
        assertEquals(SystemState.CONNECTING, stateMachine.state.value)

        assertTrue(stateMachine.onGattReady(isCalibratedAndWaypointsValid = false))
        assertEquals(SystemState.IDLE_UNSET, stateMachine.state.value)
    }

    @Test
    fun `connection failure or timeout returns CONNECTING to DISCONNECTED`() {
        stateMachine.onConnectRequested(bleEnabled = true)
        assertTrue(stateMachine.onConnectionFailedOrTimeout())
        assertEquals(SystemState.DISCONNECTED, stateMachine.state.value)
    }

    @Test
    fun `cannot enter NAVIGATING from DISCONNECTED or IDLE_UNSET without valid calibration and waypoints`() {
        assertFalse(
            stateMachine.onStartNavigationRequested(
                isHomographyValid = true,
                areWaypointsInBounds = true,
                isPoseVisible = true
            )
        )
        assertEquals(SystemState.DISCONNECTED, stateMachine.state.value)

        stateMachine.onConnectRequested(bleEnabled = true)
        stateMachine.onGattReady(isCalibratedAndWaypointsValid = false)
        assertEquals(SystemState.IDLE_UNSET, stateMachine.state.value)

        // Cannot start navigation directly from IDLE_UNSET
        assertFalse(
            stateMachine.onStartNavigationRequested(
                isHomographyValid = true,
                areWaypointsInBounds = true,
                isPoseVisible = true
            )
        )
        assertEquals(SystemState.IDLE_UNSET, stateMachine.state.value)

        // Invalid waypoints rejected when confirming calibration
        assertFalse(
            stateMachine.onCalibrationAndWaypointsConfirmed(
                isHomographyValid = true,
                areWaypointsInBounds = false
            )
        )
        assertEquals(SystemState.IDLE_UNSET, stateMachine.state.value)

        // Valid calibration and waypoints transition to READY_CALIBRATED
        assertTrue(
            stateMachine.onCalibrationAndWaypointsConfirmed(
                isHomographyValid = true,
                areWaypointsInBounds = true
            )
        )
        assertEquals(SystemState.READY_CALIBRATED, stateMachine.state.value)
    }

    @Test
    fun `navigation requires visible pose and supports pause, recalibrate, and 3-tick arrival`() {
        stateMachine.onConnectRequested(bleEnabled = true)
        stateMachine.onGattReady(isCalibratedAndWaypointsValid = true)
        assertEquals(SystemState.READY_CALIBRATED, stateMachine.state.value)

        // Pose not visible -> rejected
        assertFalse(
            stateMachine.onStartNavigationRequested(
                isHomographyValid = true,
                areWaypointsInBounds = true,
                isPoseVisible = false
            )
        )
        assertEquals(SystemState.READY_CALIBRATED, stateMachine.state.value)

        // Pose visible -> NAVIGATING
        assertTrue(
            stateMachine.onStartNavigationRequested(
                isHomographyValid = true,
                areWaypointsInBounds = true,
                isPoseVisible = true
            )
        )
        assertEquals(SystemState.NAVIGATING, stateMachine.state.value)

        // Fewer than 3 consecutive ticks at target does not transition to ARRIVED
        assertFalse(stateMachine.onTargetReached(consecutiveTicksAtTarget = 2))
        assertEquals(SystemState.NAVIGATING, stateMachine.state.value)

        // 3 consecutive ticks at target transitions to ARRIVED
        assertTrue(stateMachine.onTargetReached(consecutiveTicksAtTarget = 3))
        assertEquals(SystemState.ARRIVED, stateMachine.state.value)

        // Reset returns to READY_CALIBRATED
        assertTrue(stateMachine.onResetNavigation(isCalibratedAndWaypointsValid = true))
        assertEquals(SystemState.READY_CALIBRATED, stateMachine.state.value)
    }

    @Test
    fun `recalibrate during NAVIGATING safely transitions back to IDLE_UNSET`() {
        stateMachine.onConnectRequested(bleEnabled = true)
        stateMachine.onGattReady(isCalibratedAndWaypointsValid = true)
        stateMachine.onStartNavigationRequested(
            isHomographyValid = true,
            areWaypointsInBounds = true,
            isPoseVisible = true
        )
        assertEquals(SystemState.NAVIGATING, stateMachine.state.value)

        assertTrue(stateMachine.onRecalibrateRequested())
        assertEquals(SystemState.IDLE_UNSET, stateMachine.state.value)
    }

    @Test
    fun `tracking lost 300ms watchdog recovery and 3s escalation to EMERGENCY_STOP`() {
        stateMachine.onConnectRequested(bleEnabled = true)
        stateMachine.onGattReady(isCalibratedAndWaypointsValid = true)
        stateMachine.onStartNavigationRequested(
            isHomographyValid = true,
            areWaypointsInBounds = true,
            isPoseVisible = true
        )

        // > 300ms marker lost -> TRACKING_LOST
        assertTrue(stateMachine.onMarkerLostTimeout())
        assertEquals(SystemState.TRACKING_LOST, stateMachine.state.value)

        // Re-acquired within <= 3.0s -> NAVIGATING
        assertTrue(stateMachine.onMarkerReacquired())
        assertEquals(SystemState.NAVIGATING, stateMachine.state.value)

        // Lost again, then > 3.0s timeout -> EMERGENCY_STOP
        assertTrue(stateMachine.onMarkerLostTimeout())
        assertTrue(stateMachine.onReacquireTimeout())
        assertEquals(SystemState.EMERGENCY_STOP, stateMachine.state.value)
    }

    @Test
    fun `out of bounds and emergency stop override any state and require manual reset`() {
        stateMachine.onConnectRequested(bleEnabled = true)
        stateMachine.onGattReady(isCalibratedAndWaypointsValid = true)
        stateMachine.onStartNavigationRequested(
            isHomographyValid = true,
            areWaypointsInBounds = true,
            isPoseVisible = true
        )

        // Out of bounds triggers EMERGENCY_STOP
        assertTrue(stateMachine.onOutOfBoundsDetected())
        assertEquals(SystemState.EMERGENCY_STOP, stateMachine.state.value)

        // Cannot start navigation while in EMERGENCY_STOP
        assertFalse(
            stateMachine.onStartNavigationRequested(
                isHomographyValid = true,
                areWaypointsInBounds = true,
                isPoseVisible = true
            )
        )
        assertEquals(SystemState.EMERGENCY_STOP, stateMachine.state.value)

        // Manual operator reset restores READY_CALIBRATED when connected & calibrated
        assertTrue(
            stateMachine.onManualResetConfirmed(
                isConnected = true,
                isCalibratedAndWaypointsValid = true
            )
        )
        assertEquals(SystemState.READY_CALIBRATED, stateMachine.state.value)

        // Direct E-Stop press from READY_CALIBRATED
        assertTrue(stateMachine.onEmergencyStopPressed())
        assertEquals(SystemState.EMERGENCY_STOP, stateMachine.state.value)

        // Manual reset when disconnected returns to DISCONNECTED
        assertTrue(
            stateMachine.onManualResetConfirmed(
                isConnected = false,
                isCalibratedAndWaypointsValid = true
            )
        )
        assertEquals(SystemState.DISCONNECTED, stateMachine.state.value)
    }

    @Test
    fun `GATT disconnect immediately drops active navigation to DISCONNECTED`() {
        stateMachine.onConnectRequested(bleEnabled = true)
        stateMachine.onGattReady(isCalibratedAndWaypointsValid = true)
        stateMachine.onStartNavigationRequested(
            isHomographyValid = true,
            areWaypointsInBounds = true,
            isPoseVisible = true
        )
        assertEquals(SystemState.NAVIGATING, stateMachine.state.value)

        assertTrue(stateMachine.onGattDisconnected())
        assertEquals(SystemState.DISCONNECTED, stateMachine.state.value)
    }

    @Test
    fun `direct tap-to-drive supports retargeting from ARRIVED and mid-transit NAVIGATING`() {
        stateMachine.onConnectRequested(bleEnabled = true)
        stateMachine.onGattReady(isCalibratedAndWaypointsValid = true)
        assertEquals(SystemState.READY_CALIBRATED, stateMachine.state.value)

        // First tap starts navigation from READY_CALIBRATED
        assertTrue(
            stateMachine.onStartNavigationRequested(
                isHomographyValid = true,
                areWaypointsInBounds = true,
                isPoseVisible = true
            )
        )
        assertEquals(SystemState.NAVIGATING, stateMachine.state.value)

        // Mid-transit tap while already NAVIGATING keeps state in NAVIGATING
        assertTrue(
            stateMachine.onStartNavigationRequested(
                isHomographyValid = true,
                areWaypointsInBounds = true,
                isPoseVisible = true
            )
        )
        assertEquals(SystemState.NAVIGATING, stateMachine.state.value)

        // Reach target -> ARRIVED
        assertTrue(stateMachine.onTargetReached(consecutiveTicksAtTarget = 3))
        assertEquals(SystemState.ARRIVED, stateMachine.state.value)

        // Subsequent tap directly from ARRIVED transitions back to NAVIGATING
        assertTrue(
            stateMachine.onStartNavigationRequested(
                isHomographyValid = true,
                areWaypointsInBounds = true,
                isPoseVisible = true
            )
        )
        assertEquals(SystemState.NAVIGATING, stateMachine.state.value)
    }
}
