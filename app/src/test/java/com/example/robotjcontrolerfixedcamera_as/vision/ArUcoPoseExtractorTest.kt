package com.example.robotjcontrolerfixedcamera_as.vision

import com.example.robotjcontrolerfixedcamera_as.domain.model.Point2D
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Test

class ArUcoPoseExtractorTest {

    @Test
    fun `computeCentroid returns exact center for axis-aligned square marker`() {
        val corners = listOf(
            Point2D(100.0, 200.0), // c0 top-left
            Point2D(200.0, 200.0), // c1 top-right
            Point2D(200.0, 300.0), // c2 bottom-right
            Point2D(100.0, 300.0)  // c3 bottom-left
        )

        val centroid = ArUcoPoseExtractor.computeCentroid(corners)

        assertEquals(150.0, centroid.x, 1e-6)
        assertEquals(250.0, centroid.y, 1e-6)
    }

    @Test
    fun `computeHeadingRadPx returns zero when top edge points along positive X axis`() {
        val corners = listOf(
            Point2D(10.0, 50.0),
            Point2D(90.0, 50.0),
            Point2D(90.0, 130.0),
            Point2D(10.0, 130.0)
        )

        val heading = ArUcoPoseExtractor.computeHeadingRadPx(corners)

        assertEquals(0.0, heading, 1e-6)
    }

    @Test
    fun `computeHeadingRadPx returns +PI over 2 when top edge points along positive Y axis`() {
        val corners = listOf(
            Point2D(100.0, 100.0), // c0
            Point2D(100.0, 180.0), // c1
            Point2D(20.0, 180.0),  // c2
            Point2D(20.0, 100.0)   // c3
        )

        val heading = ArUcoPoseExtractor.computeHeadingRadPx(corners)

        assertEquals(PI / 2.0, heading, 1e-6)
    }

    @Test
    fun `computeHeadingRadPx returns -PI over 4 for -45 degree rotated marker`() {
        val angle = -PI / 4.0
        val length = 60.0
        val c0 = Point2D(300.0, 400.0)
        val c1 = Point2D(c0.x + length * cos(angle), c0.y + length * sin(angle))
        val c2 = Point2D(c1.x - length * sin(angle), c1.y + length * cos(angle))
        val c3 = Point2D(c0.x - length * sin(angle), c0.y + length * cos(angle))

        val marker = ArUcoPoseExtractor.extractDetectedMarker(
            id = 7,
            cornersPx = listOf(c0, c1, c2, c3),
            timestampMs = 1234L,
            detectionLatencyMs = 14L,
            frameWidthPx = 1080,
            frameHeightPx = 1920
        )

        assertEquals(7, marker.id)
        assertEquals(angle, marker.headingRadPx, 1e-6)
        assertEquals(1234L, marker.timestampMs)
        assertEquals(14L, marker.detectionLatencyMs)
        assertEquals(1080, marker.frameWidthPx)
        assertEquals(1920, marker.frameHeightPx)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `extractDetectedMarker rejects fewer than 4 corners`() {
        ArUcoPoseExtractor.extractDetectedMarker(
            id = 1,
            cornersPx = listOf(Point2D(0.0, 0.0), Point2D(1.0, 1.0), Point2D(2.0, 2.0)),
            timestampMs = 100L,
            detectionLatencyMs = 5L
        )
    }

    @Test
    fun `rotatePointToUpright transforms 90 degree clockwise sensor coordinates accurately`() {
        // Raw landscape sensor 1920x1080 rotated 90 deg CW -> upright 1080x1920
        val bottomLeftRaw = Point2D(0.0, 1079.0)
        val upright = ArUcoPoseExtractor.rotatePointToUpright(
            pointPx = bottomLeftRaw,
            rawWidth = 1920,
            rawHeight = 1080,
            rotationDegrees = 90
        )

        assertEquals(0.0, upright.x, 1e-6)
        assertEquals(0.0, upright.y, 1e-6)
    }
}
