package com.example.robotjcontrolerfixedcamera_as.ui

import com.example.robotjcontrolerfixedcamera_as.domain.model.Point2D

enum class WaypointSelectionMode {
    NONE,
    POINT_A,
    POINT_B
}

/**
 * Strongly-typed operator UI intents dispatched from Jetpack Compose to ControllerViewModel.
 */
sealed interface ControllerIntent {
    data object ConnectBleClicked : ControllerIntent
    data object DisconnectBleClicked : ControllerIntent
    data class ManualDriveChanged(val leftPwm: Int, val rightPwm: Int) : ControllerIntent
    data object ToggleRecalibrateClicked : ControllerIntent
    data class UpdateCalibrationHandle(val index: Int, val newPointPx: Point2D) : ControllerIntent
    data class ConfirmCalibrationClicked(
        val floorWidthMeters: Double = 2.0,
        val floorHeightMeters: Double = 1.5
    ) : ControllerIntent
    data object ResetCalibrationClicked : ControllerIntent
    data class SetWaypointModeSelected(val mode: WaypointSelectionMode) : ControllerIntent
    data class ScreenTappedForWaypoint(val tapPointPx: Point2D) : ControllerIntent
    data object StartNavigationClicked : ControllerIntent
    data object PauseNavigationClicked : ControllerIntent
    data object ResetNavigationClicked : ControllerIntent
    data object EmergencyStopClicked : ControllerIntent
    data object AcknowledgeEmergencyStopClicked : ControllerIntent
}
