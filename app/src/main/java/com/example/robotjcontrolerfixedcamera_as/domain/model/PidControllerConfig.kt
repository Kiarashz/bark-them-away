package com.example.robotjcontrolerfixedcamera_as.domain.model

/**
 * Tunable parameters for the 20 Hz closed-loop steering and speed profile controller.
 */
data class PidControllerConfig(
    /** Proportional heading gain (default 45.0) */
    val kp: Double = 45.0,
    /** Integral heading gain (default 2.0) */
    val ki: Double = 2.0,
    /** Derivative heading gain (default 8.0) */
    val kd: Double = 8.0,
    /** Cross-track perpendicular error gain K_ct (default 25.0) */
    val kCrossTrack: Double = 25.0,
    /** Anti-windup clamp ceiling (default 30.0 PWM units) */
    val maxIntegralEffort: Double = 30.0,
    /** Base forward effort percentage V_cruise (default 70, range 20..100) */
    val cruiseSpeedPwm: Int = 70,
    /** Heading-based deceleration coefficient k_turn (default 0.8) */
    val turnSlowdownFactor: Double = 0.8,
    /** Heading error above which robot pivots in place (90° = π/2) */
    val pivotEnterThresholdRad: Double = Math.PI / 2,
    /** Heading error below which robot resumes forward motion (20° = π/9) */
    val pivotExitThresholdRad: Double = Math.PI / 9
) {
    init {
        require(cruiseSpeedPwm in MIN_CRUISE_SPEED_PWM..MAX_CRUISE_SPEED_PWM) {
            "cruiseSpeedPwm ($cruiseSpeedPwm) must be in $MIN_CRUISE_SPEED_PWM..$MAX_CRUISE_SPEED_PWM"
        }
        require(maxIntegralEffort >= 0.0) {
            "maxIntegralEffort ($maxIntegralEffort) must be >= 0.0"
        }
        require(pivotExitThresholdRad <= pivotEnterThresholdRad) {
            "pivotExitThresholdRad ($pivotExitThresholdRad) must be <= pivotEnterThresholdRad ($pivotEnterThresholdRad)"
        }
    }

    companion object {
        const val MIN_CRUISE_SPEED_PWM = 20
        const val MAX_CRUISE_SPEED_PWM = 100
    }
}
