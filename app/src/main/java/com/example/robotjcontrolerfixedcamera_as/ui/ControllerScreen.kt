package com.example.robotjcontrolerfixedcamera_as.ui

import android.util.Log
import android.util.Size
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.robotjcontrolerfixedcamera_as.domain.model.Point2D
import com.example.robotjcontrolerfixedcamera_as.domain.model.PointBTargetingMode
import com.example.robotjcontrolerfixedcamera_as.domain.model.SystemState
import com.example.robotjcontrolerfixedcamera_as.homography.HomographyMath
import com.example.robotjcontrolerfixedcamera_as.vision.CameraFrameAnalyzer
import com.example.robotjcontrolerfixedcamera_as.vision.MlCatDetector
import java.util.concurrent.Executors
import kotlin.math.abs

/**
 * Main screen hosting the live overhead CameraX PreviewView (4:3 sensor aspect ratio with
 * ultra-wide 0.5x zoom above the HUD panel so the entire room and floor under the camera are visible),
 * interactive 4-point floor homography, direct tap-to-drive Point B selection & ArUco pose
 * CameraOverlayCanvas, and TelemetryHudPanel.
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
    val waypoints by viewModel.waypoints.collectAsState()
    val thermalPolicy by viewModel.thermalPolicy.collectAsState()
    var activeZoomRatio by remember { mutableFloatStateOf(DEFAULT_ULTRA_WIDE_ZOOM_RATIO) }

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
            }
        )
    }

    LaunchedEffect(thermalPolicy) {
        frameAnalyzer.minFrameIntervalMs = thermalPolicy.minFrameIntervalMs
        frameAnalyzer.activeRoiPx = thermalPolicy.detectionRoiBounds?.toAndroidRect()
    }

    LaunchedEffect(telemetry.targetingMode, telemetry.isRecalibrating) {
        frameAnalyzer.isCatDetectionEnabled =
            telemetry.targetingMode == PointBTargetingMode.AUTO_CAT_DETECTION &&
                !telemetry.isRecalibrating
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
                    // Use 4:3 sensor aspect ratio (3:4 in portrait) to match native Pixel Camera Photo FOV
                    // so the top ceiling and bottom floor directly under the camera are not cropped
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
            // Dedicated upper viewport for the 3:4 ultra-wide camera feed so TelemetryHudPanel
            // never covers the bottom of the camera frame where the robot sits under the phone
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
                        inverseMatrixH = calibration.inverseMatrixH,
                        waypoints = waypoints,
                        isRecalibrating = telemetry.isRecalibrating,
                        floorWidthMeters = calibration.floorWidthMeters,
                        floorHeightMeters = calibration.floorHeightMeters,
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
                    val tagStatus = if (pose != null) {
                        "Tag #${pose.markerId} | (%.2fm, %.2fm) %.0f°".format(
                            pose.positionMeters.x,
                            pose.positionMeters.y,
                            Math.toDegrees(pose.headingRadFloor)
                        )
                    } else {
                        "Searching for ArUco Tag..."
                    }
                    Text(
                        text = "Zoom %.1fx • %s".format(activeZoomRatio, tagStatus),
                        color = Color.White,
                        style = MaterialTheme.typography.labelMedium
                    )
                }

                // Floating Full-Screen Calibration Controls (FR-001, FR-003, SC-002)
                if (telemetry.isRecalibrating) {
                    CalibrationOverlayBar(
                        alertMessage = telemetry.alertMessage,
                        editingCornersPx = editingCornersPx,
                        floorWidthMeters = calibration.floorWidthMeters,
                        floorHeightMeters = calibration.floorHeightMeters,
                        onIntent = viewModel::onIntent,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp)
                    )
                }
            }

            if (!telemetry.isRecalibrating) {
                TelemetryHudPanel(
                    telemetry = telemetry,
                    waypoints = waypoints,
                    floorWidthMeters = calibration.floorWidthMeters,
                    floorHeightMeters = calibration.floorHeightMeters,
                    onIntent = viewModel::onIntent,
                    modifier = Modifier.fillMaxWidth()
                )
            } else if (telemetry.systemState == SystemState.EMERGENCY_STOP) {
                EmergencyStopModal(
                    telemetry = telemetry,
                    onAcknowledge = {
                        viewModel.onIntent(ControllerIntent.AcknowledgeEmergencyStopClicked)
                    }
                )
            }
        }
    }
}

/**
 * Compact floating bottom control bar rendered over the full-screen camera feed during floor
 * boundary recalibration (FR-003, FR-006, FR-007, SC-002).
 */
@Composable
fun CalibrationOverlayBar(
    alertMessage: String?,
    editingCornersPx: List<Point2D>,
    floorWidthMeters: Double,
    floorHeightMeters: Double,
    onIntent: (ControllerIntent) -> Unit,
    modifier: Modifier = Modifier
) {
    val isQuadConvex = HomographyMath.isStrictlyConvexQuad(editingCornersPx)
    val isValidationWarning = !isQuadConvex ||
        alertMessage?.contains("Invalid", ignoreCase = true) == true

    Surface(
        modifier = modifier,
        color = Color(0xDD121212),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = alertMessage
                    ?: "Drag P0..P3 handles to floor corners, then tap Confirm Quad.",
                color = if (isValidationWarning) Color(0xFFFF8A80) else Color(0xFF80DEEA),
                fontSize = 12.sp,
                fontWeight = if (isValidationWarning) FontWeight.Bold else FontWeight.Medium
            )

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
                    onClick = {
                        onIntent(
                            ControllerIntent.ConfirmCalibrationClicked(
                                floorWidthMeters = floorWidthMeters,
                                floorHeightMeters = floorHeightMeters
                            )
                        )
                    },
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
                        text = "Confirm Quad",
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
