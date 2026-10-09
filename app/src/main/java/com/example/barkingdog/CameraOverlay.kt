package com.example.barkingdog

import android.graphics.Rect
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect as ComposeRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

object CameraOverlayMapper {
    /**
     * Maps ML Kit bounding box coordinates in frame dimensions (width x height)
     * to Compose Canvas dimensions (canvasWidth x canvasHeight).
     */
    fun mapBoundingBox(
        rect: Rect,
        frameWidth: Int,
        frameHeight: Int,
        canvasWidth: Float,
        canvasHeight: Float
    ): ComposeRect {
        if (frameWidth <= 0 || frameHeight <= 0 || canvasWidth <= 0f || canvasHeight <= 0f) {
            return ComposeRect.Zero
        }
        val scaleX = canvasWidth / frameWidth.toFloat()
        val scaleY = canvasHeight / frameHeight.toFloat()
        return ComposeRect(
            left = rect.left * scaleX,
            top = rect.top * scaleY,
            right = rect.right * scaleX,
            bottom = rect.bottom * scaleY
        )
    }

    /**
     * Returns directional indicator arrow and description for a spatial zone.
     */
    fun getDirectionArrow(zone: SpatialZone): String {
        return when (zone) {
            SpatialZone.LEFT -> "⬅️ TURN LEFT"
            SpatialZone.CENTER -> "⬆️ FORWARD"
            SpatialZone.RIGHT -> "➡️ TURN RIGHT"
        }
    }
}

@Composable
fun CameraOverlay(
    detectedCat: DetectedCat?,
    modifier: Modifier = Modifier,
    boxColor: Color = Color.Green,
    textColor: Color = Color.White
) {
    val textMeasurer = rememberTextMeasurer()

    Canvas(modifier = modifier.fillMaxSize()) {
        if (detectedCat == null) return@Canvas

        val canvasWidth = size.width
        val canvasHeight = size.height

        val composeRect = CameraOverlayMapper.mapBoundingBox(
            rect = detectedCat.boundingBox,
            frameWidth = detectedCat.frameWidth,
            frameHeight = detectedCat.frameHeight,
            canvasWidth = canvasWidth,
            canvasHeight = canvasHeight
        )

        if (composeRect == ComposeRect.Zero) return@Canvas

        // Draw Bounding Box Rectangle
        drawRect(
            color = boxColor,
            topLeft = Offset(composeRect.left, composeRect.top),
            size = Size(composeRect.width, composeRect.height),
            style = Stroke(width = 4.dp.toPx())
        )

        // Label Text Formatting: "Cat (XX%) ⬅️ TURN LEFT"
        val confidencePercent = (detectedCat.confidence * 100).toInt()
        val arrow = CameraOverlayMapper.getDirectionArrow(detectedCat.zone)
        val labelText = "Cat ($confidencePercent%) $arrow"

        val textLayoutResult = textMeasurer.measure(
            text = labelText,
            style = TextStyle(
                color = textColor,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold
            )
        )

        val textPadding = 8.dp.toPx()
        val backgroundTop = (composeRect.top - textLayoutResult.size.height - textPadding * 2).coerceAtLeast(0f)
        val backgroundLeft = composeRect.left

        // Label Background Rect
        drawRect(
            color = boxColor.copy(alpha = 0.85f),
            topLeft = Offset(backgroundLeft, backgroundTop),
            size = Size(
                width = textLayoutResult.size.width + textPadding * 2,
                height = textLayoutResult.size.height + textPadding * 2
            )
        )

        // Draw Label Text
        drawText(
            textLayoutResult = textLayoutResult,
            topLeft = Offset(backgroundLeft + textPadding, backgroundTop + textPadding)
        )
    }
}
