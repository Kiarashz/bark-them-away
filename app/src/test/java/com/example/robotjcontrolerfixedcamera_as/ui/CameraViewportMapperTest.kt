package com.example.robotjcontrolerfixedcamera_as.ui

import com.example.robotjcontrolerfixedcamera_as.domain.model.Point2D
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.min

class CameraViewportMapperTest {

    @Test
    fun `computeTransform preserves aspect ratio using min scale and centers viewport with symmetric offsets`() {
        val frameW = 960
        val frameH = 1280 // 3:4 portrait camera frame

        // Case 1: Split-screen viewport (wider than 3:4 -> height-constrained, horizontal pillarbox offsets)
        val splitW = 1080.0
        val splitH = 1100.0
        val splitTransform = CameraViewportMapper.computeTransform(frameW, frameH, splitW, splitH)
        val expectedSplitScale = min(splitW / frameW, splitH / frameH)
        assertEquals(expectedSplitScale, splitTransform.scale, 1e-9)
        assertEquals((splitW - frameW * expectedSplitScale) / 2.0, splitTransform.offsetX, 1e-9)
        assertEquals(0.0, splitTransform.offsetY, 1e-9)

        // Case 2: Full-screen viewport (taller than 3:4 -> width-constrained, vertical letterbox offsets)
        val fullW = 1080.0
        val fullH = 2280.0
        val fullTransform = CameraViewportMapper.computeTransform(frameW, frameH, fullW, fullH)
        val expectedFullScale = min(fullW / frameW, fullH / frameH)
        assertEquals(expectedFullScale, fullTransform.scale, 1e-9)
        assertEquals(0.0, fullTransform.offsetX, 1e-9)
        assertEquals((fullH - frameH * expectedFullScale) / 2.0, fullTransform.offsetY, 1e-9)
    }

    @Test
    fun `screenToImage and imageToScreen round-trip interior and boundary image points with zero drift`() {
        val frameW = 960
        val frameH = 1280
        val viewports = listOf(
            Pair(1080.0, 1100.0), // Split-screen normal mode
            Pair(1080.0, 2280.0), // Full-screen calibration mode (Pixel 7 Pro)
            Pair(1440.0, 3120.0)  // QHD+ full-screen mode
        )
        val sampleImagePoints = listOf(
            Point2D(0.0, 0.0),
            Point2D(960.0, 0.0),
            Point2D(960.0, 1280.0),
            Point2D(0.0, 1280.0),
            Point2D(144.0, 192.0),
            Point2D(816.0, 192.0),
            Point2D(816.0, 1088.0),
            Point2D(144.0, 1088.0),
            Point2D(480.0, 640.0)
        )

        for ((canvasW, canvasH) in viewports) {
            for (pt in sampleImagePoints) {
                val screenPt = CameraViewportMapper.imageToScreen(
                    pointPx = pt,
                    frameWidthPx = frameW,
                    frameHeightPx = frameH,
                    canvasWidthPx = canvasW,
                    canvasHeightPx = canvasH
                )
                val roundTripPt = CameraViewportMapper.screenToImage(
                    screenPt = screenPt,
                    frameWidthPx = frameW,
                    frameHeightPx = frameH,
                    canvasWidthPx = canvasW,
                    canvasHeightPx = canvasH
                )
                assertEquals(pt.x, roundTripPt.x, 1e-6)
                assertEquals(pt.y, roundTripPt.y, 1e-6)
            }
        }
    }

    @Test
    fun `calibration corners set in full-screen viewport map to identical normalized image positions in split-screen viewport`() {
        val frameW = 960
        val frameH = 1280
        val fullScreenW = 1080.0
        val fullScreenH = 2280.0
        val splitScreenW = 1080.0
        val splitScreenH = 1120.0

        // Simulate operator dragging P0..P3 onto 4 floor landmarks in full-screen calibration mode
        val fullScreenTouchPoints = listOf(
            CameraViewportMapper.imageToScreen(Point2D(150.0, 210.0), frameW, frameH, fullScreenW, fullScreenH),
            CameraViewportMapper.imageToScreen(Point2D(810.0, 220.0), frameW, frameH, fullScreenW, fullScreenH),
            CameraViewportMapper.imageToScreen(Point2D(870.0, 1090.0), frameW, frameH, fullScreenW, fullScreenH),
            CameraViewportMapper.imageToScreen(Point2D(95.0, 1080.0), frameW, frameH, fullScreenW, fullScreenH)
        )

        val savedCornersPx = fullScreenTouchPoints.map { touchPt ->
            CameraViewportMapper.screenToImage(touchPt, frameW, frameH, fullScreenW, fullScreenH)
        }

        // Project saved corners into split-screen viewport and verify normalized FIT_CENTER image coordinates match 1:1
        val splitTransform = CameraViewportMapper.computeTransform(frameW, frameH, splitScreenW, splitScreenH)
        val fullTransform = CameraViewportMapper.computeTransform(frameW, frameH, fullScreenW, fullScreenH)

        for (i in 0 until 4) {
            val fullScreenRendered = CameraViewportMapper.imageToScreen(
                savedCornersPx[i],
                frameW,
                frameH,
                fullScreenW,
                fullScreenH
            )
            val splitScreenRendered = CameraViewportMapper.imageToScreen(
                savedCornersPx[i],
                frameW,
                frameH,
                splitScreenW,
                splitScreenH
            )

            // Normalized position within the rendered FIT_CENTER camera image rectangle must be identical (0.0 px drift)
            val fullNormX = (fullScreenRendered.x - fullTransform.offsetX) / (frameW * fullTransform.scale)
            val fullNormY = (fullScreenRendered.y - fullTransform.offsetY) / (frameH * fullTransform.scale)
            val splitNormX = (splitScreenRendered.x - splitTransform.offsetX) / (frameW * splitTransform.scale)
            val splitNormY = (splitScreenRendered.y - splitTransform.offsetY) / (frameH * splitTransform.scale)

            assertEquals(fullNormX, splitNormX, 1e-9)
            assertEquals(fullNormY, splitNormY, 1e-9)

            // Re-entering full-screen calibration renders handles at the exact same full-screen pixel coordinates
            assertEquals(fullScreenTouchPoints[i].x, fullScreenRendered.x, 1e-6)
            assertEquals(fullScreenTouchPoints[i].y, fullScreenRendered.y, 1e-6)
        }
    }

    @Test
    fun `screenToImage clamps touch coordinates outside letterbox or pillarbox bars to valid image bounds`() {
        val frameW = 960
        val frameH = 1280
        val canvasW = 1080f
        val canvasH = 2280f

        val topLeftOut = CameraViewportMapper.screenToImage(-50f, -100f, frameW, frameH, canvasW, canvasH)
        assertEquals(0.0, topLeftOut.x, 1e-6)
        assertEquals(0.0, topLeftOut.y, 1e-6)

        val bottomRightOut = CameraViewportMapper.screenToImage(2000f, 3000f, frameW, frameH, canvasW, canvasH)
        assertEquals(frameW.toDouble(), bottomRightOut.x, 1e-6)
        assertEquals(frameH.toDouble(), bottomRightOut.y, 1e-6)
    }
}
