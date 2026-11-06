package com.example.robotjcontrolerfixedcamera_as.ui

import android.util.Log
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.robotjcontrolerfixedcamera_as.vision.CameraFrameAnalyzer
import java.util.concurrent.Executors

/**
 * Main screen hosting the live overhead CameraX PreviewView, ArUco pose CameraOverlayCanvas,
 * and TelemetryHudPanel.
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

    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val cameraExecutor = remember {
        Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "CameraXAnalysisThread").apply { isDaemon = true }
        }
    }

    val frameAnalyzer = remember(viewModel) {
        CameraFrameAnalyzer(
            onFrameProcessed = { marker, fps, width, height ->
                viewModel.onVisionFrameProcessed(marker, fps, width, height)
            }
        )
    }

    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FIT_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }

    LaunchedEffect(hasCameraPermission, lifecycleOwner) {
        if (!hasCameraPermission) return@LaunchedEffect

        val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
        cameraProviderFuture.addListener(
            {
                try {
                    val cameraProvider = cameraProviderFuture.get()
                    val resolutionSelector = ResolutionSelector.Builder()
                        .setResolutionStrategy(
                            ResolutionStrategy(
                                Size(1280, 720),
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

                    // Set ultra-wide 0.5x zoom ratio so the stationary camera captures the entire room
                    val zoomState = camera.cameraInfo.zoomState.value
                    val targetZoomRatio = if (zoomState != null) {
                        DEFAULT_ULTRA_WIDE_ZOOM_RATIO.coerceIn(
                            zoomState.minZoomRatio,
                            zoomState.maxZoomRatio
                        )
                    } else {
                        DEFAULT_ULTRA_WIDE_ZOOM_RATIO
                    }
                    camera.cameraControl.setZoomRatio(targetZoomRatio)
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
            cameraExecutor.shutdown()
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize()
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF0A0A0A))
                .padding(innerPadding)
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
                    .padding(top = 12.dp)
                    .background(Color(0xAA121212), RoundedCornerShape(8.dp))
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                val tagStatus = detectedMarker?.let { m ->
                    "Tag #${m.id} | %.0f°".format(Math.toDegrees(m.headingRadPx))
                } ?: "Searching for ArUco Tag..."
                Text(
                    text = "RobotJ Vision Controller • $tagStatus",
                    color = Color.White,
                    style = MaterialTheme.typography.labelLarge
                )
            }

            TelemetryHudPanel(
                telemetry = telemetry,
                onIntent = viewModel::onIntent,
                modifier = Modifier.align(Alignment.BottomCenter)
            )
        }
    }
}

private const val DEFAULT_ULTRA_WIDE_ZOOM_RATIO = 0.5f
