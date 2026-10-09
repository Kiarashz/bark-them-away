package com.example.barkingdog

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale

object DashboardOverlayMapper {
    fun getFsmStateLabel(uiState: RobotFsmUiState): String {
        return when (uiState.fsmState) {
            RobotFsmState.IDLE -> "IDLE (Heartbeat in ${uiState.heartbeatSecondsRemaining}s)"
            RobotFsmState.TRACKING -> "TRACKING CAT (${String.format(Locale.US, "%.1f", uiState.trackingSecondsRemaining)}s left)"
            RobotFsmState.RETURNING -> "RETURNING TO ORIGIN (${uiState.returnStepCurrent}/${uiState.returnStepTotal})"
            RobotFsmState.ERROR -> "EMERGENCY STOP / ERROR"
        }
    }

    fun getFsmBadgeColor(fsmState: RobotFsmState): Color {
        return when (fsmState) {
            RobotFsmState.IDLE -> Color(0xFF0288D1)     // Blue
            RobotFsmState.TRACKING -> Color(0xFFD32F2F) // Red
            RobotFsmState.RETURNING -> Color(0xFF388E3C)// Green
            RobotFsmState.ERROR -> Color(0xFFC2185B)    // Dark Red
        }
    }

    fun getConnectionStatusLabel(status: RobotConnectionStatus): String {
        return when (status) {
            RobotConnectionStatus.CONNECTED -> "CONNECTED"
            RobotConnectionStatus.CONNECTING -> "CONNECTING..."
            RobotConnectionStatus.SCANNING -> "SCANNING..."
            RobotConnectionStatus.ERROR -> "ERROR"
            RobotConnectionStatus.DISCONNECTED -> "DISCONNECTED"
            RobotConnectionStatus.IDLE -> "DISCONNECTED"
        }
    }

    fun getConnectionBadgeColor(status: RobotConnectionStatus): Color {
        return when (status) {
            RobotConnectionStatus.CONNECTED -> Color(0xFF2E7D32)
            RobotConnectionStatus.CONNECTING, RobotConnectionStatus.SCANNING -> Color(0xFFF57C00)
            RobotConnectionStatus.ERROR -> Color(0xFFD32F2F)
            RobotConnectionStatus.DISCONNECTED, RobotConnectionStatus.IDLE -> Color(0xFF616161)
        }
    }
}

/**
 * Top telemetry banner and floating emergency stop overlay for Robot J.
 */
@Composable
fun RobotDashboardOverlay(
    uiState: RobotFsmUiState,
    onEmergencyStopClick: () -> Unit,
    onResetErrorClick: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    Box(modifier = modifier.fillMaxSize()) {
        // Top Telemetry Banner
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp)
                .align(Alignment.TopCenter),
            shape = RoundedCornerShape(12.dp),
            colors = CardDefaults.cardColors(containerColor = Color.Black.copy(alpha = 0.80f))
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                // Row 1: BLE Connection Status & Journal Counter
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val statusText = DashboardOverlayMapper.getConnectionStatusLabel(uiState.connectionStatus)
                    val statusColor = DashboardOverlayMapper.getConnectionBadgeColor(uiState.connectionStatus)

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .width(10.dp)
                                .height(10.dp)
                                .background(statusColor, shape = CircleShape)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Robot J: $statusText",
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    Text(
                        text = "Journal: ${uiState.journalSize} logs",
                        color = Color.LightGray,
                        fontSize = 12.sp
                    )
                }

                // Row 2: FSM State Banner
                val fsmText = DashboardOverlayMapper.getFsmStateLabel(uiState)
                val fsmColor = DashboardOverlayMapper.getFsmBadgeColor(uiState.fsmState)

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(fsmColor, shape = RoundedCornerShape(6.dp))
                        .padding(vertical = 6.dp, horizontal = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = fsmText,
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        // Floating Emergency Stop Button (Bottom Right)
        Column(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (uiState.fsmState == RobotFsmState.ERROR) {
                Button(
                    onClick = onResetErrorClick,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0288D1)),
                    shape = RoundedCornerShape(24.dp)
                ) {
                    Text("🔄 Reset State", color = Color.White, fontWeight = FontWeight.Bold)
                }
            }

            Button(
                onClick = onEmergencyStopClick,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD32F2F)),
                shape = RoundedCornerShape(28.dp),
                elevation = ButtonDefaults.buttonElevation(defaultElevation = 8.dp)
            ) {
                Text(
                    text = "🛑 EMERGENCY STOP",
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(vertical = 4.dp, horizontal = 6.dp)
                )
            }
        }
    }
}
