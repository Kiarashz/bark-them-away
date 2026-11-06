package com.example.robotjcontrolerfixedcamera_as.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * Main screen hosting the overhead camera viewport (wired in Slice 2) and TelemetryHudPanel.
 */
@Composable
fun ControllerScreen(
    viewModel: ControllerViewModel,
    modifier: Modifier = Modifier
) {
    val telemetry by viewModel.telemetry.collectAsState()

    Scaffold(
        modifier = modifier.fillMaxSize()
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF0A0A0A))
                .padding(innerPadding)
        ) {
            // Camera viewport area (Live CameraX & ArUco overlay added in Slice 2)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp),
                contentAlignment = Alignment.TopCenter
            ) {
                Text(
                    text = "RobotJ Fixed-Camera Controller",
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium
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
