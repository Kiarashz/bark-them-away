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
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import com.example.robotjcontrolerfixedcamera_as.domain.model.DetectedCat
import com.example.robotjcontrolerfixedcamera_as.domain.model.DetectedMarker
import com.example.robotjcontrolerfixedcamera_as.domain.model.NavigationWaypoints
import com.example.robotjcontrolerfixedcamera_as.domain.model.Point2D
import com.example.robotjcontrolerfixedcamera_as.domain.model.PointBTargetingMode
import com.example.robotjcontrolerfixedcamera_as.domain.model.RobotPose
import com.example.robotjcontrolerfixedcamera_as.homography.HomographyMath
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

/**
 * Graphical overlay rendered directly over the live CameraX PreviewView.
 *
 * Displays:
 * 1. Perspective-aligned 0.5 m metric verification grid + captured sample markers (#1..#3) during
 *    ArUco automatic floor calibration.
 * 2. Decoupled 4-point convex safe drive boundary (B0..B3) with draggable handles when recalibrating.
 * 3. Red Point B target marker with perspective-projected tolerance radius ring, implied baseline
 *    segment A -> B, and live Robot -> Point B path vector line.
 * 4. Detected Cat bounding box & floor coordinates (Manual and Auto modes).
 * 5. Detected ArUco marker bounding box, corner indices, tag ID + metric floor coordinates, and heading arrow.
 */
@Composable
fun CameraOverlayCanvas(
    detectedMarker: DetectedMarker?,
    frameWidthPx: Int,
    frameHeightPx: Int,
    modifier: Modifier = Modifier,
    robotPose: RobotPose? = null,
    calibrationCornersPx: List<Point2D> = emptyList(),
    matrixH: DoubleArray? = null,
    inverseMatrixH: DoubleArray? = null,
    waypoints: NavigationWaypoints = NavigationWaypoints(),
    isRecalibrating: Boolean = false,
    showMetricGrid: Boolean = false,
    isAutoCalibrated: Boolean = false,
    capturedSampleCentroidsPx: List<Point2D> = emptyList(),
    floorWidthMeters: Double = 2.0,
    floorHeightMeters: Double = 1.5,
    targetingMode: PointBTargetingMode = PointBTargetingMode.MANUAL,
    detectedCat: DetectedCat? = null,
    onUpdateCalibrationHandle: ((index: Int, newPointPx: Point2D) -> Unit)? = null,
    onScreenTappedForWaypoint: ((tapPointPx: Point2D) -> Unit)? = null
) {
    val resolvedFrameW = (if (detectedMarker != null && detectedMarker.frameWidthPx > 0) {
        detectedMarker.frameWidthPx
    } else {
        frameWidthPx
    }).coerceAtLeast(1)
    val resolvedFrameH = (if (detectedMarker != null && detectedMarker.frameHeightPx > 0) {
        detectedMarker.frameHeightPx
    } else {
        frameHeightPx
    }).coerceAtLeast(1)

    val resolvedMatrixH = remember(matrixH, inverseMatrixH) {
        matrixH ?: inverseMatrixH?.let { inv ->
            runCatching { HomographyMath.invert3x3(inv) }.getOrNull()
        }
    }

    val currentCorners by rememberUpdatedState(calibrationCornersPx)
    val currentOnUpdateHandle by rememberUpdatedState(onUpdateCalibrationHandle)
    val currentOnTapWaypoint by rememberUpdatedState(onScreenTappedForWaypoint)
    val currentFrameW by rememberUpdatedState(resolvedFrameW)
    val currentFrameH by rememberUpdatedState(resolvedFrameH)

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

    val sampleLabelPaint = remember {
        Paint().apply {
            color = android.graphics.Color.BLACK
            textSize = 24f
            textAlign = Paint.Align.CENTER
            isAntiAlias = true
            isFakeBoldText = true
        }
    }

    val gestureModifier = when {
        isRecalibrating && onUpdateCalibrationHandle != null -> {
            Modifier.pointerInput(isRecalibrating) {
                detectDragGestures(
                    onDragStart = { startOffset ->
                        val corners = currentCorners
                        if (corners.size == 4 && size.width > 0 && size.height > 0) {
                            val srcW = currentFrameW
                            val srcH = currentFrameH
                            val canvasW = size.width.toFloat()
                            val canvasH = size.height.toFloat()

                            var bestIdx = -1
                            var bestDist = Float.MAX_VALUE
                            for (i in 0 until 4) {
                                val screenPt = CameraViewportMapper.imageToScreen(
                                    pointPx = corners[i],
                                    frameWidthPx = srcW,
                                    frameHeightPx = srcH,
                                    canvasWidthPx = canvasW,
                                    canvasHeightPx = canvasH
                                )
                                val dist = hypot(
                                    startOffset.x - screenPt.x.toFloat(),
                                    startOffset.y - screenPt.y.toFloat()
                                )
                                if (dist < bestDist) {
                                    bestDist = dist
                                    bestIdx = i
                                }
                            }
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
                            val imagePt = CameraViewportMapper.screenToImage(
                                screenX = change.position.x,
                                screenY = change.position.y,
                                frameWidthPx = currentFrameW,
                                frameHeightPx = currentFrameH,
                                canvasWidthPx = size.width.toFloat(),
                                canvasHeightPx = size.height.toFloat()
                            )
                            callback(idx, imagePt)
                        }
                    }
                )
            }
        }
        !isRecalibrating && onScreenTappedForWaypoint != null -> {
            Modifier.pointerInput(isRecalibrating) {
                detectTapGestures { tapOffset ->
                    val callback = currentOnTapWaypoint
                    if (callback != null && size.width > 0 && size.height > 0) {
                        val imagePt = CameraViewportMapper.screenToImage(
                            screenX = tapOffset.x,
                            screenY = tapOffset.y,
                            frameWidthPx = currentFrameW,
                            frameHeightPx = currentFrameH,
                            canvasWidthPx = size.width.toFloat(),
                            canvasHeightPx = size.height.toFloat()
                        )
                        callback(imagePt)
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
        val srcW = resolvedFrameW
        val srcH = resolvedFrameH

        fun mapPoint(pt: Point2D): Offset = CameraViewportMapper.imageToScreenOffset(
            pointPx = pt,
            frameWidthPx = srcW,
            frameHeightPx = srcH,
            canvasWidthPx = size.width,
            canvasHeightPx = size.height
        )

        // 0. Perspective-aligned 0.5 m metric floor verification grid during auto-calibration
        val hMat = resolvedMatrixH
        val invH = inverseMatrixH
        if (isRecalibrating && showMetricGrid && hMat != null && hMat.size == 9 && invH != null && invH.size == 9) {
            clipRect {
                drawMetricFloorGrid(
                    matrixH = hMat,
                    inverseMatrixH = invH,
                    frameWidthPx = srcW,
                    frameHeightPx = srcH,
                    mapPoint = ::mapPoint
                )
            }
        }

        // 1. Draw Decoupled Safe Drive Boundary Quad & Corner Handles (B0..B3)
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
                drawPath(
                    path = quadPath,
                    color = if (isConvex) Color(0x1800E5FF) else Color(0x33FF5252),
                    style = Fill
                )
            }

            val quadStrokeColor = when {
                !isConvex -> Color(0xFFFF5252)
                isRecalibrating -> Color(0xFF00E5FF)
                isAutoCalibrated -> Color(0x9900B8D4)
                else -> Color(0x88FFB74D)
            }

            drawPath(
                path = quadPath,
                color = quadStrokeColor,
                style = Stroke(
                    width = if (isRecalibrating) 5f else 3f,
                    pathEffect = if (isRecalibrating) {
                        PathEffect.dashPathEffect(floatArrayOf(18f, 10f), 0f)
                    } else {
                        null
                    }
                )
            )

            val cornerLabels = calibrationCornersPx.mapIndexed { idx, cornerPx ->
                if ((isAutoCalibrated || showMetricGrid) && hMat != null && hMat.size == 9) {
                    val mPt = HomographyMath.imageToFloor(cornerPx, hMat)
                    "B$idx (%.2f,%.2fm)".format(mPt.x, mPt.y)
                } else {
                    "B$idx"
                }
            }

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

                val labelDx = if (idx == 0 || idx == 3) 14f else -175f
                val labelDy = if (idx == 0 || idx == 1) -14f else 32f
                drawContext.canvas.nativeCanvas.drawText(
                    cornerLabels[idx],
                    (cornerOffset.x + labelDx).coerceIn(8f, (size.width - 190f).coerceAtLeast(8f)),
                    (cornerOffset.y + labelDy).coerceIn(28f, (size.height - 12f).coerceAtLeast(28f)),
                    cornerLabelPaint
                )
            }
        }

        // 1b. Draw captured ArUco calibration sample spot markers (#1, #2, #3)
        if (isRecalibrating && capturedSampleCentroidsPx.isNotEmpty()) {
            capturedSampleCentroidsPx.forEachIndexed { idx, centroidPx ->
                val screenOffset = mapPoint(centroidPx)
                drawCircle(
                    color = Color(0xFFFFD54F),
                    radius = 18f,
                    center = screenOffset
                )
                drawCircle(
                    color = Color.Black,
                    radius = 18f,
                    center = screenOffset,
                    style = Stroke(width = 3f)
                )
                drawContext.canvas.nativeCanvas.drawText(
                    "${idx + 1}",
                    screenOffset.x,
                    screenOffset.y + 8f,
                    sampleLabelPaint
                )
            }
        }

        // 2. Draw Implied Baseline Segment, Live Robot -> Point B Vector, and Red Point B Target Reticle
        if (invH != null && invH.size == 9) {
            val pointA = waypoints.pointAMeters
            val pointB = waypoints.pointBMeters

            val pointAOffset = pointA?.let { ptMeters ->
                mapPoint(HomographyMath.floorToImage(ptMeters, invH))
            }
            val pointBOffset = pointB?.let { ptMeters ->
                mapPoint(HomographyMath.floorToImage(ptMeters, invH))
            }

            if (pointAOffset != null && pointBOffset != null) {
                drawLine(
                    color = Color(0x77FFFFFF),
                    start = pointAOffset,
                    end = pointBOffset,
                    strokeWidth = 3f,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 10f), 0f)
                )
            }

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

        // 2b. Draw Detected Cat Bounding Box, Ground Contact Anchor & "CAT" Label
        if (!isRecalibrating && detectedCat != null) {
            val box = detectedCat.boundingBoxPx
            val topLeftScreen = mapPoint(Point2D(box.left, box.top))
            val bottomRightScreen = mapPoint(Point2D(box.right, box.bottom))
            val groundAnchorScreen = mapPoint(detectedCat.groundContactPx)

            val boxPath = Path().apply {
                moveTo(topLeftScreen.x, topLeftScreen.y)
                lineTo(bottomRightScreen.x, topLeftScreen.y)
                lineTo(bottomRightScreen.x, bottomRightScreen.y)
                lineTo(topLeftScreen.x, bottomRightScreen.y)
                close()
            }

            drawPath(
                path = boxPath,
                color = Color(0x28FF6D00),
                style = Fill
            )
            drawPath(
                path = boxPath,
                color = Color(0xFFFF6D00),
                style = Stroke(width = 5f)
            )

            drawCircle(
                color = Color(0xFFFF6D00),
                radius = 10f,
                center = groundAnchorScreen
            )
            drawCircle(
                color = Color.White,
                radius = 4f,
                center = groundAnchorScreen
            )

            val catFloor = detectedCat.floorPositionMeters
            val catLabel = if (catFloor != null) {
                "CAT %.0f%% • (%.2fm, %.2fm)".format(
                    detectedCat.confidence * 100f,
                    catFloor.x,
                    catFloor.y
                )
            } else {
                "CAT %.0f%%".format(detectedCat.confidence * 100f)
            }
            drawContext.canvas.nativeCanvas.drawText(
                catLabel,
                topLeftScreen.x.coerceIn(8f, (size.width - 280f).coerceAtLeast(8f)),
                (topLeftScreen.y - 12f).coerceIn(32f, (size.height - 12f).coerceAtLeast(32f)),
                labelPaint
            )
        }

        // 3. Draw Detected ArUco Marker Bounding Box, Centroid & Heading Vector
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

            val labelText = if (robotPose != null && isAutoCalibrated) {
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

private fun DrawScope.drawMetricFloorGrid(
    matrixH: DoubleArray,
    inverseMatrixH: DoubleArray,
    frameWidthPx: Int,
    frameHeightPx: Int,
    mapPoint: (Point2D) -> Offset
) {
    val validFloorSamples = ArrayList<Point2D>()
    val gridSteps = 8
    for (iy in 0..gridSteps) {
        val v = (frameHeightPx.toDouble() * iy) / gridSteps
        for (ix in 0..gridSteps) {
            val u = (frameWidthPx.toDouble() * ix) / gridSteps
            val w = matrixH[6] * u + matrixH[7] * v + matrixH[8]
            if (w > 1e-4) {
                val pt = HomographyMath.imageToFloor(Point2D(u, v), matrixH)
                if (pt.x.isFinite() && pt.y.isFinite()) {
                    validFloorSamples.add(pt)
                }
            }
        }
    }
    if (validFloorSamples.isEmpty()) return

    val sortedX = validFloorSamples.map { it.x }.sorted()
    val sortedY = validFloorSamples.map { it.y }.sorted()
    val medianX = sortedX[sortedX.size / 2]
    val medianY = sortedY[sortedY.size / 2]

    val clampedSamples = validFloorSamples.filter {
        abs(it.x - medianX) <= 6.0 && abs(it.y - medianY) <= 6.0
    }
    if (clampedSamples.isEmpty()) return

    val stepMeters = 0.5
    val minX = floor(clampedSamples.minOf { it.x } / stepMeters) * stepMeters
    val maxX = ceil(clampedSamples.maxOf { it.x } / stepMeters) * stepMeters
    val minY = floor(clampedSamples.minOf { it.y } / stepMeters) * stepMeters
    val maxY = ceil(clampedSamples.maxOf { it.y } / stepMeters) * stepMeters

    fun projectSafe(xm: Double, ym: Double): Offset? {
        val w = inverseMatrixH[6] * xm + inverseMatrixH[7] * ym + inverseMatrixH[8]
        if (w <= 1e-4) return null
        val imgPt = HomographyMath.floorToImage(Point2D(xm, ym), inverseMatrixH)
        if (!imgPt.x.isFinite() || !imgPt.y.isFinite()) return null
        if (abs(imgPt.x) > frameWidthPx * 4.0 || abs(imgPt.y) > frameHeightPx * 4.0) return null
        return mapPoint(imgPt)
    }

    val segments = 14
    var x = minX
    var xLineCount = 0
    while (x <= maxX + 1e-6 && xLineCount < 32) {
        val isMajor = abs((x / 1.0) - kotlin.math.round(x / 1.0)) < 1e-3
        val lineColor = if (isMajor) Color(0x8800E676) else Color(0x4400E676)
        val strokeW = if (isMajor) 2.5f else 1.5f
        var prevOffset: Offset? = null
        for (s in 0..segments) {
            val y = minY + ((maxY - minY) * s) / segments
            val cur = projectSafe(x, y)
            if (prevOffset != null && cur != null) {
                drawLine(color = lineColor, start = prevOffset, end = cur, strokeWidth = strokeW)
            }
            prevOffset = cur
        }
        x += stepMeters
        xLineCount++
    }

    var y = minY
    var yLineCount = 0
    while (y <= maxY + 1e-6 && yLineCount < 32) {
        val isMajor = abs((y / 1.0) - kotlin.math.round(y / 1.0)) < 1e-3
        val lineColor = if (isMajor) Color(0x8800E676) else Color(0x4400E676)
        val strokeW = if (isMajor) 2.5f else 1.5f
        var prevOffset: Offset? = null
        for (s in 0..segments) {
            val gx = minX + ((maxX - minX) * s) / segments
            val cur = projectSafe(gx, y)
            if (prevOffset != null && cur != null) {
                drawLine(color = lineColor, start = prevOffset, end = cur, strokeWidth = strokeW)
            }
            prevOffset = cur
        }
        y += stepMeters
        yLineCount++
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

/**
 * Pure geometric transformation between upright camera image coordinates (frameWidthPx, frameHeightPx)
 * and Compose canvas screen coordinates (canvasWidthPx, canvasHeightPx) matching PreviewView.ScaleType.FIT_CENTER.
 */
object CameraViewportMapper {

    data class ViewportTransform(
        val scale: Double,
        val offsetX: Double,
        val offsetY: Double,
        val frameWidthPx: Int,
        val frameHeightPx: Int
    )

    fun computeTransform(
        frameWidthPx: Int,
        frameHeightPx: Int,
        canvasWidthPx: Double,
        canvasHeightPx: Double
    ): ViewportTransform {
        val safeFrameW = frameWidthPx.coerceAtLeast(1)
        val safeFrameH = frameHeightPx.coerceAtLeast(1)
        val safeCanvasW = canvasWidthPx.coerceAtLeast(1.0)
        val safeCanvasH = canvasHeightPx.coerceAtLeast(1.0)
        val srcW = safeFrameW.toDouble()
        val srcH = safeFrameH.toDouble()
        val scale = min(safeCanvasW / srcW, safeCanvasH / srcH)
        val offsetX = (safeCanvasW - srcW * scale) / 2.0
        val offsetY = (safeCanvasH - srcH * scale) / 2.0
        return ViewportTransform(
            scale = scale,
            offsetX = offsetX,
            offsetY = offsetY,
            frameWidthPx = safeFrameW,
            frameHeightPx = safeFrameH
        )
    }

    fun imageToScreen(
        pointPx: Point2D,
        frameWidthPx: Int,
        frameHeightPx: Int,
        canvasWidthPx: Double,
        canvasHeightPx: Double
    ): Point2D {
        val t = computeTransform(frameWidthPx, frameHeightPx, canvasWidthPx, canvasHeightPx)
        return Point2D(
            x = t.offsetX + pointPx.x * t.scale,
            y = t.offsetY + pointPx.y * t.scale
        )
    }

    fun imageToScreen(
        pointPx: Point2D,
        frameWidthPx: Int,
        frameHeightPx: Int,
        canvasWidthPx: Float,
        canvasHeightPx: Float
    ): Point2D = imageToScreen(
        pointPx = pointPx,
        frameWidthPx = frameWidthPx,
        frameHeightPx = frameHeightPx,
        canvasWidthPx = canvasWidthPx.toDouble(),
        canvasHeightPx = canvasHeightPx.toDouble()
    )

    fun imageToScreenOffset(
        pointPx: Point2D,
        frameWidthPx: Int,
        frameHeightPx: Int,
        canvasWidthPx: Float,
        canvasHeightPx: Float
    ): Offset {
        val screenPt = imageToScreen(pointPx, frameWidthPx, frameHeightPx, canvasWidthPx, canvasHeightPx)
        return Offset(screenPt.x.toFloat(), screenPt.y.toFloat())
    }

    fun screenToImage(
        screenX: Double,
        screenY: Double,
        frameWidthPx: Int,
        frameHeightPx: Int,
        canvasWidthPx: Double,
        canvasHeightPx: Double
    ): Point2D {
        val t = computeTransform(frameWidthPx, frameHeightPx, canvasWidthPx, canvasHeightPx)
        val maxW = t.frameWidthPx.toDouble()
        val maxH = t.frameHeightPx.toDouble()
        val imgX = ((screenX - t.offsetX) / t.scale).coerceIn(0.0, maxW)
        val imgY = ((screenY - t.offsetY) / t.scale).coerceIn(0.0, maxH)
        return Point2D(imgX, imgY)
    }

    fun screenToImage(
        screenX: Float,
        screenY: Float,
        frameWidthPx: Int,
        frameHeightPx: Int,
        canvasWidthPx: Float,
        canvasHeightPx: Float
    ): Point2D = screenToImage(
        screenX = screenX.toDouble(),
        screenY = screenY.toDouble(),
        frameWidthPx = frameWidthPx,
        frameHeightPx = frameHeightPx,
        canvasWidthPx = canvasWidthPx.toDouble(),
        canvasHeightPx = canvasHeightPx.toDouble()
    )

    fun screenToImage(
        screenPt: Point2D,
        frameWidthPx: Int,
        frameHeightPx: Int,
        canvasWidthPx: Double,
        canvasHeightPx: Double
    ): Point2D = screenToImage(
        screenX = screenPt.x,
        screenY = screenPt.y,
        frameWidthPx = frameWidthPx,
        frameHeightPx = frameHeightPx,
        canvasWidthPx = canvasWidthPx,
        canvasHeightPx = canvasHeightPx
    )

    fun screenToImage(
        screenPt: Point2D,
        frameWidthPx: Int,
        frameHeightPx: Int,
        canvasWidthPx: Float,
        canvasHeightPx: Float
    ): Point2D = screenToImage(
        screenX = screenPt.x,
        screenY = screenPt.y,
        frameWidthPx = frameWidthPx,
        frameHeightPx = frameHeightPx,
        canvasWidthPx = canvasWidthPx.toDouble(),
        canvasHeightPx = canvasHeightPx.toDouble()
    )
}
