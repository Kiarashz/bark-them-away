package com.example.barkingdog

import android.graphics.Rect
import androidx.compose.ui.geometry.Rect as ComposeRect
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class CameraOverlayTest {

    @Test
    fun testMapBoundingBoxScaling() {
        val rect = Rect(100, 200, 300, 400)
        val frameWidth = 1000
        val frameHeight = 1000
        val canvasWidth = 500f
        val canvasHeight = 2000f

        // scaleX = 500 / 1000 = 0.5
        // scaleY = 2000 / 1000 = 2.0
        val composeRect = CameraOverlayMapper.mapBoundingBox(
            rect = rect,
            frameWidth = frameWidth,
            frameHeight = frameHeight,
            canvasWidth = canvasWidth,
            canvasHeight = canvasHeight
        )

        assertEquals(50f, composeRect.left, 0.01f)
        assertEquals(400f, composeRect.top, 0.01f)
        assertEquals(150f, composeRect.right, 0.01f)
        assertEquals(800f, composeRect.bottom, 0.01f)
    }

    @Test
    fun testMapBoundingBoxInvalidDimensionsReturnZero() {
        val rect = Rect(100, 100, 200, 200)

        assertEquals(
            ComposeRect.Zero,
            CameraOverlayMapper.mapBoundingBox(rect, 0, 1000, 500f, 500f)
        )
        assertEquals(
            ComposeRect.Zero,
            CameraOverlayMapper.mapBoundingBox(rect, 1000, 0, 500f, 500f)
        )
        assertEquals(
            ComposeRect.Zero,
            CameraOverlayMapper.mapBoundingBox(rect, 1000, 1000, 0f, 500f)
        )
    }

    @Test
    fun testDirectionArrowTextMapping() {
        assertEquals("⬅️ TURN LEFT", CameraOverlayMapper.getDirectionArrow(SpatialZone.LEFT))
        assertEquals("⬆️ FORWARD", CameraOverlayMapper.getDirectionArrow(SpatialZone.CENTER))
        assertEquals("➡️ TURN RIGHT", CameraOverlayMapper.getDirectionArrow(SpatialZone.RIGHT))
    }
}
