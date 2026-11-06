package com.example.robotjcontrolerfixedcamera_as.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.robotjcontrolerfixedcamera_as.domain.model.SystemState
import com.example.robotjcontrolerfixedcamera_as.domain.model.TelemetrySnapshot
import kotlin.math.roundToInt

/**
 * Telemetry HUD panel and action controls including BLE status, on-demand Floor Calibration
 * toolbar controls (FR-HOM-02 / FR-014), ground pose telemetry, motor L/R PWM outputs,
 * manual drive diagnostic sliders, persistent red EMERGENCY STOP button, and E-Stop modal.
 */
@Composable
fun TelemetryHudPanel(
    telemetry: TelemetrySnapshot,
    onIntent: (ControllerIntent) -> Unit,
    modifier: Modifier = Modifier
) {
    var manualLeftPwm by remember { mutableFloatStateOf(0f) }
    var manualRightPwm by remember { mutableFloatStateOf(0f) }

    val canManualDrive = telemetry.systemState == SystemState.IDLE_UNSET ||
        telemetry.systemState == SystemState.READY_CALIBRATED

    Surface(
        modifier = modifier.fillMaxWidth(),
        color = Color(0xDD121212),
        shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            // Persistent high-visibility EMERGENCY STOP button (FR-UI-06 / Principle IV)
            Button(
                onClick = {
                    manualLeftPwm = 0f
                    manualRightPwm = 0f
                    onIntent(ControllerIntent.EmergencyStopClicked)
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(42.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFFD32F2F),
                    contentColor = Color.White
                ),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(
                    text = "EMERGENCY STOP (E-STOP)",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            // State, BLE Status & Floor Calibration Controls Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "State: ${telemetry.systemState.name}",
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        text = "BLE: ${telemetry.bleDeviceName ?: "Disconnected"}",
                        color = if (telemetry.bleDeviceName != null) Color(0xFF81C784) else Color(0xFFE57373),
                        style = MaterialTheme.typography.labelSmall
                    )
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (telemetry.isRecalibrating) {
                        Button(
                            onClick = { onIntent(ControllerIntent.ConfirmCalibrationClicked()) },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00897B)),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.height(32.dp)
                        ) {
                            Text("Confirm Quad", fontSize = 11.sp)
                        }
                        OutlinedButton(
                            onClick = { onIntent(ControllerIntent.ResetCalibrationClicked) },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            modifier = Modifier.height(32.dp)
                        ) {
                            Text("Reset", color = Color.White, fontSize = 11.sp)
                        }
                    } else {
                        OutlinedButton(
                            onClick = { onIntent(ControllerIntent.ToggleRecalibrateClicked) },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.height(32.dp)
                        ) {
                            Text("Recalibrate Floor", color = Color(0xFF80DEEA), fontSize = 11.sp)
                        }
                    }

                    if (telemetry.systemState == SystemState.DISCONNECTED) {
                        Button(
                            onClick = { onIntent(ControllerIntent.ConnectBleClicked) },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.height(32.dp)
                        ) {
                            Text("Connect BLE", fontSize = 11.sp)
                        }
                    } else if (telemetry.systemState == SystemState.CONNECTING) {
                        OutlinedButton(
                            onClick = { onIntent(ControllerIntent.DisconnectBleClicked) },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.height(32.dp)
                        ) {
                            Text("Cancel...", color = Color.White, fontSize = 11.sp)
                        }
                    } else {
                        OutlinedButton(
                            onClick = {
                                manualLeftPwm = 0f
                                manualRightPwm = 0f
                                onIntent(ControllerIntent.DisconnectBleClicked)
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.height(32.dp)
                        ) {
                            Text("Disconnect", color = Color.White, fontSize = 11.sp)
                        }
                    }
                }
            }

            // Ground Pose & Telemetry Indicators Row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF1E1E1E), RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                val pose = telemetry.robotPose
                val posText = if (pose != null) {
                    val headingDeg = Math.toDegrees(pose.headingRadFloor)
                    "Pos:(%.2f,%.2fm) θ:%.0f°".format(
                        pose.positionMeters.x,
                        pose.positionMeters.y,
                        headingDeg
                    )
                } else {
                    "Pos:(--,--) θ:--°"
                }
                Text(text = posText, color = Color.LightGray, fontSize = 11.sp)
                Text(
                    text = "PWM L/R: ${telemetry.lastMotorCommand.leftPwm}/${telemetry.lastMotorCommand.rightPwm}",
                    color = Color(0xFF64B5F6),
                    fontWeight = FontWeight.Medium,
                    fontSize = 11.sp
                )
                Text(
                    text = "FPS:%.1f | %dms".format(telemetry.visionFps, telemetry.endToEndLatencyMs),
                    color = Color.LightGray,
                    fontSize = 11.sp
                )
            }

            // Manual Diagnostic Drive Sliders (Side-by-Side Compact Layout)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF1A1A1A), RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 5.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Manual Drive (L: ${manualLeftPwm.roundToInt()}%, R: ${manualRightPwm.roundToInt()}%)",
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium
                    )
                    OutlinedButton(
                        onClick = {
                            manualLeftPwm = 0f
                            manualRightPwm = 0f
                            onIntent(ControllerIntent.ManualDriveChanged(0, 0))
                        },
                        enabled = canManualDrive,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        modifier = Modifier.height(24.dp)
                    ) {
                        Text("Zero Motors", color = Color.White, fontSize = 10.sp)
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Slider(
                        value = manualLeftPwm,
                        onValueChange = { value ->
                            manualLeftPwm = value
                            onIntent(
                                ControllerIntent.ManualDriveChanged(
                                    leftPwm = manualLeftPwm.roundToInt(),
                                    rightPwm = manualRightPwm.roundToInt()
                                )
                            )
                        },
                        valueRange = -100f..100f,
                        enabled = canManualDrive,
                        modifier = Modifier
                            .weight(1f)
                            .height(28.dp)
                    )

                    Slider(
                        value = manualRightPwm,
                        onValueChange = { value ->
                            manualRightPwm = value
                            onIntent(
                                ControllerIntent.ManualDriveChanged(
                                    leftPwm = manualLeftPwm.roundToInt(),
                                    rightPwm = manualRightPwm.roundToInt()
                                )
                            )
                        },
                        valueRange = -100f..100f,
                        enabled = canManualDrive,
                        modifier = Modifier
                            .weight(1f)
                            .height(28.dp)
                    )
                }
            }

            // Optional Alert Banner
            telemetry.alertMessage?.let { message ->
                Text(
                    text = message,
                    color = Color(0xFFFFB74D),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }

    // Emergency Stop Lock Modal (State Table guard for EMERGENCY_STOP)
    if (telemetry.systemState == SystemState.EMERGENCY_STOP) {
        AlertDialog(
            onDismissRequest = { /* Cannot dismiss without explicit operator reset */ },
            title = {
                Text(
                    text = "EMERGENCY STOP ACTIVE",
                    color = Color(0xFFD32F2F),
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column {
                    Text(
                        text = telemetry.alertMessage
                            ?: "All motor outputs have been forced to zero ([0, 0] x3 transmitted). Verify floor safety before resetting."
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Motor Output: PWM_L = 0, PWM_R = 0",
                        fontWeight = FontWeight.SemiBold
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        manualLeftPwm = 0f
                        manualRightPwm = 0f
                        onIntent(ControllerIntent.AcknowledgeEmergencyStopClicked)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF388E3C))
                ) {
                    Text("Reset Emergency Stop")
                }
            }
        )
    }
}
