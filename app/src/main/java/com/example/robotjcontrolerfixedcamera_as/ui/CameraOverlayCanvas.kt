package com.example.robotjcontrolerfixedcamera_as.ui

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import com.example.robotjcontrolerfixedcamera_as.domain.model.DetectedMarker
import com.example.robotjcontrolerfixedcamera_as.domain.model.NavigationWaypoints
import com.example.robotjcontrolerfixedcamera_as.domain.model.Point2D
import com.example.robotjcontrolerfixedcamera_as.domain.model.RobotPose
import com.example.robotjcontrolerfixedcamera_as.homography.HomographyMath
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

/**
 * Graphical overlay rendered directly over the live CameraX PreviewView (FR-UI-02, FR-UI-03, FR-UI-04).
 * Displays:
 * 1. The 4-point floor homography calibration quadrilateral and draggable corner handles (P0..P3).
 * 2. Green Point A origin marker, Red Point B target marker with perspective-projected tolerance radius ring,
 *    planned baseline segment A -> B, and live Robot -> Point B path vector line.
 * 3. The detected ArUco marker bounding box, corner indices, tag ID + metric floor coordinates label,
 *    centroid indicator, and forward heading vector arrow.
 */
@Composable
fun CameraOverlayCanvas(
    detectedMarker: DetectedMarker?,
    frameWidthPx: Int,
    frameHeightPx: Int,
    modifier: Modifier = Modifier,
    robotPose: RobotPose? = null,
    calibrationCornersPx: List<Point2D> = emptyList(),
    inverseMatrixH: DoubleArray? = null,
    waypoints: NavigationWaypoints = NavigationWaypoints(),
    waypointSelectionMode: WaypointSelectionMode = WaypointSelectionMode.NONE,
    isRecalibrating: Boolean = false,
    floorWidthMeters: Double = 2.0,
    floorHeightMeters: Double = 1.5,
    onUpdateCalibrationHandle: ((index: Int, newPointPx: Point2D) -> Unit)? = null,
    onScreenTappedForWaypoint: ((tapPointPx: Point2D) -> Unit)? = null
) {
    val currentCorners by rememberUpdatedState(calibrationCornersPx)
    val currentOnUpdateHandle by rememberUpdatedState(onUpdateCalibrationHandle)
    val currentOnTapWaypoint by rememberUpdatedState(onScreenTappedForWaypoint)
    val currentFrameW by rememberUpdatedState(frameWidthPx.coerceAtLeast(1))
    val currentFrameH by rememberUpdatedState(frameHeightPx.coerceAtLeast(1))

    var activeDragIndex by remember { mutableIntStateOf(-1) }

    val labelPaint = remember {
        Paint().apply {
            color = android.graphics.Color.WHITE
            textSize = 32f
            isAntiAlias = true
            isFakeBoldText = true
            setShadowLayer(6f, 0f, 2f, android.graphics.Color.BLACK)
        }
    }

    val cornerLabelPaint = remember {
        Paint().apply {
            color = android.graphics.Color.WHITE
            textSize = 26f
            isAntiAlias = true
            isFakeBoldText = true
            setShadowLayer(5f, 0f, 2f, android.graphics.Color.BLACK)
        }
    }

    val waypointLabelPaint = remember {
        Paint().apply {
            color = android.graphics.Color.WHITE
            textSize = 28f
            isAntiAlias = true
            isFakeBoldText = true
            setShadowLayer(6f, 0f, 2f, android.graphics.Color.BLACK)
        }
    }

    val gestureModifier = when {
        isRecalibrating && onUpdateCalibrationHandle != null -> {
            Modifier.pointerInput(isRecalibrating) {
                detectDragGestures(
                    onDragStart = { startOffset ->
                        val corners = currentCorners
                        if (corners.size == 4 && size.width > 0 && size.height > 0) {
                            val srcW = currentFrameW.toFloat()
                            val srcH = currentFrameH.toFloat()
                            val scale = min(size.width / srcW, size.height / srcH)
                            val offsetX = (size.width - srcW * scale) / 2f
                            val offsetY = (size.height - srcH * scale) / 2f

                            var bestIdx = -1
                            var bestDist = Float.MAX_VALUE
                            for (i in 0 until 4) {
                                val sx = offsetX + corners[i].x.toFloat() * scale
                                val sy = offsetY + corners[i].y.toFloat() * scale
                                val dist = hypot(startOffset.x - sx, startOffset.y - sy)
                                if (dist < bestDist) {
                                    bestDist = dist
                                    bestIdx = i
                                }
                            }
                            // Allow grabbing closest handle within 160px touch radius
                            activeDragIndex = if (bestDist <= 160f) bestIdx else -1
                        } else {
                            activeDragIndex = -1
                        }
                    },
                    onDragEnd = { activeDragIndex = -1 },
                    onDragCancel = { activeDragIndex = -1 },
                    onDrag = { change, _ ->
                        val idx = activeDragIndex
                        val callback = currentOnUpdateHandle
                        if (idx in 0..3 && callback != null && size.width > 0 && size.height > 0) {
                            change.consume()
                            val srcW = currentFrameW.toFloat()
                            val srcH = currentFrameH.toFloat()
                            val scale = min(size.width / srcW, size.height / srcH)
                            val offsetX = (size.width - srcW * scale) / 2f
                            val offsetY = (size.height - srcH * scale) / 2f

                            val imgX = ((change.position.x - offsetX) / scale).coerceIn(0f, srcW)
                            val imgY = ((change.position.y - offsetY) / scale).coerceIn(0f, srcH)
                            callback(idx, Point2D(imgX.toDouble(), imgY.toDouble()))
                        }
                    }
                )
            }
        }
        waypointSelectionMode != WaypointSelectionMode.NONE && onScreenTappedForWaypoint != null -> {
            Modifier.pointerInput(waypointSelectionMode) {
                detectTapGestures { tapOffset ->
                    val callback = currentOnTapWaypoint
                    if (callback != null && size.width > 0 && size.height > 0) {
                        val srcW = currentFrameW.toFloat()
                        val srcH = currentFrameH.toFloat()
                        val scale = min(size.width / srcW, size.height / srcH)
                        val offsetX = (size.width - srcW * scale) / 2f
                        val offsetY = (size.height - srcH * scale) / 2f

                        val imgX = ((tapOffset.x - offsetX) / scale).coerceIn(0f, srcW)
                        val imgY = ((tapOffset.y - offsetY) / scale).coerceIn(0f, srcH)
                        callback(Point2D(imgX.toDouble(), imgY.toDouble()))
                    }
                }
            }
        }
        else -> Modifier
    }

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .then(gestureModifier)
    ) {
        val marker = detectedMarker
        val srcW = (if (marker != null && marker.frameWidthPx > 0) marker.frameWidthPx else frameWidthPx)
            .coerceAtLeast(1)
        val srcH = (if (marker != null && marker.frameHeightPx > 0) marker.frameHeightPx else frameHeightPx)
            .coerceAtLeast(1)

        // Match PreviewView.ScaleType.FIT_CENTER coordinate mapping
        val scale = min(size.width / srcW.toFloat(), size.height / srcH.toFloat())
        val offsetX = (size.width - srcW * scale) / 2f
        val offsetY = (size.height - srcH * scale) / 2f

        fun mapPoint(pt: Point2D): Offset = Offset(
            x = offsetX + pt.x.toFloat() * scale,
            y = offsetY + pt.y.toFloat() * scale
        )

        // 1. Draw Floor Homography Calibration Quad & Corner Handles (FR-UI-02)
        if (calibrationCornersPx.size == 4) {
            val quadOffsets = calibrationCornersPx.map(::mapPoint)
            val isConvex = HomographyMath.isStrictlyConvexQuad(calibrationCornersPx)

            val quadPath = Path().apply {
                moveTo(quadOffsets[0].x, quadOffsets[0].y)
                lineTo(quadOffsets[1].x, quadOffsets[1].y)
                lineTo(quadOffsets[2].x, quadOffsets[2].y)
                lineTo(quadOffsets[3].x, quadOffsets[3].y)
                close()
            }

            if (isRecalibrating) {
                // Highlight floor zone fill during interactive calibration
                drawPath(
                    path = quadPath,
                    color = if (isConvex) Color(0x2200E5FF) else Color(0x33FF5252),
                    style = Fill
                )
                // Draw perspective interior grid lines (2x2 subdivisions)
                drawPerspectiveGrid(quadOffsets, Color(0x5500E5FF))
            } else if (waypointSelectionMode != WaypointSelectionMode.NONE) {
                // Subtle tint when waiting for operator to tap Point A or Point B
                val tapTint = if (waypointSelectionMode == WaypointSelectionMode.POINT_A) {
                    Color(0x1800E676)
                } else {
                    Color(0x18FF5252)
                }
                drawPath(
                    path = quadPath,
                    color = tapTint,
                    style = Fill
                )
            }

            val quadStrokeColor = when {
                !isConvex -> Color(0xFFFF5252)
                isRecalibrating -> Color(0xFF00E5FF)
                waypointSelectionMode == WaypointSelectionMode.POINT_A -> Color(0xCC00E676)
                waypointSelectionMode == WaypointSelectionMode.POINT_B -> Color(0xCCFF5252)
                else -> Color(0x9900B8D4)
            }

            drawPath(
                path = quadPath,
                color = quadStrokeColor,
                style = Stroke(
                    width = if (isRecalibrating || waypointSelectionMode != WaypointSelectionMode.NONE) 5f else 3f,
                    pathEffect = if (isRecalibrating) {
                        PathEffect.dashPathEffect(floatArrayOf(18f, 10f), 0f)
                    } else {
                        null
                    }
                )
            )

            val cornerLabels = listOf(
                "P0 (0,0)",
                "P1 (%.1fm,0)".format(floorWidthMeters),
                "P2 (%.1fm,%.1fm)".format(floorWidthMeters, floorHeightMeters),
                "P3 (0,%.1fm)".format(floorHeightMeters)
            )

            quadOffsets.forEachIndexed { idx, cornerOffset ->
                if (isRecalibrating) {
                    val isDraggingThis = idx == activeDragIndex
                    val handleColor = if (!isConvex) {
                        Color(0xFFFF5252)
                    } else if (isDraggingThis) {
                        Color(0xFFFFEA00)
                    } else {
                        Color(0xFF00E5FF)
                    }
                    // Outer touch target ring
                    drawCircle(
                        color = handleColor.copy(alpha = 0.35f),
                        radius = if (isDraggingThis) 36f else 28f,
                        center = cornerOffset
                    )
                    drawCircle(
                        color = handleColor,
                        radius = if (isDraggingThis) 28f else 22f,
                        center = cornerOffset,
                        style = Stroke(width = 4f)
                    )
                    // Inner center point
                    drawCircle(
                        color = Color.White,
                        radius = 8f,
                        center = cornerOffset
                    )
                } else {
                    drawCircle(
                        color = Color(0xCC00E5FF),
                        radius = 7f,
                        center = cornerOffset
                    )
                }

                val labelDx = if (idx == 0 || idx == 3) 14f else -155f
                val labelDy = if (idx == 0 || idx == 1) -14f else 32f
                drawContext.canvas.nativeCanvas.drawText(
                    cornerLabels[idx],
                    (cornerOffset.x + labelDx).coerceIn(8f, (size.width - 170f).coerceAtLeast(8f)),
                    (cornerOffset.y + labelDy).coerceIn(28f, (size.height - 12f).coerceAtLeast(28f)),
                    cornerLabelPaint
                )
            }
        }

        // 2. Draw Waypoint A (Origin), Waypoint B (Target with Tolerance Circle), and Path Vectors (FR-UI-04)
        val invH = inverseMatrixH
        if (invH != null && invH.size == 9) {
            val pointA = waypoints.pointAMeters
            val pointB = waypoints.pointBMeters

            val pointAOffset = pointA?.let { ptMeters ->
                mapPoint(HomographyMath.floorToImage(ptMeters, invH))
            }
            val pointBOffset = pointB?.let { ptMeters ->
                mapPoint(HomographyMath.floorToImage(ptMeters, invH))
            }

            // Draw planned baseline reference segment A -> B
            if (pointAOffset != null && pointBOffset != null) {
                drawLine(
                    color = Color(0x77FFFFFF),
                    start = pointAOffset,
                    end = pointBOffset,
                    strokeWidth = 3f,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 10f), 0f)
                )
            }

            // Draw dynamic path vector line connecting Robot -> Point B
            val robotCentroidPx = robotPose?.rawCentroidPx ?: marker?.centroidPx
            if (robotCentroidPx != null && pointBOffset != null) {
                val robotScreenOffset = mapPoint(robotCentroidPx)
                drawLine(
                    color = Color(0xFFFFEA00),
                    start = robotScreenOffset,
                    end = pointBOffset,
                    strokeWidth = 5f,
                    cap = StrokeCap.Round,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(20f, 10f), 0f)
                )
            }

            // Draw Green Point A Marker
            if (pointA != null && pointAOffset != null) {
                drawCircle(
                    color = Color(0x4400E676),
                    radius = 22f,
                    center = pointAOffset
                )
                drawCircle(
                    color = Color(0xFF00E676),
                    radius = 12f,
                    center = pointAOffset
                )
                drawCircle(
                    color = Color.White,
                    radius = 4f,
                    center = pointAOffset
                )
                val aLabel = "A (%.2f, %.2fm)".format(pointA.x, pointA.y)
                drawContext.canvas.nativeCanvas.drawText(
                    aLabel,
                    (pointAOffset.x + 16f).coerceIn(8f, (size.width - 210f).coerceAtLeast(8f)),
                    (pointAOffset.y - 14f).coerceIn(28f, (size.height - 12f).coerceAtLeast(28f)),
                    waypointLabelPaint
                )
            }

            // Draw Red Point B Marker with perspective-projected arrival tolerance circle (R_target)
            if (pointB != null && pointBOffset != null) {
                val tolRadiusMeters = waypoints.toleranceRadiusMeters
                val toleranceRingPath = Path()
                val ringSegments = 24
                for (i in 0 until ringSegments) {
                    val angle = (2.0 * PI * i) / ringSegments
                    val ringPtMeters = Point2D(
                        x = pointB.x + tolRadiusMeters * cos(angle),
                        y = pointB.y + tolRadiusMeters * sin(angle)
                    )
                    val ringPtScreen = mapPoint(HomographyMath.floorToImage(ringPtMeters, invH))
                    if (i == 0) {
                        toleranceRingPath.moveTo(ringPtScreen.x, ringPtScreen.y)
                    } else {
                        toleranceRingPath.lineTo(ringPtScreen.x, ringPtScreen.y)
                    }
                }
                toleranceRingPath.close()

                drawPath(
                    path = toleranceRingPath,
                    color = Color(0x33FF5252),
                    style = Fill
                )
                drawPath(
                    path = toleranceRingPath,
                    color = Color(0xFFFF5252),
                    style = Stroke(width = 4f)
                )

                drawCircle(
                    color = Color(0xFFFF5252),
                    radius = 12f,
                    center = pointBOffset
                )
                drawCircle(
                    color = Color.White,
                    radius = 4f,
                    center = pointBOffset
                )
                val bLabel = "B (%.2f, %.2fm)".format(pointB.x, pointB.y)
                drawContext.canvas.nativeCanvas.drawText(
                    bLabel,
                    (pointBOffset.x + 16f).coerceIn(8f, (size.width - 210f).coerceAtLeast(8f)),
                    (pointBOffset.y - 14f).coerceIn(28f, (size.height - 12f).coerceAtLeast(28f)),
                    waypointLabelPaint
                )
            }
        }

        // 3. Draw Detected ArUco Marker Bounding Box, Centroid & Heading Vector (FR-UI-03)
        if (marker != null) {
            val mappedCorners = marker.cornersPx.map(::mapPoint)
            if (mappedCorners.size == 4) {
                val boxPath = Path().apply {
                    moveTo(mappedCorners[0].x, mappedCorners[0].y)
                    lineTo(mappedCorners[1].x, mappedCorners[1].y)
                    lineTo(mappedCorners[2].x, mappedCorners[2].y)
                    lineTo(mappedCorners[3].x, mappedCorners[3].y)
                    close()
                }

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

                mappedCorners.forEachIndexed { idx, cornerOffset ->
                    drawCircle(
                        color = if (idx == 0) Color(0xFF00E5FF) else Color(0xFF00E676),
                        radius = if (idx == 0) 10f else 7f,
                        center = cornerOffset
                    )
                }
            }

            val centerOffset = mapPoint(marker.centroidPx)
            drawCircle(
                color = Color(0xFFFFEA00),
                radius = 10f,
                center = centerOffset
            )

            drawHeadingArrow(
                start = centerOffset,
                angleRad = marker.headingRadPx,
                lengthPx = 95f,
                color = Color(0xFFFF5252)
            )

            val labelText = if (robotPose != null) {
                val floorDeg = Math.toDegrees(robotPose.headingRadFloor)
                "ID:${marker.id} (%.2fm, %.2fm) %.0f°".format(
                    robotPose.positionMeters.x,
                    robotPose.positionMeters.y,
                    floorDeg
                )
            } else {
                val headingDeg = Math.toDegrees(marker.headingRadPx)
                "ID:${marker.id} (%.0f, %.0f) %.1f°".format(
                    marker.centroidPx.x,
                    marker.centroidPx.y,
                    headingDeg
                )
            }
            drawContext.canvas.nativeCanvas.drawText(
                labelText,
                (centerOffset.x + 18f).coerceAtMost((size.width - 320f).coerceAtLeast(8f)),
                (centerOffset.y - 24f).coerceAtLeast(48f),
                labelPaint
            )
        }
    }
}

private fun DrawScope.drawPerspectiveGrid(
    quad: List<Offset>,
    color: Color
) {
    if (quad.size != 4) return
    val p0 = quad[0]
    val p1 = quad[1]
    val p2 = quad[2]
    val p3 = quad[3]

    fun lerp(a: Offset, b: Offset, t: Float): Offset = Offset(
        x = a.x + (b.x - a.x) * t,
        y = a.y + (b.y - a.y) * t
    )

    for (step in 1..2) {
        val t = step / 3f
        // Top to bottom interpolated line
        drawLine(
            color = color,
            start = lerp(p0, p1, t),
            end = lerp(p3, p2, t),
            strokeWidth = 2f
        )
        // Left to right interpolated line
        drawLine(
            color = color,
            start = lerp(p0, p3, t),
            end = lerp(p1, p2, t),
            strokeWidth = 2f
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
