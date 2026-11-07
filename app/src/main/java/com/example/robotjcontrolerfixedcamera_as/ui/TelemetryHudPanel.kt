package com.example.robotjcontrolerfixedcamera_as.ui

import android.os.PowerManager
import androidx.compose.foundation.BorderStroke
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
import com.example.robotjcontrolerfixedcamera_as.domain.model.NavigationWaypoints
import com.example.robotjcontrolerfixedcamera_as.domain.model.SystemState
import com.example.robotjcontrolerfixedcamera_as.domain.model.TelemetrySnapshot
import kotlin.math.roundToInt

/**
 * Telemetry HUD panel and action controls including BLE status, on-demand Floor Calibration
 * toolbar controls (FR-HOM-02 / FR-014), Waypoint A/B setup & Autonomous Navigation controls
 * (Set Point A, Set Point B, START NAV, PAUSE, RESET), ground pose & PID error telemetry
 * (Position, Heading, Δθ, Cross-Track Error e(t), Distance to B, Motor L/R PWM, FPS, Latency),
 * manual drive diagnostic sliders, persistent red EMERGENCY STOP button, and E-Stop modal.
 */
@Composable
fun TelemetryHudPanel(
    telemetry: TelemetrySnapshot,
    onIntent: (ControllerIntent) -> Unit,
    modifier: Modifier = Modifier,
    waypoints: NavigationWaypoints = NavigationWaypoints(),
    waypointSelectionMode: WaypointSelectionMode = WaypointSelectionMode.NONE,
    floorWidthMeters: Double = 2.0,
    floorHeightMeters: Double = 1.5
) {
    var manualLeftPwm by remember { mutableFloatStateOf(0f) }
    var manualRightPwm by remember { mutableFloatStateOf(0f) }

    val canManualDrive = telemetry.systemState == SystemState.IDLE_UNSET ||
        telemetry.systemState == SystemState.READY_CALIBRATED

    val isNavigating = telemetry.systemState == SystemState.NAVIGATING ||
        telemetry.systemState == SystemState.TRACKING_LOST

    val hasCompleteWaypoints = waypoints.isCompleteWithinBounds(
        floorWidthMeters = floorWidthMeters,
        floorHeightMeters = floorHeightMeters
    ) || (waypoints.pointBMeters != null && telemetry.robotPose?.isWithinBounds == true)

    val canStartNav = !telemetry.isRecalibrating &&
        (telemetry.systemState == SystemState.READY_CALIBRATED ||
            telemetry.systemState == SystemState.IDLE_UNSET ||
            telemetry.systemState == SystemState.ARRIVED) &&
        hasCompleteWaypoints &&
        telemetry.robotPose?.isWithinBounds == true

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
                    .height(40.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFFD32F2F),
                    contentColor = Color.White
                ),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(
                    text = "EMERGENCY STOP (E-STOP)",
                    fontSize = 14.sp,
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
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "State: ${telemetry.systemState.name}",
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold,
                            style = MaterialTheme.typography.bodySmall
                        )
                        val isThermalThrottled = telemetry.thermalStatusLevel >= PowerManager.THERMAL_STATUS_SEVERE
                        Text(
                            text = if (isThermalThrottled) {
                                "THERMAL THROTTLE (720p•15FPS•ROI)"
                            } else {
                                "Thermal: OK"
                            },
                            color = if (isThermalThrottled) Color(0xFFFF7043) else Color(0xFF81C784),
                            fontSize = 10.sp,
                            fontWeight = if (isThermalThrottled) FontWeight.Bold else FontWeight.Normal,
                            modifier = Modifier
                                .background(
                                    color = if (isThermalThrottled) Color(0x44FF5722) else Color(0x224CAF50),
                                    shape = RoundedCornerShape(4.dp)
                                )
                                .padding(horizontal = 5.dp, vertical = 1.dp)
                        )
                    }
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
                            modifier = Modifier.height(30.dp)
                        ) {
                            Text("Confirm Quad", fontSize = 11.sp)
                        }
                        OutlinedButton(
                            onClick = { onIntent(ControllerIntent.ResetCalibrationClicked) },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            modifier = Modifier.height(30.dp)
                        ) {
                            Text("Reset", color = Color.White, fontSize = 11.sp)
                        }
                    } else {
                        OutlinedButton(
                            onClick = { onIntent(ControllerIntent.ToggleRecalibrateClicked) },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.height(30.dp)
                        ) {
                            Text("Recalibrate Floor", color = Color(0xFF80DEEA), fontSize = 11.sp)
                        }
                    }

                    if (telemetry.systemState == SystemState.DISCONNECTED) {
                        Button(
                            onClick = { onIntent(ControllerIntent.ConnectBleClicked) },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.height(30.dp)
                        ) {
                            Text("Connect BLE", fontSize = 11.sp)
                        }
                    } else if (telemetry.systemState == SystemState.CONNECTING) {
                        OutlinedButton(
                            onClick = { onIntent(ControllerIntent.DisconnectBleClicked) },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.height(30.dp)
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
                            modifier = Modifier.height(30.dp)
                        ) {
                            Text("Disconnect", color = Color.White, fontSize = 11.sp)
                        }
                    }
                }
            }

            // Waypoint Setup & Autonomous Navigation Toolbar (FR-UI-06 / FR-019)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val isSettingA = waypointSelectionMode == WaypointSelectionMode.POINT_A
                val isSettingB = waypointSelectionMode == WaypointSelectionMode.POINT_B

                OutlinedButton(
                    onClick = {
                        onIntent(ControllerIntent.SetWaypointModeSelected(WaypointSelectionMode.POINT_A))
                    },
                    enabled = !isNavigating,
                    border = BorderStroke(
                        width = if (isSettingA) 2.dp else 1.dp,
                        color = if (isSettingA) Color(0xFF00E676) else Color(0x8800E676)
                    ),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = if (isSettingA) Color(0x3300E676) else Color.Transparent
                    ),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(30.dp)
                ) {
                    val labelA = waypoints.pointAMeters?.let {
                        "A:(%.1f,%.1f)".format(it.x, it.y)
                    } ?: "Set Point A"
                    Text(labelA, color = Color(0xFF81C784), fontSize = 10.sp, maxLines = 1)
                }

                OutlinedButton(
                    onClick = {
                        onIntent(ControllerIntent.SetWaypointModeSelected(WaypointSelectionMode.POINT_B))
                    },
                    enabled = !isNavigating,
                    border = BorderStroke(
                        width = if (isSettingB) 2.dp else 1.dp,
                        color = if (isSettingB) Color(0xFFFF5252) else Color(0x88FF5252)
                    ),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = if (isSettingB) Color(0x33FF5252) else Color.Transparent
                    ),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(30.dp)
                ) {
                    val labelB = waypoints.pointBMeters?.let {
                        "B:(%.1f,%.1f)".format(it.x, it.y)
                    } ?: "Set Point B"
                    Text(labelB, color = Color(0xFFFF8A80), fontSize = 10.sp, maxLines = 1)
                }

                if (isNavigating) {
                    Button(
                        onClick = { onIntent(ControllerIntent.PauseNavigationClicked) },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFF57C00)),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(30.dp)
                    ) {
                        Text("PAUSE", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                } else {
                    Button(
                        onClick = {
                            manualLeftPwm = 0f
                            manualRightPwm = 0f
                            onIntent(ControllerIntent.StartNavigationClicked)
                        },
                        enabled = canStartNav,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF2E7D32),
                            disabledContainerColor = Color(0xFF2C2C2C)
                        ),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(30.dp)
                    ) {
                        Text("START NAV", fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                }

                OutlinedButton(
                    onClick = {
                        manualLeftPwm = 0f
                        manualRightPwm = 0f
                        onIntent(ControllerIntent.ResetNavigationClicked)
                    },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    modifier = Modifier.height(30.dp)
                ) {
                    Text("RESET", color = Color.LightGray, fontSize = 10.sp)
                }
            }

            // Ground Pose & Navigation Telemetry Indicators (FR-UI-05 / FR-019)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF1E1E1E), RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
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

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    val distText = telemetry.distanceToTargetMeters?.let {
                        "Dist to B: %.2fm".format(it)
                    } ?: "Dist to B: --m"
                    Text(
                        text = distText,
                        color = if (telemetry.systemState == SystemState.ARRIVED) {
                            Color(0xFF00E676)
                        } else {
                            Color(0xFFFFEA00)
                        },
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = "Δθ: %+.1f°".format(telemetry.headingErrorDeg),
                        color = Color.LightGray,
                        fontSize = 11.sp
                    )
                    Text(
                        text = "CTE e(t): %+.2fm".format(telemetry.crossTrackErrorMeters),
                        color = Color.LightGray,
                        fontSize = 11.sp
                    )
                }
            }

            // Manual Diagnostic Drive Sliders (Side-by-Side Compact Layout)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF1A1A1A), RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 4.dp)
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
                        modifier = Modifier.height(22.dp)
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
                            .height(26.dp)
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
                            .height(26.dp)
                    )
                }
            }

            // TRACKING_LOST Recovery Countdown Banner (FR-021 / T050)
            if (telemetry.systemState == SystemState.TRACKING_LOST) {
                val remainingSec = (telemetry.trackingLostRemainingMs.coerceAtLeast(0L)) / 1000.0
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF4E342E), RoundedCornerShape(6.dp))
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "TRACKING LOST — Motors [0, 0] • Re-acquiring Tag",
                        color = Color(0xFFFFD54F),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "E-Stop in %.1fs".format(remainingSec),
                        color = Color(0xFFFFAB91),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            // Out-of-Bounds Boundary Protection Alert Banner (FR-012 / FR-015 / T050)
            if (telemetry.isOutOfBoundsFault || telemetry.robotPose?.isWithinBounds == false) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF5D1010), RoundedCornerShape(6.dp))
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "BOUNDARY FAULT: Robot outside calibrated floor quad [0..1]²",
                        color = Color(0xFFFF8A80),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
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
