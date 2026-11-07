package com.example.robotjcontrolerfixedcamera_as.ui

import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.robotjcontrolerfixedcamera_as.ble.BleTransportDriver
import com.example.robotjcontrolerfixedcamera_as.control.ClosedLoopNavigationCoordinator
import com.example.robotjcontrolerfixedcamera_as.control.OpticalWatchdog
import com.example.robotjcontrolerfixedcamera_as.control.PidMotionController
import com.example.robotjcontrolerfixedcamera_as.control.WatchdogAction
import com.example.robotjcontrolerfixedcamera_as.domain.model.DetectedMarker
import com.example.robotjcontrolerfixedcamera_as.domain.model.HomographyCalibration
import com.example.robotjcontrolerfixedcamera_as.domain.model.MotorCommand
import com.example.robotjcontrolerfixedcamera_as.domain.model.NavigationWaypoints
import com.example.robotjcontrolerfixedcamera_as.domain.model.Point2D
import com.example.robotjcontrolerfixedcamera_as.domain.model.RobotPose
import com.example.robotjcontrolerfixedcamera_as.domain.model.SystemState
import com.example.robotjcontrolerfixedcamera_as.domain.model.TelemetrySnapshot
import com.example.robotjcontrolerfixedcamera_as.domain.state.SystemStateMachine
import com.example.robotjcontrolerfixedcamera_as.homography.CalibrationRepository
import com.example.robotjcontrolerfixedcamera_as.homography.HomographyMath
import com.example.robotjcontrolerfixedcamera_as.homography.HomographySolver
import com.example.robotjcontrolerfixedcamera_as.thermal.ThermalAdaptationManager
import com.example.robotjcontrolerfixedcamera_as.thermal.ThermalAdaptationPolicy
import com.example.robotjcontrolerfixedcamera_as.vision.PoseSmoother
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Coordinates operator UI intents, SystemStateMachine transitions, BLE motor actuation,
 * live ArUco marker vision telemetry, 4-point floor homography projection, waypoint setup,
 * 20 Hz closed-loop PID navigation, and real-time TelemetrySnapshot updates.
 */
class ControllerViewModel(
    private val bleDriver: BleTransportDriver,
    private val stateMachine: SystemStateMachine = SystemStateMachine(),
    private val calibrationRepository: CalibrationRepository = CalibrationRepository(),
    private val homographySolver: HomographySolver = HomographyMath,
    private val groundPoseSmoother: PoseSmoother = PoseSmoother(),
    private val pidController: PidMotionController = PidMotionController(),
    private val opticalWatchdog: OpticalWatchdog = OpticalWatchdog(),
    private val thermalAdaptationManager: ThermalAdaptationManager = ThermalAdaptationManager()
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

    private val _waypoints = MutableStateFlow(NavigationWaypoints())
    val waypoints: StateFlow<NavigationWaypoints> = _waypoints.asStateFlow()

    private val _waypointSelectionMode = MutableStateFlow(WaypointSelectionMode.NONE)
    val waypointSelectionMode: StateFlow<WaypointSelectionMode> = _waypointSelectionMode.asStateFlow()

    private val _thermalPolicy = MutableStateFlow(ThermalAdaptationPolicy())
    val thermalPolicy: StateFlow<ThermalAdaptationPolicy> = _thermalPolicy.asStateFlow()

    private var hasInitializedDefaultFrameSize = calibrationRepository.hasSavedCalibration()
    private var isHomographyCalibrated: Boolean = true

    private val navigationCoordinator = ClosedLoopNavigationCoordinator(
        scope = viewModelScope,
        stateMachine = stateMachine,
        bleDriver = bleDriver,
        pidController = pidController,
        opticalWatchdog = opticalWatchdog,
        onTickUpdate = { tickUpdate ->
            val watchdog = tickUpdate.watchdogDecision
            _telemetry.update { current ->
                val isOutOfBounds = watchdog?.action == WatchdogAction.OUT_OF_BOUNDS_EMERGENCY_STOP ||
                    (current.isOutOfBoundsFault && stateMachine.state.value == SystemState.EMERGENCY_STOP)
                val remainingLostMs = when (watchdog?.action) {
                    WatchdogAction.ENTERED_TRACKING_LOST,
                    WatchdogAction.HOLDING_TRACKING_LOST -> watchdog.remainingRecoveryMs
                    else -> 0L
                }
                val message = when {
                    watchdog?.alertMessage != null -> watchdog.alertMessage
                    tickUpdate.isArrived -> "ARRIVED at Point B (within %.0f cm)!".format(
                        _waypoints.value.toleranceRadiusMeters * 100.0
                    )
                    tickUpdate.isPivotingInPlace -> "Pivoting in place (|Δθ| = %.0f°) to align with Point B...".format(
                        kotlin.math.abs(tickUpdate.headingErrorDeg)
                    )
                    else -> current.alertMessage
                }
                current.copy(
                    headingErrorDeg = tickUpdate.headingErrorDeg,
                    crossTrackErrorMeters = tickUpdate.crossTrackErrorMeters,
                    distanceToTargetMeters = tickUpdate.distanceToTargetMeters,
                    lastMotorCommand = tickUpdate.motorCommand,
                    endToEndLatencyMs = tickUpdate.endToEndLatencyMs,
                    trackingLostRemainingMs = remainingLostMs,
                    isOutOfBoundsFault = isOutOfBounds,
                    alertMessage = message
                )
            }
        }
    )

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
                    navigationCoordinator.stopNavigationLoop(sendZeroCommand = false)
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
     * applies circular/coordinate EMA smoothing, and updates passive navigation error preview when idle/ready.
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

        val activeWaypoints = _waypoints.value
        val targetB = activeWaypoints.pointBMeters
        val originA = activeWaypoints.pointAMeters
        val isNavigating = stateMachine.state.value == SystemState.NAVIGATING

        val previewDistance = if (!isNavigating && pose != null && targetB != null) {
            pose.positionMeters.distanceTo(targetB)
        } else if (targetB == null) {
            null
        } else {
            _telemetry.value.distanceToTargetMeters
        }

        val previewHeadingErrorDeg = if (!isNavigating && pose != null && targetB != null) {
            val desiredRad = pose.positionMeters.angleTo(targetB)
            Math.toDegrees(PidMotionController.normalizeAngleRad(desiredRad - pose.headingRadFloor))
        } else if (targetB == null) {
            0.0
        } else {
            _telemetry.value.headingErrorDeg
        }

        val previewCrossTrackMeters = if (!isNavigating && pose != null && originA != null && targetB != null) {
            PidMotionController.computeSignedCrossTrackError(pose.positionMeters, originA, targetB)
        } else if (targetB == null) {
            0.0
        } else {
            _telemetry.value.crossTrackErrorMeters
        }

        _telemetry.update { current ->
            current.copy(
                robotPose = pose,
                headingErrorDeg = previewHeadingErrorDeg,
                crossTrackErrorMeters = previewCrossTrackMeters,
                distanceToTargetMeters = previewDistance,
                visionFps = fps,
                endToEndLatencyMs = if (!isNavigating) {
                    marker?.detectionLatencyMs ?: current.endToEndLatencyMs
                } else {
                    current.endToEndLatencyMs
                }
            )
        }

        // Recompute thermal ROI crop around the latest upright marker centroid (or revert to null if lost)
        val (currentW, currentH) = _analyzedFrameSize.value
        _thermalPolicy.value = thermalAdaptationManager.onThermalStatusChanged(
            thermalStatus = _telemetry.value.thermalStatusLevel,
            lastKnownMarkerCentroidPx = marker?.centroidPx,
            frameWidthPx = currentW,
            frameHeightPx = currentH
        )
    }

    /**
     * Updates thermal status level from Android PowerManager and recomputes adaptive vision policy.
     */
    fun onThermalStatusChanged(thermalStatus: Int) {
        val (frameW, frameH) = _analyzedFrameSize.value
        val policy = thermalAdaptationManager.onThermalStatusChanged(
            thermalStatus = thermalStatus,
            lastKnownMarkerCentroidPx = _detectedMarker.value?.centroidPx,
            frameWidthPx = frameW,
            frameHeightPx = frameH
        )
        _thermalPolicy.value = policy
        _telemetry.update { current ->
            current.copy(thermalStatusLevel = thermalStatus)
        }
    }

    /**
     * Safely halts active autonomous navigation and zeroes motors if the activity is backgrounded.
     */
    fun onActivityPaused() {
        val currentState = stateMachine.state.value
        if (currentState == SystemState.NAVIGATING || currentState == SystemState.TRACKING_LOST) {
            handlePauseNavigation()
        }
        thermalAdaptationManager.releaseWakeLock()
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
            is ControllerIntent.SetWaypointModeSelected -> handleSetWaypointModeSelected(intent.mode)
            is ControllerIntent.ScreenTappedForWaypoint -> handleScreenTappedForWaypoint(intent.tapPointPx)
            ControllerIntent.StartNavigationClicked -> handleStartNavigation()
            ControllerIntent.PauseNavigationClicked -> handlePauseNavigation()
            ControllerIntent.ResetNavigationClicked -> handleResetNavigation()
            ControllerIntent.EmergencyStopClicked -> handleEmergencyStop()
            ControllerIntent.AcknowledgeEmergencyStopClicked -> handleAcknowledgeEmergencyStop()
        }
    }

    private fun areWaypointsValidForCurrentFloor(waypoints: NavigationWaypoints = _waypoints.value): Boolean {
        val cal = _calibration.value
        return isHomographyCalibrated && waypoints.isCompleteWithinBounds(
            floorWidthMeters = cal.floorWidthMeters,
            floorHeightMeters = cal.floorHeightMeters
        )
    }

    private fun syncCalibrationAndWaypointReadiness() {
        val currentState = stateMachine.state.value
        if (currentState == SystemState.IDLE_UNSET || currentState == SystemState.READY_CALIBRATED) {
            stateMachine.onCalibrationAndWaypointsConfirmed(
                isHomographyValid = isHomographyCalibrated,
                areWaypointsInBounds = areWaypointsValidForCurrentFloor()
            )
        }
    }

    private fun handleConnectBle() {
        if (!stateMachine.onConnectRequested(bleEnabled = true)) return
        _telemetry.update { it.copy(alertMessage = null) }
        viewModelScope.launch {
            val connected = bleDriver.startScanAndConnect(timeoutMs = 10_000L)
            if (connected) {
                stateMachine.onGattReady(
                    isCalibratedAndWaypointsValid = areWaypointsValidForCurrentFloor() ||
                        calibrationRepository.hasSavedCalibration()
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
        navigationCoordinator.stopNavigationLoop(sendZeroCommand = false)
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
        if (currentState == SystemState.NAVIGATING || currentState == SystemState.TRACKING_LOST) {
            navigationCoordinator.stopNavigationLoop(sendZeroCommand = true)
            stateMachine.onRecalibrateRequested()
            val stopCmd = MotorCommand.stop(SystemClock.elapsedRealtime())
            _telemetry.update { it.copy(lastMotorCommand = stopCmd) }
        } else if (currentState == SystemState.READY_CALIBRATED || currentState == SystemState.ARRIVED) {
            stateMachine.onRecalibrateRequested()
        }

        val enteringRecalibrate = !_telemetry.value.isRecalibrating
        if (enteringRecalibrate) {
            _waypointSelectionMode.value = WaypointSelectionMode.NONE
        }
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
            isHomographyCalibrated = true
            groundPoseSmoother.reset()

            if (stateMachine.state.value == SystemState.IDLE_UNSET ||
                stateMachine.state.value == SystemState.READY_CALIBRATED
            ) {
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

    private fun handleSetWaypointModeSelected(mode: WaypointSelectionMode) {
        if (_telemetry.value.isRecalibrating) {
            _telemetry.update { it.copy(isRecalibrating = false) }
        }
        val toggledMode = if (_waypointSelectionMode.value == mode) {
            WaypointSelectionMode.NONE
        } else {
            mode
        }
        _waypointSelectionMode.value = toggledMode

        val prompt = when (toggledMode) {
            WaypointSelectionMode.POINT_A ->
                "Tap inside the calibrated floor quad on the camera preview to set Point A (Start)."
            WaypointSelectionMode.POINT_B ->
                "Tap inside the calibrated floor quad on the camera preview to set Point B (Target)."
            WaypointSelectionMode.NONE -> null
        }
        _telemetry.update { current ->
            current.copy(alertMessage = prompt)
        }
    }

    private fun handleScreenTappedForWaypoint(tapPointPx: Point2D) {
        val selectionMode = _waypointSelectionMode.value
        if (selectionMode == WaypointSelectionMode.NONE || _telemetry.value.isRecalibrating) {
            return
        }

        val activeCal = _calibration.value
        val floorW = activeCal.floorWidthMeters
        val floorH = activeCal.floorHeightMeters
        val projectedMeters = homographySolver.imageToFloor(tapPointPx, activeCal.matrixH)

        val isInsideFloorBounds = projectedMeters.x in 0.0..floorW &&
            projectedMeters.y in 0.0..floorH

        if (!isInsideFloorBounds) {
            _telemetry.update { current ->
                current.copy(
                    alertMessage = "Waypoint rejected: (%.2fm, %.2fm) is outside calibrated floor bounds [0..%.1fm, 0..%.1fm].".format(
                        projectedMeters.x,
                        projectedMeters.y,
                        floorW,
                        floorH
                    )
                )
            }
            return
        }

        val currentWaypoints = _waypoints.value
        val updatedWaypoints = when (selectionMode) {
            WaypointSelectionMode.POINT_A -> currentWaypoints.copy(pointAMeters = projectedMeters)
            WaypointSelectionMode.POINT_B -> {
                // If Point A has not been explicitly placed yet and the robot marker is currently visible
                // inside bounds, automatically anchor Point A to the robot's current floor position.
                val autoPointA = currentWaypoints.pointAMeters
                    ?: _telemetry.value.robotPose?.takeIf { it.isWithinBounds }?.positionMeters
                currentWaypoints.copy(
                    pointAMeters = autoPointA,
                    pointBMeters = projectedMeters
                )
            }
            WaypointSelectionMode.NONE -> currentWaypoints
        }

        _waypoints.value = updatedWaypoints
        _waypointSelectionMode.value = WaypointSelectionMode.NONE

        if (stateMachine.state.value == SystemState.ARRIVED) {
            stateMachine.onResetNavigation(
                isCalibratedAndWaypointsValid = areWaypointsValidForCurrentFloor(updatedWaypoints)
            )
        } else {
            syncCalibrationAndWaypointReadiness()
        }

        val label = if (selectionMode == WaypointSelectionMode.POINT_A) "Point A" else "Point B"
        val currentPose = _telemetry.value.robotPose
        val newDistance = if (updatedWaypoints.pointBMeters != null && currentPose != null) {
            currentPose.positionMeters.distanceTo(updatedWaypoints.pointBMeters)
        } else {
            _telemetry.value.distanceToTargetMeters
        }

        _telemetry.update { current ->
            current.copy(
                distanceToTargetMeters = newDistance,
                alertMessage = "$label set at (%.2fm, %.2fm)".format(projectedMeters.x, projectedMeters.y)
            )
        }
    }

    private fun handleStartNavigation() {
        val currentWaypoints = _waypoints.value
        val currentPose = _telemetry.value.robotPose

        // If Point B is set and Point A is unset, default Point A to current robot pose if visible
        val effectiveWaypoints = if (currentWaypoints.pointAMeters == null &&
            currentWaypoints.pointBMeters != null &&
            currentPose != null &&
            currentPose.isWithinBounds
        ) {
            currentWaypoints.copy(pointAMeters = currentPose.positionMeters).also {
                _waypoints.value = it
            }
        } else {
            currentWaypoints
        }

        val waypointsValid = areWaypointsValidForCurrentFloor(effectiveWaypoints)
        if (!waypointsValid) {
            _telemetry.update { current ->
                current.copy(
                    alertMessage = "Cannot start navigation: set both Point A and Point B inside the calibrated floor quad."
                )
            }
            return
        }

        if (currentPose == null) {
            _telemetry.update { current ->
                current.copy(
                    alertMessage = "Cannot start navigation: robot ArUco marker is not currently visible."
                )
            }
            return
        }

        if (!currentPose.isWithinBounds) {
            _telemetry.update { current ->
                current.copy(
                    alertMessage = "Cannot start navigation: robot is outside the calibrated floor boundary."
                )
            }
            return
        }

        if (stateMachine.state.value == SystemState.IDLE_UNSET ||
            stateMachine.state.value == SystemState.ARRIVED
        ) {
            stateMachine.onResetNavigation(isCalibratedAndWaypointsValid = true)
        }

        val started = stateMachine.onStartNavigationRequested(
            isHomographyValid = isHomographyCalibrated,
            areWaypointsInBounds = true,
            isPoseVisible = true
        )

        if (!started) {
            _telemetry.update { current ->
                current.copy(
                    alertMessage = "Cannot start navigation from state ${stateMachine.state.value}."
                )
            }
            return
        }

        _waypointSelectionMode.value = WaypointSelectionMode.NONE
        _telemetry.update { current ->
            current.copy(
                isRecalibrating = false,
                alertMessage = "Autonomous navigation active -> driving toward Point B."
            )
        }

        navigationCoordinator.startNavigationLoop(
            poseProvider = { _telemetry.value.robotPose },
            waypointsProvider = { _waypoints.value }
        )
    }

    private fun handlePauseNavigation() {
        navigationCoordinator.stopNavigationLoop(sendZeroCommand = true)
        stateMachine.onPauseNavigationRequested()
        val stopCmd = MotorCommand.stop(SystemClock.elapsedRealtime())
        _telemetry.update { current ->
            current.copy(
                lastMotorCommand = stopCmd,
                alertMessage = "Navigation paused. Motors halted."
            )
        }
    }

    private fun handleResetNavigation() {
        navigationCoordinator.stopNavigationLoop(sendZeroCommand = true)
        _waypointSelectionMode.value = WaypointSelectionMode.NONE
        _waypoints.value = NavigationWaypoints()
        pidController.reset()

        stateMachine.onResetNavigation(
            isCalibratedAndWaypointsValid = calibrationRepository.hasSavedCalibration()
        )

        val stopCmd = MotorCommand.stop(SystemClock.elapsedRealtime())
        _telemetry.update { current ->
            current.copy(
                headingErrorDeg = 0.0,
                crossTrackErrorMeters = 0.0,
                distanceToTargetMeters = null,
                lastMotorCommand = stopCmd,
                alertMessage = "Waypoints A & B cleared and navigation reset."
            )
        }
    }

    private fun handleEmergencyStop() {
        navigationCoordinator.stopNavigationLoop(sendZeroCommand = false)
        _waypointSelectionMode.value = WaypointSelectionMode.NONE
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
            isCalibratedAndWaypointsValid = areWaypointsValidForCurrentFloor() ||
                calibrationRepository.hasSavedCalibration()
        )
        _telemetry.update { current ->
            current.copy(
                lastMotorCommand = MotorCommand.stop(),
                trackingLostRemainingMs = 0L,
                isOutOfBoundsFault = false,
                alertMessage = null
            )
        }
    }

    override fun onCleared() {
        navigationCoordinator.stopNavigationLoop(sendZeroCommand = false)
        thermalAdaptationManager.releaseWakeLock()
        super.onCleared()
    }

    companion object {
        private const val DEFAULT_FRAME_WIDTH = 960
        private const val DEFAULT_FRAME_HEIGHT = 1280
    }
}
