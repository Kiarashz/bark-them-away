package com.example.robotjcontrolerfixedcamera_as.control

import com.example.robotjcontrolerfixedcamera_as.domain.model.MotorCommand
import com.example.robotjcontrolerfixedcamera_as.domain.model.NavigationWaypoints
import com.example.robotjcontrolerfixedcamera_as.domain.model.PidControllerConfig
import com.example.robotjcontrolerfixedcamera_as.domain.model.Point2D
import com.example.robotjcontrolerfixedcamera_as.domain.model.RobotPose
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Snapshot of a single 20 Hz closed-loop PID + Cross-Track control step evaluation.
 */
data class PidControlStepResult(
    val motorCommand: MotorCommand,
    val distanceToTargetMeters: Double,
    val headingErrorRad: Double,
    val headingErrorDeg: Double,
    val crossTrackErrorMeters: Double,
    val omega: Double,
    val integralEffort: Double,
    val targetForwardSpeed: Double,
    val isPivotingInPlace: Boolean,
    val consecutiveArrivalTicks: Int,
    val isArrived: Boolean
)

/**
 * 20 Hz closed-loop trajectory controller operating strictly in homography-projected
 * metric ground coordinates (x, y, θ_floor) per Constitution Principle III and FR-016..FR-018.
 *
 * Implements:
 * - Normalized ground-plane heading error Δθ ∈ [-π, π]
 * - Signed perpendicular cross-track error e(t) relative to segment A -> B
 * - PID + Cross-Track steering ω(t) with integral anti-windup clamping (±30% PWM default)
 * - Pivot-in-place hysteresis when |Δθ| > 90° until |Δθ| <= 20°
 * - Turn-dependent cruise slowdown and approach distance deceleration ramp (D_ramp)
 * - 3-consecutive-tick arrival confirmation within R_target
 */
class PidMotionController(
    var config: PidControllerConfig = PidControllerConfig()
) {
    private var integralSumRadSec: Double = 0.0
    private var previousHeadingErrorRad: Double? = null
    private var isPivoting: Boolean = false
    private var consecutiveTicksAtTarget: Int = 0

    @Synchronized
    fun reset() {
        integralSumRadSec = 0.0
        previousHeadingErrorRad = null
        isPivoting = false
        consecutiveTicksAtTarget = 0
    }

    /**
     * Evaluates one control tick at timestep [dtSeconds] (nominal 0.05 s for 20 Hz).
     */
    @Synchronized
    fun computeControlStep(
        pose: RobotPose,
        waypoints: NavigationWaypoints,
        dtSeconds: Double = DEFAULT_DT_SECONDS,
        timestampMs: Long = pose.timestampMs,
        requiredArrivalTicks: Int = REQUIRED_ARRIVAL_TICKS
    ): PidControlStepResult {
        val targetB = waypoints.pointBMeters
            ?: return PidControlStepResult(
                motorCommand = MotorCommand.stop(timestampMs),
                distanceToTargetMeters = 0.0,
                headingErrorRad = 0.0,
                headingErrorDeg = 0.0,
                crossTrackErrorMeters = 0.0,
                omega = 0.0,
                integralEffort = 0.0,
                targetForwardSpeed = 0.0,
                isPivotingInPlace = false,
                consecutiveArrivalTicks = 0,
                isArrived = false
            )
        val originA = waypoints.pointAMeters ?: pose.positionMeters
        val safeDt = dtSeconds.coerceIn(1e-4, 1.0)

        val currentPos = pose.positionMeters
        val distanceToTarget = currentPos.distanceTo(targetB)

        // Desired heading vector toward Point B and normalized heading error in [-pi, pi]
        val desiredHeadingRad = currentPos.angleTo(targetB)
        val headingErrorRad = normalizeAngleRad(desiredHeadingRad - pose.headingRadFloor)
        val headingErrorDeg = Math.toDegrees(headingErrorRad)

        // Signed perpendicular cross-track error e(t) relative to segment A -> B
        val crossTrackErrorMeters = computeSignedCrossTrackError(
            position = currentPos,
            pointA = originA,
            pointB = targetB
        )

        // Check arrival threshold R_target (requires 3 consecutive ticks per FR-018)
        if (distanceToTarget <= waypoints.toleranceRadiusMeters) {
            consecutiveTicksAtTarget += 1
            isPivoting = false
            previousHeadingErrorRad = headingErrorRad
            val arrived = consecutiveTicksAtTarget >= requiredArrivalTicks
            return PidControlStepResult(
                motorCommand = MotorCommand.stop(timestampMs),
                distanceToTargetMeters = distanceToTarget,
                headingErrorRad = headingErrorRad,
                headingErrorDeg = headingErrorDeg,
                crossTrackErrorMeters = crossTrackErrorMeters,
                omega = 0.0,
                integralEffort = integralSumRadSec * config.ki,
                targetForwardSpeed = 0.0,
                isPivotingInPlace = false,
                consecutiveArrivalTicks = consecutiveTicksAtTarget,
                isArrived = arrived
            )
        } else {
            consecutiveTicksAtTarget = 0
        }

        // Pivot-in-place hysteresis guard (FR-017 / Section 5.3):
        // Enter pivot if |Δθ| > 90°; remain in pivot until |Δθ| <= 20°
        val absHeadingError = abs(headingErrorRad)
        isPivoting = when {
            absHeadingError > config.pivotEnterThresholdRad -> true
            isPivoting && absHeadingError > config.pivotExitThresholdRad -> true
            else -> false
        }

        // Accumulate integral error with anti-windup clamping (±maxIntegralEffort PWM units)
        integralSumRadSec += headingErrorRad * safeDt
        val unclampedIntegralEffort = config.ki * integralSumRadSec
        val clampedIntegralEffort = if (config.maxIntegralEffort > 0.0) {
            unclampedIntegralEffort.coerceIn(-config.maxIntegralEffort, config.maxIntegralEffort)
        } else {
            0.0
        }
        if (config.ki > 1e-9) {
            integralSumRadSec = clampedIntegralEffort / config.ki
        }

        // Derivative term on heading error
        val derivativeRadPerSec = previousHeadingErrorRad?.let { prev ->
            normalizeAngleRad(headingErrorRad - prev) / safeDt
        } ?: 0.0
        previousHeadingErrorRad = headingErrorRad

        // Suppress cross-track lateral correction while pivoting in place
        val activeCrossTrackTerm = if (isPivoting) {
            0.0
        } else {
            config.kCrossTrack * crossTrackErrorMeters
        }

        // Steering command ω(t) = Kp*Δθ + Ki*∫Δθdt + Kd*(dΔθ/dt) + Kct*e(t)
        val omega = (config.kp * headingErrorRad) +
            clampedIntegralEffort +
            (config.kd * derivativeRadPerSec) +
            activeCrossTrackTerm

        // Forward velocity scaling profile (FR-NAV-04 / FR-017)
        val cruiseSpeed = config.cruiseSpeedPwm.toDouble()
        val targetForwardSpeed = if (isPivoting) {
            0.0
        } else {
            val turnScale = max(0.2, 1.0 - config.turnSlowdownFactor * (absHeadingError / PI))
            val steerSpeed = cruiseSpeed * turnScale
            val rampSpeed = if (waypoints.rampDistanceMeters > 1e-6) {
                cruiseSpeed * (distanceToTarget / waypoints.rampDistanceMeters)
            } else {
                cruiseSpeed
            }
            min(steerSpeed, rampSpeed).coerceAtLeast(MIN_APPROACH_SPEED_PWM)
        }

        // Differential motor PWM mapping in top-down floor coordinates (+x right, +y down):
        // Positive angle increment (Δθ > 0, ω > 0) is a clockwise (right) turn,
        // which requires the left wheel to drive faster than the right wheel:
        // PWM_L = clamp(V_target + ω), PWM_R = clamp(V_target - ω)
        val rawLeftPwm = (targetForwardSpeed + omega).roundToInt()
        val rawRightPwm = (targetForwardSpeed - omega).roundToInt()

        val motorCommand = MotorCommand(
            leftPwm = rawLeftPwm,
            rightPwm = rawRightPwm,
            timestampMs = timestampMs
        )

        return PidControlStepResult(
            motorCommand = motorCommand,
            distanceToTargetMeters = distanceToTarget,
            headingErrorRad = headingErrorRad,
            headingErrorDeg = headingErrorDeg,
            crossTrackErrorMeters = crossTrackErrorMeters,
            omega = omega,
            integralEffort = clampedIntegralEffort,
            targetForwardSpeed = targetForwardSpeed,
            isPivotingInPlace = isPivoting,
            consecutiveArrivalTicks = consecutiveTicksAtTarget,
            isArrived = false
        )
    }

    companion object {
        const val DEFAULT_DT_SECONDS = 0.05 // 20 Hz control tick
        const val REQUIRED_ARRIVAL_TICKS = 3
        private const val MIN_APPROACH_SPEED_PWM = 12.0

        /**
         * Wraps an arbitrary angle in radians into the principal interval [-π, π].
         */
        fun normalizeAngleRad(angleRad: Double): Double =
            atan2(sin(angleRad), cos(angleRad))

        /**
         * Computes the signed perpendicular distance in meters from [position] to line segment [pointA] -> [pointB].
         * Positive when [position] is to the left of directed vector A -> B (in screen/floor coordinates where
         * steering towards the line requires a positive angle increment Δθ > 0).
         */
        fun computeSignedCrossTrackError(
            position: Point2D,
            pointA: Point2D,
            pointB: Point2D
        ): Double {
            val abx = pointB.x - pointA.x
            val aby = pointB.y - pointA.y
            val abLen = hypot(abx, aby)
            if (abLen < 1e-6) return 0.0

            val apx = position.x - pointA.x
            val apy = position.y - pointA.y

            // 2D cross product (AB x AP) / |AB|:
            // If AB is along +X (abx > 0, aby = 0) and robot is at y < pointA.y (apy < 0),
            // then robot needs to steer towards +Y (positive angle), so crossTrackError > 0:
            // -(abx * apy - aby * apx) / abLen
            return -(abx * apy - aby * apx) / abLen
        }
    }
}
