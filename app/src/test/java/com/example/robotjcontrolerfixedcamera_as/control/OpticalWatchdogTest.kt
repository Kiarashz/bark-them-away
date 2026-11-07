package com.example.robotjcontrolerfixedcamera_as.control

import com.example.robotjcontrolerfixedcamera_as.domain.model.Point2D
import com.example.robotjcontrolerfixedcamera_as.domain.model.RobotPose
import com.example.robotjcontrolerfixedcamera_as.domain.model.SystemState
import com.example.robotjcontrolerfixedcamera_as.domain.state.SystemStateMachine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OpticalWatchdogTest {

    private fun createPose(
        normalizedX: Double,
        normalizedY: Double,
        timestampMs: Long
    ): RobotPose {
        return RobotPose(
            positionMeters = Point2D(normalizedX * 2.0, normalizedY * 1.5),
            normalizedPosition = Point2D(normalizedX, normalizedY),
            headingRadFloor = 0.0,
            rawCentroidPx = Point2D(500.0, 500.0),
            rawCornersPx = listOf(
                Point2D(490.0, 490.0),
                Point2D(510.0, 490.0),
                Point2D(510.0, 510.0),
                Point2D(490.0, 510.0)
            ),
            markerId = 0,
            timestampMs = timestampMs
        )
    }

    @Test
    fun `marker unobserved for more than 300ms during NAVIGATING transitions to TRACKING_LOST and commands stop`() {
        val stateMachine = SystemStateMachine(SystemState.NAVIGATING)
        val watchdog = OpticalWatchdog(
            trackingLossThresholdMs = 300L,
            escalationTimeoutMs = 3_000L
        )

        // Tick at t=1000ms with fresh pose (t=1000ms) -> healthy
        val freshPose = createPose(0.5, 0.5, timestampMs = 1000L)
        val decision0 = watchdog.evaluate(
            currentState = stateMachine.state.value,
            latestPose = freshPose,
            nowMs = 1000L,
            stateMachine = stateMachine
        )
        assertEquals(WatchdogAction.NONE, decision0.action)
        assertEquals(SystemState.NAVIGATING, stateMachine.state.value)
        assertFalse(decision0.shouldZeroMotors)

        // Tick at t=1250ms (250ms unobserved <= 300ms) -> retains NAVIGATING
        val decision250 = watchdog.evaluate(
            currentState = stateMachine.state.value,
            latestPose = null,
            nowMs = 1250L,
            stateMachine = stateMachine
        )
        assertEquals(WatchdogAction.NONE, decision250.action)
        assertEquals(SystemState.NAVIGATING, stateMachine.state.value)
        assertFalse(decision250.shouldZeroMotors)

        // Tick at t=1310ms (310ms unobserved > 300ms) -> transitions to TRACKING_LOST + PWM=[0,0]
        val decision310 = watchdog.evaluate(
            currentState = stateMachine.state.value,
            latestPose = null,
            nowMs = 1310L,
            stateMachine = stateMachine
        )
        assertEquals(WatchdogAction.ENTERED_TRACKING_LOST, decision310.action)
        assertEquals(SystemState.TRACKING_LOST, stateMachine.state.value)
        assertTrue(decision310.shouldZeroMotors)
        assertFalse(decision310.shouldSendEmergencyStopBurst)
    }

    @Test
    fun `valid pose re-acquired within 3000ms of TRACKING_LOST automatically resumes NAVIGATING`() {
        val stateMachine = SystemStateMachine(SystemState.NAVIGATING)
        val watchdog = OpticalWatchdog(
            trackingLossThresholdMs = 300L,
            escalationTimeoutMs = 3_000L
        )

        val pose0 = createPose(0.5, 0.5, timestampMs = 1000L)
        watchdog.evaluate(stateMachine.state.value, pose0, nowMs = 1000L, stateMachine = stateMachine)

        // Lose marker at t=1350ms -> enters TRACKING_LOST
        val lostDecision = watchdog.evaluate(
            currentState = stateMachine.state.value,
            latestPose = null,
            nowMs = 1350L,
            stateMachine = stateMachine
        )
        assertEquals(WatchdogAction.ENTERED_TRACKING_LOST, lostDecision.action)
        assertEquals(SystemState.TRACKING_LOST, stateMachine.state.value)

        // Still lost at t=2500ms (1150ms into TRACKING_LOST) -> countdown active
        val holdingDecision = watchdog.evaluate(
            currentState = stateMachine.state.value,
            latestPose = null,
            nowMs = 2500L,
            stateMachine = stateMachine
        )
        assertEquals(WatchdogAction.HOLDING_TRACKING_LOST, holdingDecision.action)
        assertTrue(holdingDecision.remainingRecoveryMs in 1800L..1900L)

        // Re-acquire fresh in-bounds pose at t=2800ms (1450ms <= 3000ms) -> resumes NAVIGATING
        val reacquiredPose = createPose(0.55, 0.55, timestampMs = 2790L)
        val resumeDecision = watchdog.evaluate(
            currentState = stateMachine.state.value,
            latestPose = reacquiredPose,
            nowMs = 2800L,
            stateMachine = stateMachine
        )
        assertEquals(WatchdogAction.RESUMED_NAVIGATION, resumeDecision.action)
        assertEquals(SystemState.NAVIGATING, stateMachine.state.value)
        assertFalse(resumeDecision.shouldZeroMotors)
    }

    @Test
    fun `unobserved beyond 3000ms in TRACKING_LOST escalates to EMERGENCY_STOP with 3x burst`() {
        val stateMachine = SystemStateMachine(SystemState.NAVIGATING)
        val watchdog = OpticalWatchdog(
            trackingLossThresholdMs = 300L,
            escalationTimeoutMs = 3_000L
        )

        val pose0 = createPose(0.5, 0.5, timestampMs = 1000L)
        watchdog.evaluate(stateMachine.state.value, pose0, nowMs = 1000L, stateMachine = stateMachine)

        // Enter TRACKING_LOST at t=1320ms
        watchdog.evaluate(stateMachine.state.value, null, nowMs = 1320L, stateMachine = stateMachine)
        assertEquals(SystemState.TRACKING_LOST, stateMachine.state.value)

        // At t=4350ms (> 3000ms since loss entered at 1320ms) -> escalates to EMERGENCY_STOP
        val escalateDecision = watchdog.evaluate(
            currentState = stateMachine.state.value,
            latestPose = null,
            nowMs = 4350L,
            stateMachine = stateMachine
        )
        assertEquals(WatchdogAction.ESCALATED_TO_EMERGENCY_STOP, escalateDecision.action)
        assertEquals(SystemState.EMERGENCY_STOP, stateMachine.state.value)
        assertTrue(escalateDecision.shouldZeroMotors)
        assertTrue(escalateDecision.shouldSendEmergencyStopBurst)
    }

    @Test
    fun `robot exiting normalized floor bounds 0 to 1 immediately triggers EMERGENCY_STOP`() {
        val stateMachine = SystemStateMachine(SystemState.NAVIGATING)
        val watchdog = OpticalWatchdog()

        // Pose exits floor boundary (normalizedX = 1.08 > 1.0)
        val outOfBoundsPose = createPose(normalizedX = 1.08, normalizedY = 0.5, timestampMs = 2000L)
        val decision = watchdog.evaluate(
            currentState = stateMachine.state.value,
            latestPose = outOfBoundsPose,
            nowMs = 2010L,
            stateMachine = stateMachine
        )

        assertEquals(WatchdogAction.OUT_OF_BOUNDS_EMERGENCY_STOP, decision.action)
        assertEquals(SystemState.EMERGENCY_STOP, stateMachine.state.value)
        assertTrue(decision.shouldZeroMotors)
        assertTrue(decision.shouldSendEmergencyStopBurst)
    }
}
