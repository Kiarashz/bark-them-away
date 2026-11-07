package com.example.robotjcontrolerfixedcamera_as.control

import com.example.robotjcontrolerfixedcamera_as.domain.model.NavigationWaypoints
import com.example.robotjcontrolerfixedcamera_as.domain.model.PidControllerConfig
import com.example.robotjcontrolerfixedcamera_as.domain.model.Point2D
import com.example.robotjcontrolerfixedcamera_as.domain.model.RobotPose
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI

class PidMotionControllerTest {

    private fun createPose(
        x: Double,
        y: Double,
        headingRadFloor: Double,
        timestampMs: Long = 1000L
    ): RobotPose {
        return RobotPose(
            positionMeters = Point2D(x, y),
            normalizedPosition = Point2D(x / 2.0, y / 1.5),
            headingRadFloor = headingRadFloor,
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
    fun `heading error zero and aligned on AB drives straight with equal left and right PWM`() {
        val config = PidControllerConfig(
            kp = 45.0,
            ki = 0.0,
            kd = 0.0,
            kCrossTrack = 25.0,
            cruiseSpeedPwm = 70
        )
        val controller = PidMotionController(config)
        val waypoints = NavigationWaypoints(
            pointAMeters = Point2D(0.2, 0.5),
            pointBMeters = Point2D(1.8, 0.5),
            toleranceRadiusMeters = 0.05,
            rampDistanceMeters = 0.30
        )

        val pose = createPose(x = 0.5, y = 0.5, headingRadFloor = 0.0)
        val step = controller.computeControlStep(pose, waypoints, dtSeconds = 0.05)

        assertEquals(0.0, step.headingErrorRad, 1e-6)
        assertEquals(0.0, step.crossTrackErrorMeters, 1e-6)
        assertFalse(step.isPivotingInPlace)
        assertFalse(step.isArrived)
        assertEquals(70, step.motorCommand.leftPwm)
        assertEquals(70, step.motorCommand.rightPwm)
    }

    @Test
    fun `positive and negative heading errors produce theoretical differential PWM steering`() {
        val config = PidControllerConfig(
            kp = 40.0,
            ki = 0.0,
            kd = 0.0,
            kCrossTrack = 0.0,
            cruiseSpeedPwm = 70,
            turnSlowdownFactor = 0.8
        )
        val controller = PidMotionController(config)
        val waypoints = NavigationWaypoints(
            pointAMeters = Point2D(0.0, 0.5),
            pointBMeters = Point2D(1.5, 0.5)
        )

        // Case 1: Robot heading is -45 deg (-PI/4, pointing up-right), desired is 0 (right)
        // -> deltaTheta = +PI/4 (+45 deg clockwise in top-down floor coords) -> right turn (leftPwm > rightPwm)
        val posePositiveError = createPose(x = 0.5, y = 0.5, headingRadFloor = -PI / 4.0)
        val stepPos = controller.computeControlStep(posePositiveError, waypoints, dtSeconds = 0.05)

        assertEquals(45.0, stepPos.headingErrorDeg, 1e-4)
        assertFalse(stepPos.isPivotingInPlace)
        assertTrue(
            "Expected leftPwm > rightPwm for clockwise (+45 deg) right turn, got L=${stepPos.motorCommand.leftPwm}, R=${stepPos.motorCommand.rightPwm}",
            stepPos.motorCommand.leftPwm > stepPos.motorCommand.rightPwm
        )

        controller.reset()

        // Case 2: Robot heading is +30 deg (+PI/6, pointing down-right), desired is 0 (right)
        // -> deltaTheta = -PI/6 (-30 deg counter-clockwise in top-down floor coords) -> left turn (leftPwm < rightPwm)
        val poseNegativeError = createPose(x = 0.5, y = 0.5, headingRadFloor = PI / 6.0)
        val stepNeg = controller.computeControlStep(poseNegativeError, waypoints, dtSeconds = 0.05)

        assertEquals(-30.0, stepNeg.headingErrorDeg, 1e-4)
        assertFalse(stepNeg.isPivotingInPlace)
        assertTrue(
            "Expected leftPwm < rightPwm for counter-clockwise (-30 deg) left turn, got L=${stepNeg.motorCommand.leftPwm}, R=${stepNeg.motorCommand.rightPwm}",
            stepNeg.motorCommand.leftPwm < stepNeg.motorCommand.rightPwm
        )
    }

    @Test
    fun `cross-track error steers robot back onto segment AB when parallel to path`() {
        val config = PidControllerConfig(
            kp = 0.0,
            ki = 0.0,
            kd = 0.0,
            kCrossTrack = 50.0,
            cruiseSpeedPwm = 60
        )
        val controller = PidMotionController(config)
        // Path from (0.2, 0.5) to (1.8, 0.5) along +X axis
        val waypoints = NavigationWaypoints(
            pointAMeters = Point2D(0.2, 0.5),
            pointBMeters = Point2D(1.8, 0.5)
        )

        // Robot is at (1.0, 0.3) -> 0.20 m off path (to the left/top of segment y=0.5), pointing at desired heading
        val desiredHeading = Point2D(1.0, 0.3).angleTo(Point2D(1.8, 0.5))
        val pose = createPose(x = 1.0, y = 0.3, headingRadFloor = desiredHeading)
        val step = controller.computeControlStep(pose, waypoints, dtSeconds = 0.05)

        assertEquals(0.20, kotlin.math.abs(step.crossTrackErrorMeters), 1e-4)
        // Robot is at y=0.3 (left of segment y=0.5), needs clockwise right turn (omega > 0 -> leftPwm > rightPwm) to return to y=0.5
        assertTrue("Expected positive steering omega to return toward y=0.5", step.omega > 0.0)
        assertTrue(step.motorCommand.leftPwm > step.motorCommand.rightPwm)
    }

    @Test
    fun `integral anti-windup clamps accumulated integral effort to plus or minus 30 PWM`() {
        val config = PidControllerConfig(
            kp = 0.0,
            ki = 100.0, // High Ki to trigger saturation quickly
            kd = 0.0,
            kCrossTrack = 0.0,
            maxIntegralEffort = 30.0,
            cruiseSpeedPwm = 50
        )
        val controller = PidMotionController(config)
        val waypoints = NavigationWaypoints(
            pointAMeters = Point2D(0.2, 0.5),
            pointBMeters = Point2D(1.8, 0.5)
        )
        // Heading error = +45 deg (PI/4)
        val pose = createPose(x = 0.5, y = 0.5, headingRadFloor = -PI / 4.0)

        var lastStep = controller.computeControlStep(pose, waypoints, dtSeconds = 0.5)
        repeat(20) {
            lastStep = controller.computeControlStep(pose, waypoints, dtSeconds = 0.5)
        }

        // Since kp=0, kd=0, kct=0, omega is purely the integral effort, which must be clamped at +30.0
        assertEquals(30.0, lastStep.integralEffort, 1e-5)
        assertEquals(30.0, lastStep.omega, 1e-5)
    }

    @Test
    fun `pivot-in-place mode activates above 90 degrees and stays active until error drops to or below 20 degrees`() {
        val config = PidControllerConfig(
            kp = 45.0,
            ki = 0.0,
            kd = 0.0,
            kCrossTrack = 0.0,
            cruiseSpeedPwm = 70
        )
        val controller = PidMotionController(config)
        val waypoints = NavigationWaypoints(
            pointAMeters = Point2D(0.2, 0.5),
            pointBMeters = Point2D(1.8, 0.5)
        )

        // 1. Heading error = +120 deg (> 90 deg) -> enters pivot-in-place (V_target = 0, PWM_L = -PWM_R, clockwise turn)
        val pose120 = createPose(x = 0.5, y = 0.5, headingRadFloor = -2.0 * PI / 3.0)
        val step120 = controller.computeControlStep(pose120, waypoints, dtSeconds = 0.05)
        assertTrue(step120.isPivotingInPlace)
        assertEquals(0.0, step120.targetForwardSpeed, 1e-6)
        assertEquals(-step120.motorCommand.leftPwm, step120.motorCommand.rightPwm)
        assertTrue(step120.motorCommand.leftPwm > 0)

        // 2. Heading error reduces to 45 deg (between 20 and 90 deg) -> remains in pivot-in-place due to hysteresis
        val pose45 = createPose(x = 0.5, y = 0.5, headingRadFloor = -PI / 4.0)
        val step45 = controller.computeControlStep(pose45, waypoints, dtSeconds = 0.05)
        assertTrue("Expected pivot hysteresis to remain active at 45 deg", step45.isPivotingInPlace)
        assertEquals(0.0, step45.targetForwardSpeed, 1e-6)

        // 3. Heading error reduces to 15 deg (<= 20 deg) -> exits pivot-in-place and resumes forward motion
        val pose15 = createPose(x = 0.5, y = 0.5, headingRadFloor = -Math.toRadians(15.0))
        val step15 = controller.computeControlStep(pose15, waypoints, dtSeconds = 0.05)
        assertFalse("Expected pivot mode to exit at 15 deg", step15.isPivotingInPlace)
        assertTrue("Expected positive forward speed after exiting pivot", step15.targetForwardSpeed > 0.0)
    }

    @Test
    fun `approach deceleration ramp scales forward speed down smoothly inside rampDistanceMeters`() {
        val config = PidControllerConfig(
            kp = 45.0,
            ki = 0.0,
            kd = 0.0,
            kCrossTrack = 0.0,
            cruiseSpeedPwm = 80
        )
        val controller = PidMotionController(config)
        val waypoints = NavigationWaypoints(
            pointAMeters = Point2D(0.2, 0.5),
            pointBMeters = Point2D(1.5, 0.5),
            toleranceRadiusMeters = 0.05,
            rampDistanceMeters = 0.40
        )

        // Distance d = 0.20 m = half of D_ramp (0.40 m), perfectly aligned (deltaTheta = 0)
        // V_target = min(80, 80 * (0.20 / 0.40)) = 40
        val poseHalfRamp = createPose(x = 1.3, y = 0.5, headingRadFloor = 0.0)
        val step = controller.computeControlStep(poseHalfRamp, waypoints, dtSeconds = 0.05)

        assertEquals(0.20, step.distanceToTargetMeters, 1e-5)
        assertEquals(40.0, step.targetForwardSpeed, 1e-4)
        assertEquals(40, step.motorCommand.leftPwm)
        assertEquals(40, step.motorCommand.rightPwm)
    }

    @Test
    fun `differential motor PWM outputs are strictly clamped to -100 to +100`() {
        val config = PidControllerConfig(
            kp = 200.0, // Huge gain to exceed 100
            ki = 0.0,
            kd = 0.0,
            kCrossTrack = 100.0,
            cruiseSpeedPwm = 90
        )
        val controller = PidMotionController(config)
        val waypoints = NavigationWaypoints(
            pointAMeters = Point2D(0.0, 0.5),
            pointBMeters = Point2D(1.5, 0.5)
        )

        val pose = createPose(x = 0.5, y = 0.1, headingRadFloor = -PI / 3.0)
        val step = controller.computeControlStep(pose, waypoints, dtSeconds = 0.05)

        assertTrue(step.motorCommand.leftPwm in -100..100)
        assertTrue(step.motorCommand.rightPwm in -100..100)
        assertEquals(100, step.motorCommand.leftPwm)
        assertEquals(-100, step.motorCommand.rightPwm)
    }

    @Test
    fun `3 consecutive ticks within toleranceRadiusMeters confirms ARRIVED and commands zero PWM`() {
        val config = PidControllerConfig()
        val controller = PidMotionController(config)
        val waypoints = NavigationWaypoints(
            pointAMeters = Point2D(0.2, 0.5),
            pointBMeters = Point2D(1.5, 0.5),
            toleranceRadiusMeters = 0.05
        )

        // Pose within 3 cm (0.03 m <= 0.05 m) of Point B
        val nearTargetPose = createPose(x = 1.47, y = 0.5, headingRadFloor = 0.0)

        // Tick 1: inside tolerance, consecutiveTicks = 1 -> not yet arrived
        val step1 = controller.computeControlStep(nearTargetPose, waypoints, dtSeconds = 0.05)
        assertEquals(1, step1.consecutiveArrivalTicks)
        assertFalse(step1.isArrived)
        assertEquals(0, step1.motorCommand.leftPwm)
        assertEquals(0, step1.motorCommand.rightPwm)

        // Tick 2: inside tolerance, consecutiveTicks = 2 -> not yet arrived
        val step2 = controller.computeControlStep(nearTargetPose, waypoints, dtSeconds = 0.05)
        assertEquals(2, step2.consecutiveArrivalTicks)
        assertFalse(step2.isArrived)

        // Tick 3: inside tolerance, consecutiveTicks = 3 -> ARRIVED confirmed!
        val step3 = controller.computeControlStep(nearTargetPose, waypoints, dtSeconds = 0.05)
        assertEquals(3, step3.consecutiveArrivalTicks)
        assertTrue(step3.isArrived)
        assertEquals(0, step3.motorCommand.leftPwm)
        assertEquals(0, step3.motorCommand.rightPwm)
    }

    @Test
    fun `overshoot after 2 ticks resets consecutiveArrivalTicks and dynamically recomputes steering`() {
        val config = PidControllerConfig()
        val controller = PidMotionController(config)
        val waypoints = NavigationWaypoints(
            pointAMeters = Point2D(0.2, 0.5),
            pointBMeters = Point2D(1.5, 0.5),
            toleranceRadiusMeters = 0.05
        )

        val insidePose = createPose(x = 1.48, y = 0.5, headingRadFloor = 0.0)
        val overshootPose = createPose(x = 1.60, y = 0.5, headingRadFloor = 0.0)

        controller.computeControlStep(insidePose, waypoints, dtSeconds = 0.05)
        val step2 = controller.computeControlStep(insidePose, waypoints, dtSeconds = 0.05)
        assertEquals(2, step2.consecutiveArrivalTicks)

        // Momentum carries robot to x=1.60 (0.10 m past Point B, facing away by 180 deg)
        val stepOvershoot = controller.computeControlStep(overshootPose, waypoints, dtSeconds = 0.05)
        assertEquals(0, stepOvershoot.consecutiveArrivalTicks)
        assertFalse(stepOvershoot.isArrived)
        assertTrue(stepOvershoot.isPivotingInPlace)
    }
}
