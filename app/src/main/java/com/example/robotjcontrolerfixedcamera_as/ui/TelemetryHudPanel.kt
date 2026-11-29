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
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.robotjcontrolerfixedcamera_as.domain.model.NavigationWaypoints
import com.example.robotjcontrolerfixedcamera_as.domain.model.PointBTargetingMode
import com.example.robotjcontrolerfixedcamera_as.domain.model.SystemState
import com.example.robotjcontrolerfixedcamera_as.domain.model.TelemetrySnapshot
import com.example.robotjcontrolerfixedcamera_as.thermal.ThermalStatusFormatter
import kotlin.math.roundToInt

/**
 * Telemetry HUD panel and action controls including BLE status, on-demand Floor Calibration
 * toolbar controls (FR-HOM-02 / FR-014), ground pose & PID error telemetry
 * (Position, Heading, Δθ, Cross-Track Error e(t), Distance to B, Motor L/R PWM, FPS, Latency),
 * manual drive diagnostic sliders, persistent red EMERGENCY STOP button, and E-Stop modal.
 *
 * Per feature 002-single-destination-waypoint (FR-001), "Set Point A", "Set Point B", "RESET",
 * and "START NAV" buttons are removed: once BLE connects, tapping directly on the floor preview
 * sets Point B and drives the robot there automatically.
 */
@Composable
fun TelemetryHudPanel(
    telemetry: TelemetrySnapshot,
    onIntent: (ControllerIntent) -> Unit,
    modifier: Modifier = Modifier,
    waypoints: NavigationWaypoints = NavigationWaypoints(),
    floorWidthMeters: Double = 2.0,
    floorHeightMeters: Double = 1.5
) {
    var manualLeftPwm by remember { mutableFloatStateOf(0f) }
    var manualRightPwm by remember { mutableFloatStateOf(0f) }

    val canManualDrive = telemetry.systemState == SystemState.IDLE_UNSET ||
        telemetry.systemState == SystemState.READY_CALIBRATED ||
        telemetry.systemState == SystemState.ARRIVED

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

            // Row 1: Full-width System State & Fixed Single-Line Thermal Badge
            val thermalBadge = ThermalStatusFormatter.format(telemetry.thermalStatusLevel)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "State: ${telemetry.systemState.name}",
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp)
                )

                Text(
                    text = thermalBadge.label,
                    color = if (thermalBadge.isThrottled) Color(0xFFFF7043) else Color(0xFF81C784),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Clip,
                    modifier = Modifier
                        .background(
                            color = if (thermalBadge.isThrottled) Color(0x44FF5722) else Color(0x224CAF50),
                            shape = RoundedCornerShape(6.dp)
                        )
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                )
            }

            // Row 2: Full-width BLE Status & Floor Calibration / Connection Controls
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "BLE: ${telemetry.bleDeviceName ?: "Disconnected"}",
                    color = if (telemetry.bleDeviceName != null) Color(0xFF81C784) else Color(0xFFE57373),
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp)
                )

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = { onIntent(ControllerIntent.ToggleRecalibrateClicked) },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier.height(32.dp)
                    ) {
                        Text(
                            text = "Recalibrate Floor",
                            color = Color(0xFF80DEEA),
                            fontSize = 11.sp,
                            maxLines = 1
                        )
                    }

                    if (telemetry.systemState == SystemState.DISCONNECTED) {
                        Button(
                            onClick = { onIntent(ControllerIntent.ConnectBleClicked) },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.height(32.dp)
                        ) {
                            Text(
                                text = "Connect BLE",
                                fontSize = 11.sp,
                                maxLines = 1
                            )
                        }
                    } else if (telemetry.systemState == SystemState.CONNECTING) {
                        OutlinedButton(
                            onClick = { onIntent(ControllerIntent.DisconnectBleClicked) },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.height(32.dp)
                        ) {
                            Text(
                                text = "Cancel...",
                                color = Color.White,
                                fontSize = 11.sp,
                                maxLines = 1
                            )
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
                            Text(
                                text = "Disconnect",
                                color = Color.White,
                                fontSize = 11.sp,
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            // Point B Targeting Mode Switch Bar (FR-001, FR-002, FR-003)
            val isAutoCatMode = telemetry.targetingMode == PointBTargetingMode.AUTO_CAT_DETECTION
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        color = if (isAutoCatMode) Color(0xFF2E1D0E) else Color(0xFF1A242B),
                        shape = RoundedCornerShape(8.dp)
                    )
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 6.dp)
                ) {
                    Text(
                        text = if (isAutoCatMode) {
                            "Point B Mode: AUTO (Cat Detection)"
                        } else {
                            "Point B Mode: MANUAL (Tap Floor)"
                        },
                        color = if (isAutoCatMode) Color(0xFFFFB74D) else Color(0xFF80DEEA),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                    val cat = telemetry.detectedCat
                    val soundSuffix = if (telemetry.isRepellentSoundPlaying && telemetry.activeRepellentTrack != null) {
                        if (cat != null) {
                            " • 🔊 100% ${telemetry.activeRepellentTrack}"
                        } else {
                            " • 🔊 100% ${telemetry.activeRepellentTrack} (15s holdover)"
                        }
                    } else {
                        ""
                    }
                    val modeSubtext = if (isAutoCatMode) {
                        val baseCatText = if (cat != null && cat.floorPositionMeters != null) {
                            "Cat Locked (%.0f%%) at (%.2fm, %.2fm)".format(
                                cat.confidence * 100f,
                                cat.floorPositionMeters.x,
                                cat.floorPositionMeters.y
                            )
                        } else {
                            "Scanning for Cat inside floor quad..."
                        }
                        baseCatText + soundSuffix
                    } else {
                        val baseManualText = if (cat != null && cat.floorPositionMeters != null) {
                            "Cat Detected (%.0f%%) at (%.2fm, %.2fm) • Tap floor to move".format(
                                cat.confidence * 100f,
                                cat.floorPositionMeters.x,
                                cat.floorPositionMeters.y
                            )
                        } else {
                            "Tap anywhere inside floor quad to drive robot"
                        }
                        baseManualText + soundSuffix
                    }
                    Text(
                        text = modeSubtext,
                        color = if (telemetry.isRepellentSoundPlaying) Color(0xFFFFD54F) else Color.LightGray,
                        fontSize = 10.sp,
                        fontWeight = if (telemetry.isRepellentSoundPlaying) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (isAutoCatMode) "Auto (Cat)" else "Manual",
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Switch(
                        checked = isAutoCatMode,
                        onCheckedChange = { enabled ->
                            onIntent(
                                ControllerIntent.TargetingModeChanged(
                                    if (enabled) {
                                        PointBTargetingMode.AUTO_CAT_DETECTION
                                    } else {
                                        PointBTargetingMode.MANUAL
                                    }
                                )
                            )
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = Color(0xFFFF6D00),
                            uncheckedThumbColor = Color.White,
                            uncheckedTrackColor = Color(0xFF00897B)
                        ),
                        modifier = Modifier
                            .scale(0.8f)
                            .height(28.dp)
                    )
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
                    val targetB = waypoints.pointBMeters
                    val distText = if (targetB != null && telemetry.distanceToTargetMeters != null) {
                        "B:(%.2f,%.2fm) • Dist:%.2fm".format(
                            targetB.x,
                            targetB.y,
                            telemetry.distanceToTargetMeters
                        )
                    } else {
                        "B: Tap floor to set destination"
                    }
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

            // Fixed-Height Prioritized Live Status & Alert Slot (013-calibration-handles-stable-status)
            val statusBanner = HudStatusBannerFormatter.resolve(telemetry)
            val statusBgColor = when (statusBanner.severity) {
                HudStatusSeverity.FAULT -> Color(0xFF5D1010)
                HudStatusSeverity.WARNING -> Color(0xFF4E342E)
                HudStatusSeverity.INFO,
                HudStatusSeverity.IDLE -> Color(0xFF1A1A1A)
            }
            val statusTextColor = when (statusBanner.severity) {
                HudStatusSeverity.FAULT -> Color(0xFFFF8A80)
                HudStatusSeverity.WARNING -> Color(0xFFFFD54F)
                HudStatusSeverity.INFO -> Color(0xFFFFB74D)
                HudStatusSeverity.IDLE -> Color(0xFF9E9E9E)
            }
            val statusFontWeight = when (statusBanner.severity) {
                HudStatusSeverity.FAULT,
                HudStatusSeverity.WARNING -> FontWeight.Bold
                HudStatusSeverity.INFO -> FontWeight.Medium
                HudStatusSeverity.IDLE -> FontWeight.Normal
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(38.dp)
                    .background(statusBgColor, RoundedCornerShape(6.dp))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = statusBanner.primaryText,
                    color = statusTextColor,
                    fontSize = 11.sp,
                    lineHeight = 14.sp,
                    fontWeight = statusFontWeight,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                statusBanner.trailingBadgeText?.let { badge ->
                    Text(
                        text = badge,
                        color = Color(0xFFFFAB91),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
    }

    // Emergency Stop Lock Modal (State Table guard for EMERGENCY_STOP)
    if (telemetry.systemState == SystemState.EMERGENCY_STOP) {
        EmergencyStopModal(
            telemetry = telemetry,
            onAcknowledge = {
                manualLeftPwm = 0f
                manualRightPwm = 0f
                onIntent(ControllerIntent.AcknowledgeEmergencyStopClicked)
            }
        )
    }
}

/**
 * High-priority Emergency Stop lock modal dialog that cannot be dismissed without explicit operator reset.
 */
@Composable
fun EmergencyStopModal(
    telemetry: TelemetrySnapshot,
    onAcknowledge: () -> Unit
) {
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
                onClick = onAcknowledge,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF388E3C))
            ) {
                Text("Reset Emergency Stop")
            }
        }
    )
}
