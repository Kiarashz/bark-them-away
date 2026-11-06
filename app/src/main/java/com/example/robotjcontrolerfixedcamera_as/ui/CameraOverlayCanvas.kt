package com.example.robotjcontrolerfixedcamera_as.ui

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import com.example.robotjcontrolerfixedcamera_as.domain.model.DetectedMarker
import com.example.robotjcontrolerfixedcamera_as.domain.model.Point2D
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Graphical overlay rendered directly over the live CameraX PreviewView (FR-UI-03).
 * Displays the detected ArUco marker bounding box, corner indices, tag ID label,
 * centroid indicator, and forward heading vector arrow.
 */
@Composable
fun CameraOverlayCanvas(
    detectedMarker: DetectedMarker?,
    frameWidthPx: Int,
    frameHeightPx: Int,
    modifier: Modifier = Modifier
) {
    val labelPaint = remember {
        Paint().apply {
            color = android.graphics.Color.WHITE
            textSize = 36f
            isAntiAlias = true
            isFakeBoldText = true
            setShadowLayer(6f, 0f, 2f, android.graphics.Color.BLACK)
        }
    }

    Canvas(modifier = modifier.fillMaxSize()) {
        val marker = detectedMarker ?: return@Canvas
        val srcW = (if (marker.frameWidthPx > 0) marker.frameWidthPx else frameWidthPx).coerceAtLeast(1)
        val srcH = (if (marker.frameHeightPx > 0) marker.frameHeightPx else frameHeightPx).coerceAtLeast(1)

        // Match PreviewView.ScaleType.FIT_CENTER coordinate mapping
        val scale = min(size.width / srcW.toFloat(), size.height / srcH.toFloat())
        val offsetX = (size.width - srcW * scale) / 2f
        val offsetY = (size.height - srcH * scale) / 2f

        fun mapPoint(pt: Point2D): Offset = Offset(
            x = offsetX + pt.x.toFloat() * scale,
            y = offsetY + pt.y.toFloat() * scale
        )

        val mappedCorners = marker.cornersPx.map(::mapPoint)
        if (mappedCorners.size == 4) {
            val boxPath = Path().apply {
                moveTo(mappedCorners[0].x, mappedCorners[0].y)
                lineTo(mappedCorners[1].x, mappedCorners[1].y)
                lineTo(mappedCorners[2].x, mappedCorners[2].y)
                lineTo(mappedCorners[3].x, mappedCorners[3].y)
                close()
            }

            // Bounding box outline
            drawPath(
                path = boxPath,
                color = Color(0xFF00E676),
                style = Stroke(width = 6f)
            )

            // Highlight top edge (c0 -> c1) to indicate marker orientation edge
            drawLine(
                color = Color(0xFF00E5FF),
                start = mappedCorners[0],
                end = mappedCorners[1],
                strokeWidth = 8f,
                cap = StrokeCap.Round
            )

            // Corner dots (c0 in cyan, others in green)
            mappedCorners.forEachIndexed { idx, cornerOffset ->
                drawCircle(
                    color = if (idx == 0) Color(0xFF00E5FF) else Color(0xFF00E676),
                    radius = if (idx == 0) 10f else 7f,
                    center = cornerOffset
                )
            }
        }

        // Centroid dot
        val centerOffset = mapPoint(marker.centroidPx)
        drawCircle(
            color = Color(0xFFFFEA00),
            radius = 10f,
            center = centerOffset
        )

        // Forward heading vector arrow (FR-UI-03)
        drawHeadingArrow(
            start = centerOffset,
            angleRad = marker.headingRadPx,
            lengthPx = 95f,
            color = Color(0xFFFF5252)
        )

        // Tag ID & heading text label
        val headingDeg = Math.toDegrees(marker.headingRadPx)
        val labelText = "ID:${marker.id} (%.0f, %.0f) %.1f°".format(
            marker.centroidPx.x,
            marker.centroidPx.y,
            headingDeg
        )
        drawContext.canvas.nativeCanvas.drawText(
            labelText,
            centerOffset.x + 18f,
            (centerOffset.y - 24f).coerceAtLeast(48f),
            labelPaint
        )
    }
}

private fun DrawScope.drawHeadingArrow(
    start: Offset,
    angleRad: Double,
    lengthPx: Float,
    color: Color
) {
    val end = Offset(
        x = start.x + (lengthPx * cos(angleRad)).toFloat(),
        y = start.y + (lengthPx * sin(angleRad)).toFloat()
    )

    drawLine(
        color = color,
        start = start,
        end = end,
        strokeWidth = 7f,
        cap = StrokeCap.Round
    )

    val wingLength = 24f
    val wingAngle = PI / 6.0
    val leftWing = Offset(
        x = end.x - (wingLength * cos(angleRad - wingAngle)).toFloat(),
        y = end.y - (wingLength * sin(angleRad - wingAngle)).toFloat()
    )
    val rightWing = Offset(
        x = end.x - (wingLength * cos(angleRad + wingAngle)).toFloat(),
        y = end.y - (wingLength * sin(angleRad + wingAngle)).toFloat()
    )

    val headPath = Path().apply {
        moveTo(end.x, end.y)
        lineTo(leftWing.x, leftWing.y)
        lineTo(rightWing.x, rightWing.y)
        close()
    }
    drawPath(path = headPath, color = color)
}
