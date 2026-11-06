package com.example.robotjcontrolerfixedcamera_as.ui

import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.robotjcontrolerfixedcamera_as.ble.BleTransportDriver
import com.example.robotjcontrolerfixedcamera_as.domain.model.DetectedMarker
import com.example.robotjcontrolerfixedcamera_as.domain.model.HomographyCalibration
import com.example.robotjcontrolerfixedcamera_as.domain.model.MotorCommand
import com.example.robotjcontrolerfixedcamera_as.domain.model.Point2D
import com.example.robotjcontrolerfixedcamera_as.domain.model.RobotPose
import com.example.robotjcontrolerfixedcamera_as.domain.model.SystemState
import com.example.robotjcontrolerfixedcamera_as.domain.model.TelemetrySnapshot
import com.example.robotjcontrolerfixedcamera_as.domain.state.SystemStateMachine
import com.example.robotjcontrolerfixedcamera_as.homography.CalibrationRepository
import com.example.robotjcontrolerfixedcamera_as.homography.HomographyMath
import com.example.robotjcontrolerfixedcamera_as.homography.HomographySolver
import com.example.robotjcontrolerfixedcamera_as.vision.PoseSmoother
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Coordinates operator UI intents, SystemStateMachine transitions, BLE motor actuation,
 * live ArUco marker vision telemetry, 4-point floor homography projection, and real-time
 * TelemetrySnapshot updates.
 */
class ControllerViewModel(
    private val bleDriver: BleTransportDriver,
    private val stateMachine: SystemStateMachine = SystemStateMachine(),
    private val calibrationRepository: CalibrationRepository = CalibrationRepository(),
    private val homographySolver: HomographySolver = HomographyMath,
    private val groundPoseSmoother: PoseSmoother = PoseSmoother()
) : ViewModel() {

    private val _telemetry = MutableStateFlow(TelemetrySnapshot())
    val telemetry: StateFlow<TelemetrySnapshot> = _telemetry.asStateFlow()

    private val _detectedMarker = MutableStateFlow<DetectedMarker?>(null)
    val detectedMarker: StateFlow<DetectedMarker?> = _detectedMarker.asStateFlow()

    private val _analyzedFrameSize = MutableStateFlow(Pair(DEFAULT_FRAME_WIDTH, DEFAULT_FRAME_HEIGHT))
    val analyzedFrameSize: StateFlow<Pair<Int, Int>> = _analyzedFrameSize.asStateFlow()

    private val _calibration = MutableStateFlow(
        calibrationRepository.loadOrDefault(DEFAULT_FRAME_WIDTH, DEFAULT_FRAME_HEIGHT)
    )
    val calibration: StateFlow<HomographyCalibration> = _calibration.asStateFlow()

    private val _editingCornersPx = MutableStateFlow(_calibration.value.imageCornersPx)
    val editingCornersPx: StateFlow<List<Point2D>> = _editingCornersPx.asStateFlow()

    private var hasInitializedDefaultFrameSize = calibrationRepository.hasSavedCalibration()

    init {
        viewModelScope.launch {
            stateMachine.state.collect { newState ->
                _telemetry.update { current ->
                    current.copy(systemState = newState)
                }
            }
        }

        viewModelScope.launch {
            bleDriver.connectionState.collect { bleStatus ->
                if (!bleStatus.isConnected &&
                    !bleStatus.isConnecting &&
                    stateMachine.state.value != SystemState.DISCONNECTED &&
                    stateMachine.state.value != SystemState.EMERGENCY_STOP
                ) {
                    stateMachine.onGattDisconnected()
                }
                _telemetry.update { current ->
                    current.copy(
                        bleDeviceName = bleStatus.deviceName,
                        alertMessage = bleStatus.errorMessage ?: current.alertMessage
                    )
                }
            }
        }
    }

    /**
     * Receives real-time vision pipeline outputs from [com.example.robotjcontrolerfixedcamera_as.vision.CameraFrameAnalyzer],
     * projects marker centroid and heading through the active 3x3 homography matrix H into ground coordinates,
     * and applies circular/coordinate EMA smoothing.
     */
    fun onVisionFrameProcessed(
        marker: DetectedMarker?,
        fps: Double,
        frameWidthPx: Int,
        frameHeightPx: Int
    ) {
        _detectedMarker.value = marker
        if (frameWidthPx > 0 && frameHeightPx > 0) {
            _analyzedFrameSize.value = Pair(frameWidthPx, frameHeightPx)
            if (!hasInitializedDefaultFrameSize && !_telemetry.value.isRecalibrating) {
                hasInitializedDefaultFrameSize = true
                val defaultCal = calibrationRepository.createDefaultCalibration(
                    frameWidthPx = frameWidthPx,
                    frameHeightPx = frameHeightPx,
                    floorWidthMeters = _calibration.value.floorWidthMeters,
                    floorHeightMeters = _calibration.value.floorHeightMeters
                )
                _calibration.value = defaultCal
                _editingCornersPx.value = defaultCal.imageCornersPx
            }
        }

        val activeCal = _calibration.value
        val floorW = activeCal.floorWidthMeters.coerceAtLeast(0.1)
        val floorH = activeCal.floorHeightMeters.coerceAtLeast(0.1)

        val pose = marker?.let { m ->
            val rawFloorPos = homographySolver.imageToFloor(m.centroidPx, activeCal.matrixH)
            val rawFloorHeading = homographySolver.transformHeading(
                centroidPx = m.centroidPx,
                headingRadPx = m.headingRadPx,
                matrixH = activeCal.matrixH
            )
            val unsmoothedPose = RobotPose(
                positionMeters = rawFloorPos,
                normalizedPosition = Point2D(rawFloorPos.x / floorW, rawFloorPos.y / floorH),
                headingRadFloor = rawFloorHeading,
                rawCentroidPx = m.centroidPx,
                rawCornersPx = m.cornersPx,
                markerId = m.id,
                timestampMs = m.timestampMs
            )
            groundPoseSmoother.smoothPose(
                pose = unsmoothedPose,
                floorWidthMeters = floorW,
                floorHeightMeters = floorH
            )
        }

        _telemetry.update { current ->
            current.copy(
                robotPose = pose,
                visionFps = fps,
                endToEndLatencyMs = marker?.detectionLatencyMs ?: current.endToEndLatencyMs
            )
        }
    }

    fun onIntent(intent: ControllerIntent) {
        when (intent) {
            ControllerIntent.ConnectBleClicked -> handleConnectBle()
            ControllerIntent.DisconnectBleClicked -> handleDisconnectBle()
            is ControllerIntent.ManualDriveChanged -> handleManualDrive(intent.leftPwm, intent.rightPwm)
            ControllerIntent.ToggleRecalibrateClicked -> handleToggleRecalibrate()
            is ControllerIntent.UpdateCalibrationHandle -> handleUpdateCalibrationHandle(
                index = intent.index,
                newPointPx = intent.newPointPx
            )
            is ControllerIntent.ConfirmCalibrationClicked -> handleConfirmCalibration(
                floorWidthMeters = intent.floorWidthMeters,
                floorHeightMeters = intent.floorHeightMeters
            )
            ControllerIntent.ResetCalibrationClicked -> handleResetCalibration()
            ControllerIntent.EmergencyStopClicked -> handleEmergencyStop()
            ControllerIntent.AcknowledgeEmergencyStopClicked -> handleAcknowledgeEmergencyStop()
            else -> {
                // Subsequent slice intents (Waypoint Navigation) wired in Slice 4-5
            }
        }
    }

    private fun handleConnectBle() {
        if (!stateMachine.onConnectRequested(bleEnabled = true)) return
        _telemetry.update { it.copy(alertMessage = null) }
        viewModelScope.launch {
            val connected = bleDriver.startScanAndConnect(timeoutMs = 10_000L)
            if (connected) {
                stateMachine.onGattReady(
                    isCalibratedAndWaypointsValid = calibrationRepository.hasSavedCalibration()
                )
            } else {
                stateMachine.onConnectionFailedOrTimeout()
                _telemetry.update { current ->
                    current.copy(
                        lastMotorCommand = MotorCommand.stop(),
                        alertMessage = bleDriver.connectionState.value.errorMessage
                            ?: "Failed to connect to Apitor Robot J"
                    )
                }
            }
        }
    }

    private fun handleDisconnectBle() {
        bleDriver.disconnect()
        stateMachine.onGattDisconnected()
        _telemetry.update { current ->
            current.copy(
                bleDeviceName = null,
                lastMotorCommand = MotorCommand.stop(),
                alertMessage = null
            )
        }
    }

    private fun handleManualDrive(leftPwm: Int, rightPwm: Int) {
        val currentState = stateMachine.state.value
        if (currentState != SystemState.IDLE_UNSET && currentState != SystemState.READY_CALIBRATED) {
            return
        }
        val command = MotorCommand(
            leftPwm = leftPwm,
            rightPwm = rightPwm,
            timestampMs = SystemClock.elapsedRealtime()
        )
        bleDriver.enqueueMotorCommand(command)
        _telemetry.update { current ->
            current.copy(lastMotorCommand = command)
        }
    }

    /**
     * Toggles interactive 4-corner floor calibration mode on/off (FR-HOM-02 / FR-014).
     * If triggered while NAVIGATING, pauses navigation and halts motors first.
     */
    private fun handleToggleRecalibrate() {
        val currentState = stateMachine.state.value
        if (currentState == SystemState.NAVIGATING) {
            stateMachine.onRecalibrateRequested()
            val stopCmd = MotorCommand.stop(SystemClock.elapsedRealtime())
            bleDriver.enqueueMotorCommand(stopCmd)
            _telemetry.update { it.copy(lastMotorCommand = stopCmd) }
        } else if (currentState == SystemState.READY_CALIBRATED || currentState == SystemState.ARRIVED) {
            stateMachine.onRecalibrateRequested()
        }

        val enteringRecalibrate = !_telemetry.value.isRecalibrating
        _editingCornersPx.value = _calibration.value.imageCornersPx
        _telemetry.update { current ->
            current.copy(
                isRecalibrating = enteringRecalibrate,
                alertMessage = if (enteringRecalibrate) {
                    "Drag P0..P3 handles to floor corners, then tap Confirm Quad."
                } else {
                    null
                }
            )
        }
    }

    private fun handleUpdateCalibrationHandle(index: Int, newPointPx: Point2D) {
        if (index !in 0..3) return
        val updatedCorners = _editingCornersPx.value.toMutableList().apply {
            this[index] = newPointPx
        }
        _editingCornersPx.value = updatedCorners

        // Live-update active homography matrix if the dragged quad remains strictly convex
        if (HomographyMath.isStrictlyConvexQuad(updatedCorners)) {
            try {
                val liveCal = homographySolver.computeHomography(
                    imageCornersPx = updatedCorners,
                    floorWidthMeters = _calibration.value.floorWidthMeters,
                    floorHeightMeters = _calibration.value.floorHeightMeters
                )
                _calibration.value = liveCal
                groundPoseSmoother.reset()
            } catch (_: IllegalArgumentException) {
                // Keep previous valid matrixH until corners are moved back to a non-singular position
            }
        }
    }

    private fun handleConfirmCalibration(floorWidthMeters: Double, floorHeightMeters: Double) {
        val corners = _editingCornersPx.value
        if (!HomographyMath.isStrictlyConvexQuad(corners)) {
            _telemetry.update { current ->
                current.copy(
                    alertMessage = "Invalid calibration quad: corners P0..P3 must form a convex quadrilateral."
                )
            }
            return
        }

        try {
            val savedCal = calibrationRepository.saveCalibration(
                imageCornersPx = corners,
                floorWidthMeters = floorWidthMeters,
                floorHeightMeters = floorHeightMeters
            )
            _calibration.value = savedCal
            _editingCornersPx.value = savedCal.imageCornersPx
            groundPoseSmoother.reset()

            if (stateMachine.state.value == SystemState.IDLE_UNSET) {
                stateMachine.onCalibrationAndWaypointsConfirmed(
                    isHomographyValid = true,
                    areWaypointsInBounds = true
                )
            }

            _telemetry.update { current ->
                current.copy(
                    isRecalibrating = false,
                    alertMessage = "Floor calibrated (%.1fm x %.1fm)".format(
                        savedCal.floorWidthMeters,
                        savedCal.floorHeightMeters
                    )
                )
            }
        } catch (e: IllegalArgumentException) {
            _telemetry.update { current ->
                current.copy(alertMessage = e.message ?: "Failed to compute floor homography.")
            }
        }
    }

    private fun handleResetCalibration() {
        val (frameW, frameH) = _analyzedFrameSize.value
        val resetCal = calibrationRepository.resetCalibration(
            frameWidthPx = frameW,
            frameHeightPx = frameH
        )
        _calibration.value = resetCal
        _editingCornersPx.value = resetCal.imageCornersPx
        groundPoseSmoother.reset()

        if (stateMachine.state.value == SystemState.READY_CALIBRATED) {
            stateMachine.onRecalibrateRequested()
        }

        _telemetry.update { current ->
            current.copy(
                alertMessage = "Calibration reset to default inset corners."
            )
        }
    }

    private fun handleEmergencyStop() {
        stateMachine.onEmergencyStopPressed()
        bleDriver.sendEmergencyStopBurst()
        val stopCmd = MotorCommand.stop(SystemClock.elapsedRealtime())
        _telemetry.update { current ->
            current.copy(
                isRecalibrating = false,
                lastMotorCommand = stopCmd,
                alertMessage = "EMERGENCY STOP ACTIVE — Motors halted ([0, 0] x3 sent)."
            )
        }
    }

    private fun handleAcknowledgeEmergencyStop() {
        val isConnected = bleDriver.connectionState.value.isConnected
        stateMachine.onManualResetConfirmed(
            isConnected = isConnected,
            isCalibratedAndWaypointsValid = calibrationRepository.hasSavedCalibration()
        )
        _telemetry.update { current ->
            current.copy(
                lastMotorCommand = MotorCommand.stop(),
                alertMessage = null
            )
        }
    }

    companion object {
        private const val DEFAULT_FRAME_WIDTH = 960
        private const val DEFAULT_FRAME_HEIGHT = 1280
    }
}
