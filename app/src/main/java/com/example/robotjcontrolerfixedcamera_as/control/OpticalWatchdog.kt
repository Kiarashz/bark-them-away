package com.example.robotjcontrolerfixedcamera_as.control

import com.example.robotjcontrolerfixedcamera_as.domain.model.RobotPose
import com.example.robotjcontrolerfixedcamera_as.domain.model.SystemState
import com.example.robotjcontrolerfixedcamera_as.domain.state.SystemStateMachine

/**
 * Discrete watchdog actions produced by [OpticalWatchdog.evaluate] on each 20 Hz control tick.
 */
enum class WatchdogAction {
    NONE,
    ENTERED_TRACKING_LOST,
    HOLDING_TRACKING_LOST,
    RESUMED_NAVIGATION,
    ESCALATED_TO_EMERGENCY_STOP,
    OUT_OF_BOUNDS_EMERGENCY_STOP
}

/**
 * Result of evaluating optical tracking health and floor boundary safety on a 20 Hz tick.
 */
data class WatchdogDecision(
    val action: WatchdogAction,
    val shouldZeroMotors: Boolean = false,
    val shouldSendEmergencyStopBurst: Boolean = false,
    val remainingRecoveryMs: Long = 0L,
    val alertMessage: String? = null
)

/**
 * Enforces optical tracking loss safety cutoffs and floor boundary protection per
 * Constitution Principle IV and FR-012 / FR-015 / FR-021:
 *
 * 1. **Out-of-Bounds Cutoff**: If a fresh [RobotPose] exits the calibrated normalized floor
 *    quad (`normalizedPosition.x !in 0.0..1.0 || normalizedPosition.y !in 0.0..1.0`) while
 *    `NAVIGATING` or `TRACKING_LOST`, immediately transitions to `EMERGENCY_STOP` and
 *    commands a 3x `[0, 0]` emergency stop burst.
 * 2. **300 ms Optical Loss Cutoff**: If no fresh marker pose is observed for `> 300 ms` during
 *    `NAVIGATING`, transitions to `TRACKING_LOST` and commands `PWM = [0, 0]`.
 * 3. **<= 3.0 s Automatic Recovery**: If a valid in-bounds pose is re-acquired within `3.0 s`
 *    while in `TRACKING_LOST`, automatically transitions back to `NAVIGATING`.
 * 4. **> 3.0 s Escalation**: If the marker remains unobserved for `> 3.0 s` in `TRACKING_LOST`,
 *    escalates to `EMERGENCY_STOP` and commands a 3x `[0, 0]` emergency stop burst.
 */
class OpticalWatchdog(
    val trackingLossThresholdMs: Long = DEFAULT_TRACKING_LOSS_THRESHOLD_MS,
    val escalationTimeoutMs: Long = DEFAULT_ESCALATION_TIMEOUT_MS
) {
    private var lastValidPoseTimestampMs: Long? = null
    private var trackingLostEnteredTimestampMs: Long? = null

    fun reset() {
        lastValidPoseTimestampMs = null
        trackingLostEnteredTimestampMs = null
    }

    /**
     * Evaluates optical tracking and boundary state for the current control tick at [nowMs].
     */
    fun evaluate(
        currentState: SystemState,
        latestPose: RobotPose?,
        nowMs: Long,
        stateMachine: SystemStateMachine
    ): WatchdogDecision {
        if (currentState != SystemState.NAVIGATING && currentState != SystemState.TRACKING_LOST) {
            reset()
            return WatchdogDecision(action = WatchdogAction.NONE)
        }

        val isPoseFresh = latestPose != null &&
            (nowMs - latestPose.timestampMs) <= trackingLossThresholdMs

        // 1. Out-of-bounds immediate E-Stop check on any fresh pose
        if (isPoseFresh && latestPose != null && !latestPose.isWithinBounds) {
            stateMachine.onOutOfBoundsDetected()
            reset()
            return WatchdogDecision(
                action = WatchdogAction.OUT_OF_BOUNDS_EMERGENCY_STOP,
                shouldZeroMotors = true,
                shouldSendEmergencyStopBurst = true,
                remainingRecoveryMs = 0L,
                alertMessage = "OUT OF BOUNDS: Robot exited calibrated floor quad (norm=(%.2f, %.2f)). Emergency Stop triggered.".format(
                    latestPose.normalizedPosition.x,
                    latestPose.normalizedPosition.y
                )
            )
        }

        return when (currentState) {
            SystemState.NAVIGATING -> evaluateNavigating(
                latestPose = latestPose,
                isPoseFresh = isPoseFresh,
                nowMs = nowMs,
                stateMachine = stateMachine
            )

            SystemState.TRACKING_LOST -> evaluateTrackingLost(
                latestPose = latestPose,
                isPoseFresh = isPoseFresh,
                nowMs = nowMs,
                stateMachine = stateMachine
            )

            else -> WatchdogDecision(action = WatchdogAction.NONE)
        }
    }

    private fun evaluateNavigating(
        latestPose: RobotPose?,
        isPoseFresh: Boolean,
        nowMs: Long,
        stateMachine: SystemStateMachine
    ): WatchdogDecision {
        if (isPoseFresh && latestPose != null) {
            lastValidPoseTimestampMs = latestPose.timestampMs
            trackingLostEnteredTimestampMs = null
            return WatchdogDecision(action = WatchdogAction.NONE)
        }

        val baselineTimestampMs = lastValidPoseTimestampMs ?: latestPose?.timestampMs ?: nowMs.also {
            lastValidPoseTimestampMs = it
        }
        val unobservedDurationMs = (nowMs - baselineTimestampMs).coerceAtLeast(0L)

        if (unobservedDurationMs > trackingLossThresholdMs) {
            stateMachine.onMarkerLostTimeout()
            trackingLostEnteredTimestampMs = nowMs
            return WatchdogDecision(
                action = WatchdogAction.ENTERED_TRACKING_LOST,
                shouldZeroMotors = true,
                shouldSendEmergencyStopBurst = false,
                remainingRecoveryMs = escalationTimeoutMs,
                alertMessage = "TRACKING LOST (>%dms) — Motors halted. Re-acquiring marker (%.1fs remaining)...".format(
                    trackingLossThresholdMs,
                    escalationTimeoutMs / 1000.0
                )
            )
        }

        return WatchdogDecision(action = WatchdogAction.NONE)
    }

    private fun evaluateTrackingLost(
        latestPose: RobotPose?,
        isPoseFresh: Boolean,
        nowMs: Long,
        stateMachine: SystemStateMachine
    ): WatchdogDecision {
        if (isPoseFresh && latestPose != null && latestPose.isWithinBounds) {
            stateMachine.onMarkerReacquired()
            lastValidPoseTimestampMs = latestPose.timestampMs
            trackingLostEnteredTimestampMs = null
            return WatchdogDecision(
                action = WatchdogAction.RESUMED_NAVIGATION,
                shouldZeroMotors = false,
                shouldSendEmergencyStopBurst = false,
                remainingRecoveryMs = 0L,
                alertMessage = "ArUco marker re-acquired — resuming navigation toward Point B."
            )
        }

        val lostStartMs = trackingLostEnteredTimestampMs ?: nowMs.also {
            trackingLostEnteredTimestampMs = it
        }
        val elapsedInLostMs = (nowMs - lostStartMs).coerceAtLeast(0L)

        if (elapsedInLostMs > escalationTimeoutMs) {
            stateMachine.onReacquireTimeout()
            reset()
            return WatchdogDecision(
                action = WatchdogAction.ESCALATED_TO_EMERGENCY_STOP,
                shouldZeroMotors = true,
                shouldSendEmergencyStopBurst = true,
                remainingRecoveryMs = 0L,
                alertMessage = "EMERGENCY STOP: ArUco marker lost for >%.1fs. Motors locked ([0, 0] x3 sent).".format(
                    escalationTimeoutMs / 1000.0
                )
            )
        }

        val remainingMs = (escalationTimeoutMs - elapsedInLostMs).coerceAtLeast(0L)
        return WatchdogDecision(
            action = WatchdogAction.HOLDING_TRACKING_LOST,
            shouldZeroMotors = true,
            shouldSendEmergencyStopBurst = false,
            remainingRecoveryMs = remainingMs,
            alertMessage = "TRACKING LOST — Motors halted. Waiting for ArUco tag (%.1fs until E-Stop)...".format(
                remainingMs / 1000.0
            )
        )
    }

    companion object {
        const val DEFAULT_TRACKING_LOSS_THRESHOLD_MS = 300L
        const val DEFAULT_ESCALATION_TIMEOUT_MS = 3_000L
    }
}
