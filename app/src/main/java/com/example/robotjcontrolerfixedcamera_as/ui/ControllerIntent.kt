package com.example.robotjcontrolerfixedcamera_as.ui

import com.example.robotjcontrolerfixedcamera_as.domain.model.Point2D
import com.example.robotjcontrolerfixedcamera_as.domain.model.PointBTargetingMode

/**
 * Strongly-typed operator UI intents dispatched from Jetpack Compose to ControllerViewModel.
 * In feature 002-single-destination-waypoint, manual waypoint mode buttons ("Set Point A",
 * "Set Point B", "START NAV", "RESET") are removed: once BLE connects, any camera preview tap
 * outside calibration mode dispatches [ScreenTappedForWaypoint] to set Point B and drive immediately.
 * In feature 004-cat-detection-auto-target, [TargetingModeChanged] switches between Manual Mode
 * (default on launch and BLE connect) and Auto Cat-Detection Mode.
 */
sealed interface ControllerIntent {
    data object ConnectBleClicked : ControllerIntent
    data object DisconnectBleClicked : ControllerIntent
    data class ManualDriveChanged(val leftPwm: Int, val rightPwm: Int) : ControllerIntent
    data object ToggleRecalibrateClicked : ControllerIntent
    data class UpdateCalibrationHandle(val index: Int, val newPointPx: Point2D) : ControllerIntent
    data class MarkerSizeCmChanged(val inputText: String) : ControllerIntent
    data object AutoCalibrateClicked : ControllerIntent
    data object AddCalibrationSampleClicked : ControllerIntent
    data object ConfirmAutoCalibrationClicked : ControllerIntent
    data class ConfirmCalibrationClicked(
        val floorWidthMeters: Double = 2.0,
        val floorHeightMeters: Double = 1.5
    ) : ControllerIntent
    data object ResetCalibrationClicked : ControllerIntent
    data class ScreenTappedForWaypoint(val tapPointPx: Point2D) : ControllerIntent
    data class TargetingModeChanged(val mode: PointBTargetingMode) : ControllerIntent
    data object EmergencyStopClicked : ControllerIntent
    data object AcknowledgeEmergencyStopClicked : ControllerIntent
}
