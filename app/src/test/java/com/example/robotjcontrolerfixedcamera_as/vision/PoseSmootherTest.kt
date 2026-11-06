package com.example.robotjcontrolerfixedcamera_as.vision

import com.example.robotjcontrolerfixedcamera_as.domain.model.DetectedMarker
import com.example.robotjcontrolerfixedcamera_as.domain.model.Point2D
import kotlin.math.PI
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PoseSmootherTest {

    @Test
    fun `first observation passes through without lag`() {
        val smoother = PoseSmoother(alpha = 0.5)
        val initial = Point2D(120.0, 340.0)

        val result = smoother.smoothPoint(initial)

        assertEquals(120.0, result.x, 1e-6)
        assertEquals(340.0, result.y, 1e-6)
    }

    @Test
    fun `subsequent 2D points apply EMA interpolation`() {
        val smoother = PoseSmoother(alpha = 0.5)
        smoother.smoothPoint(Point2D(100.0, 200.0))

        val step1 = smoother.smoothPoint(Point2D(200.0, 400.0))
        assertEquals(150.0, step1.x, 1e-6)
        assertEquals(300.0, step1.y, 1e-6)

        val step2 = smoother.smoothPoint(Point2D(200.0, 400.0))
        assertEquals(175.0, step2.x, 1e-6)
        assertEquals(350.0, step2.y, 1e-6)
    }

    @Test
    fun `smoothAngle interpolates across +PI and -PI boundary via shortest arc`() {
        val smoother = PoseSmoother(alpha = 0.5)
        // Start at +170 deg (+170 * PI / 180)
        val deg170 = Math.toRadians(170.0)
        // Step across ±180 boundary to -170 deg (-170 * PI / 180)
        val degMinus170 = Math.toRadians(-170.0)

        smoother.smoothAngle(deg170)
        val midpoint = smoother.smoothAngle(degMinus170)

        // Shortest arc between +170° and -170° is 20° across ±180°, so midpoint must be ±180° (|angle| == π)
        assertEquals(PI, abs(midpoint), 1e-5)
    }

    @Test
    fun `smoothMarker resets filter when marker ID changes`() {
        val smoother = PoseSmoother(alpha = 0.3)
        val corners1 = listOf(
            Point2D(0.0, 0.0),
            Point2D(10.0, 0.0),
            Point2D(10.0, 10.0),
            Point2D(0.0, 10.0)
        )
        val corners2 = listOf(
            Point2D(500.0, 500.0),
            Point2D(510.0, 500.0),
            Point2D(510.0, 510.0),
            Point2D(500.0, 510.0)
        )

        val marker1 = DetectedMarker(
            id = 1,
            cornersPx = corners1,
            centroidPx = Point2D(5.0, 5.0),
            headingRadPx = 0.0,
            timestampMs = 100L,
            detectionLatencyMs = 8L
        )
        val marker2 = DetectedMarker(
            id = 2,
            cornersPx = corners2,
            centroidPx = Point2D(505.0, 505.0),
            headingRadPx = 1.0,
            timestampMs = 133L,
            detectionLatencyMs = 8L
        )

        smoother.smoothMarker(marker1)
        val smoothed2 = smoother.smoothMarker(marker2)

        // Because marker ID changed from 1 to 2, filter resets and jumps directly to marker2's pose
        assertEquals(505.0, smoothed2.centroidPx.x, 1e-6)
        assertEquals(505.0, smoothed2.centroidPx.y, 1e-6)
        assertTrue(abs(smoothed2.headingRadPx - 1.0) < 1e-6)
    }
}
