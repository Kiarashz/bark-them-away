package com.example.robotjcontrolerfixedcamera_as.homography

import com.example.robotjcontrolerfixedcamera_as.domain.model.Point2D
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.atan2

class HomographyMathTest {

    private val solver: HomographySolver = HomographyMath

    @Test
    fun `computeHomography maps 4 perspective image corners to metric floor corners`() {
        val cornersPx = listOf(
            Point2D(200.0, 300.0),   // p0: Top-Left -> (0, 0)
            Point2D(820.0, 310.0),   // p1: Top-Right -> (W, 0)
            Point2D(980.0, 1380.0),  // p2: Bottom-Right -> (W, H)
            Point2D(90.0, 1350.0)    // p3: Bottom-Left -> (0, H)
        )
        val floorW = 2.0
        val floorH = 1.5

        val calibration = solver.computeHomography(cornersPx, floorW, floorH)

        val f0 = solver.imageToFloor(cornersPx[0], calibration.matrixH)
        val f1 = solver.imageToFloor(cornersPx[1], calibration.matrixH)
        val f2 = solver.imageToFloor(cornersPx[2], calibration.matrixH)
        val f3 = solver.imageToFloor(cornersPx[3], calibration.matrixH)

        assertEquals(0.0, f0.x, 1e-6)
        assertEquals(0.0, f0.y, 1e-6)

        assertEquals(floorW, f1.x, 1e-6)
        assertEquals(0.0, f1.y, 1e-6)

        assertEquals(floorW, f2.x, 1e-6)
        assertEquals(floorH, f2.y, 1e-6)

        assertEquals(0.0, f3.x, 1e-6)
        assertEquals(floorH, f3.y, 1e-6)
    }

    @Test
    fun `floorToImage inverse projection round-trips interior floor points accurately`() {
        val cornersPx = listOf(
            Point2D(180.0, 220.0),
            Point2D(860.0, 240.0),
            Point2D(1020.0, 1420.0),
            Point2D(60.0, 1390.0)
        )
        val calibration = solver.computeHomography(cornersPx, 2.0, 1.5)

        val testFloorPoints = listOf(
            Point2D(1.0, 0.75),
            Point2D(0.35, 0.25),
            Point2D(1.75, 1.30),
            Point2D(0.0, 0.0),
            Point2D(2.0, 1.5)
        )

        for (floorPt in testFloorPoints) {
            val imagePt = solver.floorToImage(floorPt, calibration.inverseMatrixH)
            val roundTripFloor = solver.imageToFloor(imagePt, calibration.matrixH)
            assertEquals(floorPt.x, roundTripFloor.x, 1e-6)
            assertEquals(floorPt.y, roundTripFloor.y, 1e-6)
        }
    }

    @Test
    fun `transformHeading projects forward vector through H under isotropic and anisotropic scales`() {
        // 1. Isotropic scale: 400 px -> 2.0 m (0.005 m/px), 300 px -> 1.5 m (0.005 m/px)
        val isoCorners = listOf(
            Point2D(100.0, 200.0),
            Point2D(500.0, 200.0),
            Point2D(500.0, 500.0),
            Point2D(100.0, 500.0)
        )
        val isoCal = solver.computeHomography(isoCorners, 2.0, 1.5)
        val centerPx = Point2D(300.0, 350.0)

        for (angle in listOf(0.0, PI / 4.0, -PI / 2.0, 3.0 * PI / 4.0, -3.0 * PI / 4.0, PI)) {
            val floorHeading = solver.transformHeading(centerPx, angle, isoCal.matrixH)
            val angularDiff = atan2(kotlin.math.sin(angle - floorHeading), kotlin.math.cos(angle - floorHeading))
            assertEquals(0.0, angularDiff, 1e-6)
        }

        // 2. Anisotropic scale: 400 px -> 2.0 m in X (0.005 m/px), 600 px -> 1.5 m in Y (0.0025 m/px)
        val anisoCorners = listOf(
            Point2D(100.0, 200.0),
            Point2D(500.0, 200.0),
            Point2D(500.0, 800.0),
            Point2D(100.0, 800.0)
        )
        val anisoCal = solver.computeHomography(anisoCorners, 2.0, 1.5)
        // 45 degrees in image pixels (dx=1, dy=1) becomes (dx_m=0.005, dy_m=0.0025) -> atan2(1, 2)
        val expectedFloorHeading = atan2(1.0, 2.0)
        val actualFloorHeading = solver.transformHeading(centerPx, PI / 4.0, anisoCal.matrixH)
        assertEquals(expectedFloorHeading, actualFloorHeading, 1e-6)
    }

    @Test
    fun `isStrictlyConvexQuad validates convex quads and rejects self-intersecting or concave quads`() {
        val convexQuad = listOf(
            Point2D(100.0, 100.0),
            Point2D(500.0, 120.0),
            Point2D(550.0, 600.0),
            Point2D(80.0, 580.0)
        )
        assertTrue(HomographyMath.isStrictlyConvexQuad(convexQuad))

        // Self-intersecting bowtie (p1 and p2 swapped)
        val bowtieQuad = listOf(
            Point2D(100.0, 100.0),
            Point2D(550.0, 600.0),
            Point2D(500.0, 120.0),
            Point2D(80.0, 580.0)
        )
        assertFalse(HomographyMath.isStrictlyConvexQuad(bowtieQuad))

        // Concave quad (p2 pushed inside triangle p0-p1-p3)
        val concaveQuad = listOf(
            Point2D(100.0, 100.0),
            Point2D(600.0, 100.0),
            Point2D(250.0, 250.0),
            Point2D(100.0, 600.0)
        )
        assertFalse(HomographyMath.isStrictlyConvexQuad(concaveQuad))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `computeHomography throws on non-convex quadrilateral`() {
        val bowtieQuad = listOf(
            Point2D(100.0, 100.0),
            Point2D(550.0, 600.0),
            Point2D(500.0, 120.0),
            Point2D(80.0, 580.0)
        )
        solver.computeHomography(bowtieQuad, 2.0, 1.5)
    }

    @Test
    fun `dynamic recalibration updates H and projects identical pixel to updated floor coordinates`() {
        val initialQuad = listOf(
            Point2D(100.0, 100.0),
            Point2D(500.0, 100.0),
            Point2D(500.0, 400.0),
            Point2D(100.0, 400.0)
        )
        val cal1 = solver.computeHomography(initialQuad, 2.0, 1.5)
        val samplePixel = Point2D(300.0, 250.0) // Center of initial quad -> (1.0m, 0.75m)
        val pos1 = solver.imageToFloor(samplePixel, cal1.matrixH)
        assertEquals(1.0, pos1.x, 1e-6)
        assertEquals(0.75, pos1.y, 1e-6)

        // Shift quad right by 100px (simulating camera mount bump + operator recalibration)
        val shiftedQuad = initialQuad.map { Point2D(it.x + 100.0, it.y) }
        val cal2 = solver.computeHomography(shiftedQuad, 2.0, 1.5)
        val pos2 = solver.imageToFloor(samplePixel, cal2.matrixH)
        // samplePixel (x=300) is now 1/4 of the way across [200..600] -> 0.5m
        assertEquals(0.5, pos2.x, 1e-6)
        assertEquals(0.75, pos2.y, 1e-6)
    }

    @Test
    fun `isPointInsideConvexQuad accurately classifies interior, edge, vertex, and exterior points`() {
        val irregularConvexQuad = listOf(
            Point2D(120.0, 180.0),
            Point2D(780.0, 230.0),
            Point2D(890.0, 960.0),
            Point2D(80.0, 840.0)
        )

        assertTrue(HomographyMath.isPointInsideConvexQuad(Point2D(450.0, 500.0), irregularConvexQuad))
        assertTrue(HomographyMath.isPointInsideConvexQuad(Point2D(120.0, 180.0), irregularConvexQuad)) // vertex
        assertTrue(HomographyMath.isPointInsideConvexQuad(Point2D(450.0, 205.0), irregularConvexQuad)) // top edge
        assertFalse(HomographyMath.isPointInsideConvexQuad(Point2D(50.0, 500.0), irregularConvexQuad))
        assertFalse(HomographyMath.isPointInsideConvexQuad(Point2D(860.0, 200.0), irregularConvexQuad))

        // Counter-clockwise winding works identically
        assertTrue(HomographyMath.isPointInsideConvexQuad(Point2D(450.0, 500.0), irregularConvexQuad.reversed()))
        assertFalse(HomographyMath.isPointInsideConvexQuad(Point2D(50.0, 500.0), irregularConvexQuad.reversed()))
    }

    @Test
    fun `withUpdatedSafeBoundary preserves bitwise-identical matrixH and inverseMatrixH`() {
        val initialQuad = listOf(
            Point2D(100.0, 100.0),
            Point2D(500.0, 100.0),
            Point2D(500.0, 400.0),
            Point2D(100.0, 400.0)
        )
        val cal = solver.computeHomography(initialQuad, 2.0, 1.5)
        val shrunkQuad = listOf(
            Point2D(160.0, 140.0),
            Point2D(440.0, 160.0),
            Point2D(460.0, 360.0),
            Point2D(140.0, 350.0)
        )
        val updated = cal.withUpdatedSafeBoundary(shrunkQuad)

        assertTrue(cal.matrixH.contentEquals(updated.matrixH))
        assertTrue(cal.inverseMatrixH.contentEquals(updated.inverseMatrixH))
        assertEquals(shrunkQuad, updated.imageCornersPx)
        assertTrue(updated.isImagePointInSafeBoundary(Point2D(300.0, 250.0)))
        assertFalse(updated.isImagePointInSafeBoundary(Point2D(110.0, 110.0)))
    }
}
