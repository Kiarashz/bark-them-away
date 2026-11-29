package com.example.robotjcontrolerfixedcamera_as.ui

import android.util.Log
import android.util.Size
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.robotjcontrolerfixedcamera_as.domain.model.AutoCalibrationSessionState
import com.example.robotjcontrolerfixedcamera_as.domain.model.Point2D
import com.example.robotjcontrolerfixedcamera_as.domain.model.SystemState
import com.example.robotjcontrolerfixedcamera_as.homography.HomographyMath
import com.example.robotjcontrolerfixedcamera_as.vision.Camera2IntrinsicsExtractor
import com.example.robotjcontrolerfixedcamera_as.vision.CameraFrameAnalyzer
import com.example.robotjcontrolerfixedcamera_as.vision.MlCatDetector
import java.util.concurrent.Executors
import kotlin.math.abs

/**
 * Main screen hosting the live overhead CameraX PreviewView (4:3 sensor aspect ratio with
 * ultra-wide 0.5x zoom above the HUD panel), ArUco automatic floor calibration overlay,
 * decoupled 4-point safe drive boundary, direct tap-to-drive Point B selection, and TelemetryHudPanel.
 */
@Composable
fun ControllerScreen(
    viewModel: ControllerViewModel,
    hasCameraPermission: Boolean = true,
    modifier: Modifier = Modifier
) {
    val telemetry by viewModel.telemetry.collectAsState()
    val detectedMarker by viewModel.detectedMarker.collectAsState()
    val frameSize by viewModel.analyzedFrameSize.collectAsState()
    val calibration by viewModel.calibration.collectAsState()
    val editingCornersPx by viewModel.editingCornersPx.collectAsState()
    val isFloorCalibrated by viewModel.isFloorCalibrated.collectAsState()
    val calibrationSession by viewModel.calibrationSession.collectAsState()
    val waypoints by viewModel.waypoints.collectAsState()
    val thermalPolicy by viewModel.thermalPolicy.collectAsState()

    var activeZoomRatio by remember { mutableFloatStateOf(DEFAULT_ULTRA_WIDE_ZOOM_RATIO) }
    var boundCamera by remember { mutableStateOf<Camera?>(null) }
    var rawSensorWidthPx by remember { mutableIntStateOf(1280) }
    var rawSensorHeightPx by remember { mutableIntStateOf(960) }
    var sensorRotationDeg by remember { mutableIntStateOf(90) }

    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val cameraExecutor = remember {
        Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "CameraXAnalysisThread").apply { isDaemon = true }
        }
    }

    val mlCatDetector = remember(context) {
        MlCatDetector(appContext = context.applicationContext)
    }

    val frameAnalyzer = remember(viewModel, mlCatDetector) {
        CameraFrameAnalyzer(
            catDetector = mlCatDetector,
            onFrameProcessed = { marker, fps, width, height ->
                viewModel.onVisionFrameProcessed(marker, fps, width, height)
            },
            onCatDetected = { detectedCat ->
                viewModel.onCatDetectionProcessed(detectedCat)
            },
            onCameraGeometryChanged = { rawW, rawH, rotDeg ->
                rawSensorWidthPx = rawW
                rawSensorHeightPx = rawH
                sensorRotationDeg = rotDeg
            }
        )
    }

    LaunchedEffect(
        boundCamera,
        activeZoomRatio,
        rawSensorWidthPx,
        rawSensorHeightPx,
        sensorRotationDeg
    ) {
        val cam = boundCamera ?: return@LaunchedEffect
        val intrinsics = Camera2IntrinsicsExtractor.extractUprightIntrinsics(
            context = context,
            cameraInfo = cam.cameraInfo,
            activeZoomRatio = activeZoomRatio,
            rawWidthPx = rawSensorWidthPx,
            rawHeightPx = rawSensorHeightPx,
            rotationDegrees = sensorRotationDeg
        )
        viewModel.onCameraIntrinsicsUpdated(intrinsics)
    }

    LaunchedEffect(thermalPolicy) {
        frameAnalyzer.minFrameIntervalMs = thermalPolicy.minFrameIntervalMs
        frameAnalyzer.activeRoiPx = thermalPolicy.detectionRoiBounds?.toAndroidRect()
    }

    LaunchedEffect(telemetry.isRecalibrating) {
        frameAnalyzer.isCatDetectionEnabled = !telemetry.isRecalibrating
    }

    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FIT_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }

    LaunchedEffect(
        hasCameraPermission,
        lifecycleOwner,
        thermalPolicy.targetCaptureWidthPx,
        thermalPolicy.targetCaptureHeightPx
    ) {
        if (!hasCameraPermission) return@LaunchedEffect

        val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
        cameraProviderFuture.addListener(
            {
                try {
                    val cameraProvider = cameraProviderFuture.get()
                    val resolutionSelector = ResolutionSelector.Builder()
                        .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                        .setResolutionStrategy(
                            ResolutionStrategy(
                                Size(
                                    thermalPolicy.targetCaptureWidthPx,
                                    thermalPolicy.targetCaptureHeightPx
                                ),
                                ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                            )
                        )
                        .build()

                    val preview = Preview.Builder()
                        .setResolutionSelector(resolutionSelector)
                        .build()
                        .also {
                            it.surfaceProvider = previewView.surfaceProvider
                        }

                    val imageAnalysis = ImageAnalysis.Builder()
                        .setResolutionSelector(resolutionSelector)
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
                        .build()
                        .also {
                            it.setAnalyzer(cameraExecutor, frameAnalyzer)
                        }

                    cameraProvider.unbindAll()
                    val camera = cameraProvider.bindToLifecycle(
                        lifecycleOwner,
                        CameraSelector.DEFAULT_BACK_CAMERA,
                        preview,
                        imageAnalysis
                    )
                    boundCamera = camera

                    camera.cameraControl.setLinearZoom(0f)
                    camera.cameraInfo.zoomState.observe(lifecycleOwner) { state ->
                        if (state != null) {
                            activeZoomRatio = state.zoomRatio
                            val targetZoom = DEFAULT_ULTRA_WIDE_ZOOM_RATIO.coerceIn(
                                state.minZoomRatio,
                                state.maxZoomRatio
                            )
                            if (abs(state.zoomRatio - targetZoom) > 0.02f) {
                                Log.d(
                                    "ControllerScreen",
                                    "Setting ultra-wide zoom ratio to $targetZoom (min=${state.minZoomRatio}, max=${state.maxZoomRatio}, current=${state.zoomRatio})"
                                )
                                camera.cameraControl.setZoomRatio(targetZoom)
                            }
                        }
                    }
                } catch (e: Exception) {
                    Log.e("ControllerScreen", "Failed to bind CameraX use cases", e)
                }
            },
            ContextCompat.getMainExecutor(context)
        )
    }

    DisposableEffect(Unit) {
        onDispose {
            try {
                val provider = ProcessCameraProvider.getInstance(context).get()
                provider.unbindAll()
            } catch (_: Exception) {}
            mlCatDetector.close()
            cameraExecutor.shutdown()
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize()
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF0A0A0A))
                .padding(innerPadding)
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                if (hasCameraPermission) {
                    AndroidView(
                        factory = { previewView },
                        modifier = Modifier.fillMaxSize()
                    )

                    val activeCandidate = calibrationSession.candidateCalibration
                    val overlayCal = if (telemetry.isRecalibrating && activeCandidate != null) {
                        activeCandidate
                    } else {
                        calibration
                    }

                    CameraOverlayCanvas(
                        detectedMarker = detectedMarker,
                        frameWidthPx = frameSize.first,
                        frameHeightPx = frameSize.second,
                        robotPose = telemetry.robotPose,
                        calibrationCornersPx = if (telemetry.isRecalibrating) {
                            editingCornersPx
                        } else {
                            calibration.imageCornersPx
                        },
                        matrixH = overlayCal.matrixH,
                        inverseMatrixH = overlayCal.inverseMatrixH,
                        waypoints = waypoints,
                        isRecalibrating = telemetry.isRecalibrating,
                        showMetricGrid = telemetry.isRecalibrating && activeCandidate != null,
                        isAutoCalibrated = isFloorCalibrated || (telemetry.isRecalibrating && activeCandidate != null),
                        capturedSampleCentroidsPx = calibrationSession.samples.map { it.centroidPx },
                        floorWidthMeters = overlayCal.floorWidthMeters,
                        floorHeightMeters = overlayCal.floorHeightMeters,
                        targetingMode = telemetry.targetingMode,
                        detectedCat = telemetry.detectedCat,
                        onUpdateCalibrationHandle = { idx, newPt ->
                            viewModel.onIntent(ControllerIntent.UpdateCalibrationHandle(idx, newPt))
                        },
                        onScreenTappedForWaypoint = { tapPt ->
                            viewModel.onIntent(ControllerIntent.ScreenTappedForWaypoint(tapPt))
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Camera permission is required for overhead ArUco tracking.",
                            color = Color.White,
                            style = MaterialTheme.typography.bodyLarge
                        )
                    }
                }

                // Top Header Badge
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 8.dp)
                        .background(Color(0xAA121212), RoundedCornerShape(8.dp))
                        .padding(horizontal = 12.dp, vertical = 4.dp)
                ) {
                    val pose = telemetry.robotPose
                    val tagStatus = when {
                        pose != null && isFloorCalibrated ->
                            "Tag #${pose.markerId} | (%.2fm, %.2fm) %.0f°".format(
                                pose.positionMeters.x,
                                pose.positionMeters.y,
                                Math.toDegrees(pose.headingRadFloor)
                            )
                        pose != null -> "Tag #${pose.markerId} | Floor Uncalibrated"
                        else -> "Searching for ArUco Tag..."
                    }
                    Text(
                        text = "Zoom %.1fx • %s".format(activeZoomRatio, tagStatus),
                        color = Color.White,
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            }

            if (telemetry.isRecalibrating) {
                CalibrationOverlayBar(
                    sessionState = calibrationSession,
                    editingCornersPx = editingCornersPx,
                    onIntent = viewModel::onIntent,
                    modifier = Modifier.fillMaxWidth()
                )
                if (telemetry.systemState == SystemState.EMERGENCY_STOP) {
                    EmergencyStopModal(
                        telemetry = telemetry,
                        onAcknowledge = {
                            viewModel.onIntent(ControllerIntent.AcknowledgeEmergencyStopClicked)
                        }
                    )
                }
            } else {
                TelemetryHudPanel(
                    telemetry = telemetry,
                    waypoints = waypoints,
                    floorWidthMeters = calibration.floorWidthMeters,
                    floorHeightMeters = calibration.floorHeightMeters,
                    onIntent = viewModel::onIntent,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

/**
 * Compact bottom control bar docked below the camera preview during stationary ArUco
 * automatic floor calibration and safe drive boundary adjustment so corner handles remain unobstructed.
 */
@Composable
fun CalibrationOverlayBar(
    sessionState: AutoCalibrationSessionState,
    editingCornersPx: List<Point2D>,
    onIntent: (ControllerIntent) -> Unit,
    modifier: Modifier = Modifier
) {
    val isQuadConvex = HomographyMath.isStrictlyConvexQuad(editingCornersPx)
    val canConfirm = sessionState.candidateCalibration != null && isQuadConvex && !sessionState.isCapturingBurst
    val hasValidSize = sessionState.parsedMarkerSizeCm != null
    val sampleCount = sessionState.samples.size
    val canCapture = hasValidSize &&
        !sessionState.isCapturingBurst &&
        sampleCount < AutoCalibrationSessionState.MAX_SAMPLES

    val isWarning = !isQuadConvex || sessionState.isErrorStatus || sessionState.markerSizeError != null

    Surface(
        modifier = modifier,
        color = Color(0xE0121212),
        shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // 1. Live ArUco detection + sample/quality badge row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (sessionState.isMarkerCurrentlyVisible) {
                        "ArUco Tag Detected"
                    } else {
                        "Place ArUco Tag in View"
                    },
                    color = if (sessionState.isMarkerCurrentlyVisible) Color(0xFF00E676) else Color(0xFFFFB74D),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .background(
                            color = if (sessionState.isMarkerCurrentlyVisible) Color(0x2800E676) else Color(0x28FFB74D),
                            shape = RoundedCornerShape(6.dp)
                        )
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                )

                val cand = sessionState.candidateCalibration
                if (cand != null) {
                    Text(
                        text = "Samples: $sampleCount/3 • ${cand.quality.name} • ~%.1fm×%.1fm".format(
                            cand.floorWidthMeters,
                            cand.floorHeightMeters
                        ),
                        color = Color(0xFF80DEEA),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                } else {
                    Text(
                        text = "Uncalibrated",
                        color = Color(0xFFFFB74D),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            // 2. Status / Error / Intrinsics advisory message
            val displayMessage = when {
                !isQuadConvex -> "Invalid safe drive boundary: corners B0..B3 must form a convex area."
                sessionState.markerSizeError != null -> sessionState.markerSizeError
                else -> sessionState.statusMessage
            }
            Text(
                text = displayMessage,
                color = if (isWarning) Color(0xFFFF8A80) else Color(0xFFE0F7FA),
                fontSize = 12.sp,
                lineHeight = 15.sp,
                fontWeight = if (isWarning) FontWeight.SemiBold else FontWeight.Normal,
                minLines = 2,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            // 3. Marker Side Length Input + Auto-Calibrate / Add Sample button
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = sessionState.markerSizeInputText,
                    onValueChange = { onIntent(ControllerIntent.MarkerSizeCmChanged(it)) },
                    label = { Text("Marker (cm)", fontSize = 10.sp) },
                    singleLine = true,
                    isError = sessionState.markerSizeError != null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    textStyle = TextStyle(color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Color(0xFF00E5FF),
                        unfocusedBorderColor = Color(0xFF546E7A),
                        errorBorderColor = Color(0xFFFF5252),
                        focusedLabelColor = Color(0xFF80DEEA),
                        unfocusedLabelColor = Color.LightGray
                    ),
                    modifier = Modifier.width(120.dp)
                )

                val captureButtonLabel = when {
                    sessionState.isCapturingBurst ->
                        "Capturing ${sessionState.captureProgressFrames}/${sessionState.captureTargetFrames}..."
                    sampleCount == 0 -> "Auto-Calibrate"
                    sampleCount < AutoCalibrationSessionState.MAX_SAMPLES -> "Add Sample ($sampleCount/3)"
                    else -> "Max 3/3"
                }

                Button(
                    onClick = {
                        if (sampleCount == 0) {
                            onIntent(ControllerIntent.AutoCalibrateClicked)
                        } else {
                            onIntent(ControllerIntent.AddCalibrationSampleClicked)
                        }
                    },
                    enabled = canCapture,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF0288D1),
                        contentColor = Color.White
                    ),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp)
                ) {
                    Text(
                        text = captureButtonLabel,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                }
            }

            // 4. Reset / Cancel / Confirm Action Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = { onIntent(ControllerIntent.ResetCalibrationClicked) },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(38.dp)
                ) {
                    Text(
                        text = "Reset",
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1
                    )
                }

                OutlinedButton(
                    onClick = { onIntent(ControllerIntent.ToggleRecalibrateClicked) },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(38.dp)
                ) {
                    Text(
                        text = "Cancel",
                        color = Color.LightGray,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1
                    )
                }

                Button(
                    onClick = { onIntent(ControllerIntent.ConfirmAutoCalibrationClicked) },
                    enabled = canConfirm,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF00897B),
                        contentColor = Color.White
                    ),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier
                        .weight(1.3f)
                        .height(38.dp)
                ) {
                    Text(
                        text = "Confirm",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

private const val DEFAULT_ULTRA_WIDE_ZOOM_RATIO = 0.5f
