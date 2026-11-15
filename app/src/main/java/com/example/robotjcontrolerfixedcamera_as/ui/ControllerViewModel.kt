package com.example.robotjcontrolerfixedcamera_as.ui

import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.robotjcontrolerfixedcamera_as.audio.NoOpRepellentSoundPlayer
import com.example.robotjcontrolerfixedcamera_as.audio.RepellentSoundPlayer
import com.example.robotjcontrolerfixedcamera_as.ble.BleTransportDriver
import com.example.robotjcontrolerfixedcamera_as.control.ClosedLoopNavigationCoordinator
import com.example.robotjcontrolerfixedcamera_as.control.OpticalWatchdog
import com.example.robotjcontrolerfixedcamera_as.control.PidMotionController
import com.example.robotjcontrolerfixedcamera_as.control.WatchdogAction
import com.example.robotjcontrolerfixedcamera_as.domain.model.DetectedCat
import com.example.robotjcontrolerfixedcamera_as.domain.model.DetectedMarker
import com.example.robotjcontrolerfixedcamera_as.domain.model.HomographyCalibration
import com.example.robotjcontrolerfixedcamera_as.domain.model.MotorCommand
import com.example.robotjcontrolerfixedcamera_as.domain.model.NavigationWaypoints
import com.example.robotjcontrolerfixedcamera_as.domain.model.Point2D
import com.example.robotjcontrolerfixedcamera_as.domain.model.PointBTargetingMode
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
import kotlin.random.Random
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Coordinates operator UI intents, SystemStateMachine transitions, BLE motor actuation,
 * live ArUco marker vision telemetry, 4-point floor homography projection, direct tap-to-drive
 * Point B destination selection (with implied Point A from the robot's standing position),
 * automatic cat detection targeting with random repellent sound playback (and 15s holdover),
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
    private val thermalAdaptationManager: ThermalAdaptationManager = ThermalAdaptationManager(),
    private val repellentSoundPlayer: RepellentSoundPlayer = NoOpRepellentSoundPlayer,
    private val random: Random = Random.Default,
    private val clockMs: () -> Long = { SystemClock.elapsedRealtime() }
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

    private val _thermalPolicy = MutableStateFlow(ThermalAdaptationPolicy())
    val thermalPolicy: StateFlow<ThermalAdaptationPolicy> = _thermalPolicy.asStateFlow()

    private var hasInitializedDefaultFrameSize = calibrationRepository.hasSavedCalibration()
    private var isHomographyCalibrated: Boolean = true
    private var preEditCalibration: HomographyCalibration? = null
    private var repellentHoldoverJob: Job? = null
    private var lastCatDetectedTimestampMs: Long = 0L

    private val navigationCoordinator = ClosedLoopNavigationCoordinator(
        scope = viewModelScope,
        stateMachine = stateMachine,
        bleDriver = bleDriver,
        pidController = pidController,
        opticalWatchdog = opticalWatchdog,
        clockMs = clockMs,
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
                    tickUpdate.isArrived -> if (current.targetingMode == PointBTargetingMode.AUTO_CAT_DETECTION) {
                        "ARRIVED at Cat Point B (within %.0f cm)! Scanning for next cat movement...".format(
                            _waypoints.value.toleranceRadiusMeters * 100.0
                        )
                    } else {
                        "ARRIVED at Point B (within %.0f cm)! Tap anywhere on the floor to send robot to a new Point B.".format(
                            _waypoints.value.toleranceRadiusMeters * 100.0
                        )
                    }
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
            var wasPreviouslyConnected = false
            bleDriver.connectionState.collect { bleStatus ->
                if (bleStatus.isConnected) {
                    wasPreviouslyConnected = true
                } else if (wasPreviouslyConnected &&
                    !bleStatus.isConnecting &&
                    stateMachine.state.value != SystemState.DISCONNECTED &&
                    stateMachine.state.value != SystemState.EMERGENCY_STOP
                ) {
                    wasPreviouslyConnected = false
                    navigationCoordinator.stopNavigationLoop(sendZeroCommand = false)
                    _waypoints.value = NavigationWaypoints()
                    stateMachine.onGattDisconnected()
                }
                _telemetry.update { current ->
                    current.copy(
                        systemState = stateMachine.state.value,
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
        } ?: run {
            groundPoseSmoother.reset()
            null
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
     * Safely halts active autonomous navigation, stops repellent audio, and zeroes motors if the activity is backgrounded.
     */
    fun onActivityPaused() {
        stopRepellentSound()
        val currentState = stateMachine.state.value
        if (currentState == SystemState.NAVIGATING || currentState == SystemState.TRACKING_LOST) {
            navigationCoordinator.stopNavigationLoop(sendZeroCommand = true)
            stateMachine.onPauseNavigationRequested()
            val stopCmd = MotorCommand.stop(clockMs())
            _telemetry.update { current ->
                current.copy(
                    lastMotorCommand = stopCmd,
                    alertMessage = "Session paused in background. Tap floor to resume driving to Point B."
                )
            }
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
            is ControllerIntent.ScreenTappedForWaypoint -> handleScreenTappedForWaypoint(intent.tapPointPx)
            is ControllerIntent.TargetingModeChanged -> handleTargetingModeChanged(intent.mode)
            ControllerIntent.EmergencyStopClicked -> handleEmergencyStop()
            ControllerIntent.AcknowledgeEmergencyStopClicked -> handleAcknowledgeEmergencyStop()
        }
    }

    private fun handleConnectBle() {
        if (!stateMachine.onConnectRequested(bleEnabled = true)) return
        // Always default to MANUAL mode whenever "Connect BLE" is tapped (FR-002, SC-001)
        // Note: Active cat repellent sound playback is NOT stopped by connecting BLE (007 FR-003, FR-006)
        _waypoints.value = NavigationWaypoints()
        _telemetry.update {
            it.copy(
                systemState = stateMachine.state.value,
                targetingMode = PointBTargetingMode.MANUAL,
                distanceToTargetMeters = null,
                alertMessage = "Connecting to Apitor Robot J..."
            )
        }
        viewModelScope.launch {
            val connected = bleDriver.startScanAndConnect(timeoutMs = 10_000L)
            if (connected) {
                stateMachine.onGattReady(isCalibratedAndWaypointsValid = isHomographyCalibrated)
                _telemetry.update { current ->
                    current.copy(
                        systemState = stateMachine.state.value,
                        targetingMode = PointBTargetingMode.MANUAL,
                        alertMessage = "Connected in Manual Mode! Tap anywhere inside the calibrated floor quad to send the robot to Point B, or switch to Auto (Cat) Mode."
                    )
                }
            } else {
                stateMachine.onConnectionFailedOrTimeout()
                _telemetry.update { current ->
                    current.copy(
                        systemState = stateMachine.state.value,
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
        _waypoints.value = NavigationWaypoints()
        bleDriver.disconnect()
        stateMachine.onGattDisconnected()
        _telemetry.update { current ->
            current.copy(
                systemState = stateMachine.state.value,
                bleDeviceName = null,
                detectedCat = null,
                distanceToTargetMeters = null,
                headingErrorDeg = 0.0,
                crossTrackErrorMeters = 0.0,
                lastMotorCommand = MotorCommand.stop(),
                alertMessage = null
            )
        }
    }

    private fun handleManualDrive(leftPwm: Int, rightPwm: Int) {
        val currentState = stateMachine.state.value
        if (currentState != SystemState.IDLE_UNSET &&
            currentState != SystemState.READY_CALIBRATED &&
            currentState != SystemState.ARRIVED
        ) {
            return
        }
        val command = MotorCommand(
            leftPwm = leftPwm,
            rightPwm = rightPwm,
            timestampMs = clockMs()
        )
        bleDriver.enqueueMotorCommand(command)
        _telemetry.update { current ->
            current.copy(lastMotorCommand = command)
        }
    }

    /**
     * Toggles interactive 4-corner floor calibration mode on/off (FR-HOM-02 / FR-014 / FR-001 / FR-008).
     * If triggered while NAVIGATING or TRACKING_LOST, halts motors and clears active Point B navigation first.
     * If triggered while already recalibrating ("Cancel"), reverts unsaved handle edits and exits full-screen mode.
     */
    private fun handleToggleRecalibrate() {
        val enteringRecalibrate = !_telemetry.value.isRecalibrating
        if (enteringRecalibrate) {
            stopRepellentSound()
            val currentState = stateMachine.state.value
            if (currentState == SystemState.NAVIGATING || currentState == SystemState.TRACKING_LOST) {
                navigationCoordinator.stopNavigationLoop(sendZeroCommand = true)
                stateMachine.onRecalibrateRequested()
                val stopCmd = MotorCommand.stop(clockMs())
                _telemetry.update {
                    it.copy(
                        systemState = stateMachine.state.value,
                        lastMotorCommand = stopCmd,
                        trackingLostRemainingMs = 0L
                    )
                }
            } else if (currentState == SystemState.READY_CALIBRATED || currentState == SystemState.ARRIVED) {
                stateMachine.onRecalibrateRequested()
            }

            preEditCalibration = _calibration.value
            _waypoints.value = NavigationWaypoints()
            _editingCornersPx.value = _calibration.value.imageCornersPx
            _telemetry.update { current ->
                current.copy(
                    systemState = stateMachine.state.value,
                    isRecalibrating = true,
                    detectedCat = null,
                    distanceToTargetMeters = null,
                    alertMessage = "Drag P0..P3 handles to floor corners, then tap Confirm Quad."
                )
            }
        } else {
            val restoredCal = preEditCalibration ?: _calibration.value
            preEditCalibration = null
            _calibration.value = restoredCal
            _editingCornersPx.value = restoredCal.imageCornersPx
            groundPoseSmoother.reset()

            if (stateMachine.state.value == SystemState.IDLE_UNSET && isHomographyCalibrated) {
                stateMachine.onCalibrationAndWaypointsConfirmed(
                    isHomographyValid = true,
                    areWaypointsInBounds = true
                )
            }

            _telemetry.update { current ->
                current.copy(
                    systemState = stateMachine.state.value,
                    isRecalibrating = false,
                    alertMessage = "Calibration editing cancelled. Tap inside the floor quad to set Point B."
                )
            }
        }
    }

    private fun handleUpdateCalibrationHandle(index: Int, newPointPx: Point2D) {
        if (index !in 0..3) return
        val (frameW, frameH) = _analyzedFrameSize.value
        val clampedPt = Point2D(
            x = newPointPx.x.coerceIn(0.0, frameW.coerceAtLeast(1).toDouble()),
            y = newPointPx.y.coerceIn(0.0, frameH.coerceAtLeast(1).toDouble())
        )
        val updatedCorners = _editingCornersPx.value.toMutableList().apply {
            this[index] = clampedPt
        }
        _editingCornersPx.value = updatedCorners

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
            }
        }
    }

    private fun handleConfirmCalibration(floorWidthMeters: Double, floorHeightMeters: Double) {
        val corners = _editingCornersPx.value
        if (!HomographyMath.isStrictlyConvexQuad(corners)) {
            _telemetry.update { current ->
                current.copy(
                    isRecalibrating = true,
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
            preEditCalibration = null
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
                    systemState = stateMachine.state.value,
                    isRecalibrating = false,
                    alertMessage = "Floor calibrated (%.1fm x %.1fm). Tap inside the floor quad to drive to Point B.".format(
                        savedCal.floorWidthMeters,
                        savedCal.floorHeightMeters
                    )
                )
            }
        } catch (e: IllegalArgumentException) {
            _telemetry.update { current ->
                current.copy(
                    isRecalibrating = true,
                    alertMessage = e.message ?: "Failed to compute floor homography."
                )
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
        preEditCalibration = resetCal
        groundPoseSmoother.reset()

        if (stateMachine.state.value == SystemState.READY_CALIBRATED) {
            stateMachine.onRecalibrateRequested()
        }

        _telemetry.update { current ->
            current.copy(
                systemState = stateMachine.state.value,
                alertMessage = "Calibration reset to default inset corners."
            )
        }
    }

    /**
     * Switches between Manual Tap Mode (PointBTargetingMode.MANUAL) and Auto Cat-Detection Mode
     * (PointBTargetingMode.AUTO_CAT_DETECTION) per FR-001, FR-003, FR-010, and 007 FR-006.
     * Note: Repellent sound playback and cat detection remain active across both modes (`007 FR-006`).
     */
    private fun handleTargetingModeChanged(newMode: PointBTargetingMode) {
        val previousMode = _telemetry.value.targetingMode
        if (previousMode == newMode) return

        when (newMode) {
            PointBTargetingMode.MANUAL -> {
                // Switching from AUTO_CAT_DETECTION -> MANUAL immediately stops auto-retargeting,
                // halts any active auto-navigation, clears auto-assigned Point B, and restores
                // manual tap play, while keeping any active cat repellent sound playing (007 FR-006)
                val currentState = stateMachine.state.value
                val stopCmd = MotorCommand.stop(clockMs())
                if (currentState == SystemState.NAVIGATING ||
                    currentState == SystemState.TRACKING_LOST ||
                    currentState == SystemState.ARRIVED
                ) {
                    navigationCoordinator.stopNavigationLoop(sendZeroCommand = true)
                    stateMachine.onResetNavigation(isCalibratedAndWaypointsValid = isHomographyCalibrated)
                }
                _waypoints.value = NavigationWaypoints()
                _telemetry.update { current ->
                    current.copy(
                        systemState = stateMachine.state.value,
                        targetingMode = PointBTargetingMode.MANUAL,
                        distanceToTargetMeters = null,
                        headingErrorDeg = 0.0,
                        crossTrackErrorMeters = 0.0,
                        lastMotorCommand = stopCmd,
                        alertMessage = "Switched to Manual Mode — tap anywhere inside the floor quad to set Point B."
                    )
                }
            }

            PointBTargetingMode.AUTO_CAT_DETECTION -> {
                _telemetry.update { current ->
                    current.copy(
                        targetingMode = PointBTargetingMode.AUTO_CAT_DETECTION,
                        alertMessage = "Auto (Cat) Mode enabled — scanning for cat inside calibrated floor area..."
                    )
                }
            }
        }
    }

    /**
     * Evaluates asynchronous ~5 Hz cat detection outputs in BOTH [PointBTargetingMode.MANUAL] and
     * [PointBTargetingMode.AUTO_CAT_DETECTION] modes (007 FR-001..FR-006):
     * - Projects `detectedCat.groundContactPx` through active floor homography H into metric floor coordinates.
     * - Sets volume to 100% and plays/sustains a randomly selected repellent `.mp3` track (with 15s holdover)
     *   in BOTH Manual Mode and Auto Mode whenever a cat is detected (and not in Emergency Stop / Recalibrate).
     * - In [PointBTargetingMode.MANUAL]: updates `detectedCat` telemetry for the overlay/HUD, but NEVER sets
     *   Point B or moves the robot (movement in Manual Mode is strictly via user tap inside the calibrated quad).
     * - In [PointBTargetingMode.AUTO_CAT_DETECTION]: validates preconditions (cat in floor bounds, BLE connected,
     *   robot visible and in floor bounds), applies the 0.15 m (15 cm) retargeting deadband, and automatically
     *   sets Point B to the cat's floor position to drive the robot toward the cat.
     */
    fun onCatDetectionProcessed(detectedCat: DetectedCat?) {
        if (_telemetry.value.isRecalibrating) {
            return
        }

        if (detectedCat == null) {
            // If cat leaves camera view, keep repellent sound playing for 15 seconds after last detection (005 FR-007)
            // and preserve last valid Point B until ARRIVED (004 Edge Case 4)
            _telemetry.update { current ->
                val scanningMsg = if (current.targetingMode == PointBTargetingMode.AUTO_CAT_DETECTION &&
                    stateMachine.state.value != SystemState.NAVIGATING &&
                    stateMachine.state.value != SystemState.TRACKING_LOST &&
                    current.detectedCat != null
                ) {
                    "Auto (Cat) Mode enabled — scanning for cat inside calibrated floor area..."
                } else {
                    current.alertMessage
                }
                current.copy(
                    detectedCat = null,
                    alertMessage = scanningMsg
                )
            }
            return
        }

        val currentState = stateMachine.state.value
        val activeCal = _calibration.value
        val floorW = activeCal.floorWidthMeters
        val floorH = activeCal.floorHeightMeters
        val catFloorPos = homographySolver.imageToFloor(detectedCat.groundContactPx, activeCal.matrixH)
        val catWithFloorPos = detectedCat.copy(floorPositionMeters = catFloorPos)

        // Precondition 1a: Emergency Stop Lock Check (FR-008)
        if (currentState == SystemState.EMERGENCY_STOP) {
            _telemetry.update { current ->
                current.copy(
                    detectedCat = catWithFloorPos,
                    alertMessage = "Cat detected at (%.2fm, %.2fm), but Emergency Stop is active — reset E-Stop first.".format(
                        catFloorPos.x,
                        catFloorPos.y
                    )
                )
            }
            return
        }

        // Enforce 100% volume and start/refresh loud random repellent sound playback immediately upon cat detection
        // in BOTH Manual Mode and Auto Mode (007 FR-001, FR-002, FR-003, FR-005)!
        onCatSightingForRepellentAudio()

        // In MANUAL mode: play the 100% volume alert sound and display cat telemetry,
        // but NEVER auto-set Point B or move the robot (007 FR-004, SC-002).
        if (_telemetry.value.targetingMode == PointBTargetingMode.MANUAL) {
            _telemetry.update { current ->
                val manualAlert = if (currentState != SystemState.NAVIGATING &&
                    currentState != SystemState.TRACKING_LOST
                ) {
                    "Cat detected at (%.2fm, %.2fm) — playing alert at 100%% volume! (Manual Mode: tap inside floor quad to move robot)".format(
                        catFloorPos.x,
                        catFloorPos.y
                    )
                } else {
                    current.alertMessage
                }
                current.copy(
                    detectedCat = catWithFloorPos,
                    alertMessage = manualAlert
                )
            }
            return
        }

        val isCatInsideFloorBounds = catFloorPos.x in 0.0..floorW && catFloorPos.y in 0.0..floorH
        if (!isCatInsideFloorBounds) {
            _telemetry.update { current ->
                current.copy(
                    detectedCat = catWithFloorPos,
                    alertMessage = "Cat detected at (%.2fm, %.2fm), but it is outside the calibrated floor area [0..%.1fm, 0..%.1fm].".format(
                        catFloorPos.x,
                        catFloorPos.y,
                        floorW,
                        floorH
                    )
                )
            }
            return
        }

        // Precondition 1b: BLE Connection Check (FR-008)
        if (currentState == SystemState.DISCONNECTED ||
            currentState == SystemState.CONNECTING ||
            !bleDriver.connectionState.value.isConnected
        ) {
            _telemetry.update { current ->
                current.copy(
                    detectedCat = catWithFloorPos,
                    alertMessage = "Cat detected at (%.2fm, %.2fm) — tap 'Connect BLE' first to chase cat.".format(
                        catFloorPos.x,
                        catFloorPos.y
                    )
                )
            }
            return
        }

        // Precondition 2: Robot Marker Visibility Check (FR-008)
        val currentMarker = _detectedMarker.value
        val currentPose = _telemetry.value.robotPose
        if (currentMarker == null || currentPose == null || currentState == SystemState.TRACKING_LOST) {
            _telemetry.update { current ->
                current.copy(
                    detectedCat = catWithFloorPos,
                    alertMessage = "Cat detected inside floor area, but robot is not found in the camera view."
                )
            }
            return
        }

        // Precondition 3: Robot Standing Inside Calibrated Floor Area Check (FR-008)
        if (!currentPose.isWithinBounds) {
            _telemetry.update { current ->
                current.copy(
                    detectedCat = catWithFloorPos,
                    alertMessage = "Cat detected, but robot is outside the expected calibrated floor area."
                )
            }
            return
        }

        // Precondition 4: 0.15 m (15 cm) Retargeting Deadband (FR-007)
        val existingPointB = _waypoints.value.pointBMeters
        if (existingPointB != null &&
            currentState == SystemState.NAVIGATING &&
            existingPointB.distanceTo(catFloorPos) < CAT_RETARGET_DEADBAND_METERS
        ) {
            _telemetry.update { current ->
                current.copy(detectedCat = catWithFloorPos)
            }
            return
        }

        // Auto-set Point B to cat's floor position, imply Point A from robot's standing position, and start/update navigation (FR-006)
        val impliedPointA = currentPose.positionMeters
        val updatedWaypoints = NavigationWaypoints(
            pointAMeters = impliedPointA,
            pointBMeters = catFloorPos
        )
        _waypoints.value = updatedWaypoints

        if (stateMachine.state.value == SystemState.IDLE_UNSET) {
            stateMachine.onCalibrationAndWaypointsConfirmed(
                isHomographyValid = isHomographyCalibrated,
                areWaypointsInBounds = true
            )
        }

        val started = stateMachine.onStartNavigationRequested(
            isHomographyValid = isHomographyCalibrated,
            areWaypointsInBounds = true,
            isPoseVisible = true
        )

        if (!started) {
            _telemetry.update { current ->
                current.copy(
                    detectedCat = catWithFloorPos,
                    alertMessage = "Cannot auto-set Point B from state ${stateMachine.state.value}."
                )
            }
            return
        }

        val newDistance = impliedPointA.distanceTo(catFloorPos)
        _telemetry.update { current ->
            current.copy(
                systemState = stateMachine.state.value,
                detectedCat = catWithFloorPos,
                distanceToTargetMeters = newDistance,
                alertMessage = "Cat detected at (%.2fm, %.2fm) — auto-driving to Point B!".format(
                    catFloorPos.x,
                    catFloorPos.y
                )
            )
        }

        navigationCoordinator.startNavigationLoop(
            poseProvider = { _telemetry.value.robotPose },
            waypointsProvider = { _waypoints.value }
        )
    }

    /**
     * Evaluates a direct tap on the camera preview screen to set Point B (destination)
     * and immediately start or retarget autonomous navigation from the robot's current
     * standing position (implied Point A) per FR-003..FR-009.
     */
    private fun handleScreenTappedForWaypoint(tapPointPx: Point2D) {
        if (_telemetry.value.isRecalibrating) {
            return
        }

        // In AUTO_CAT_DETECTION mode, manual screen taps do not overwrite Point B and prompt operator to switch modes (US3)
        if (_telemetry.value.targetingMode == PointBTargetingMode.AUTO_CAT_DETECTION) {
            _telemetry.update { current ->
                current.copy(
                    alertMessage = "Auto (Cat) mode is active — switch to Manual mode to tap Point B on the screen."
                )
            }
            return
        }

        val currentState = stateMachine.state.value

        // Stage 1a: Emergency Stop Lock Check
        if (currentState == SystemState.EMERGENCY_STOP) {
            _telemetry.update { current ->
                current.copy(
                    alertMessage = "Cannot set Point B: reset Emergency Stop first."
                )
            }
            return
        }

        // Stage 1b: BLE Connection Check (FR-004)
        if (currentState == SystemState.DISCONNECTED ||
            currentState == SystemState.CONNECTING ||
            !bleDriver.connectionState.value.isConnected
        ) {
            _telemetry.update { current ->
                current.copy(
                    alertMessage = "Cannot set Point B: tap 'Connect BLE' first to start."
                )
            }
            return
        }

        // Stage 2: Robot Marker Visibility Check (FR-005)
        val currentMarker = _detectedMarker.value
        val currentPose = _telemetry.value.robotPose
        if (currentMarker == null || currentPose == null || currentState == SystemState.TRACKING_LOST) {
            _telemetry.update { current ->
                current.copy(
                    alertMessage = "Cannot set Point B: robot is not found in the camera view."
                )
            }
            return
        }

        // Stage 3: Robot Standing Inside Expected Calibrated Area Check (FR-006)
        if (!currentPose.isWithinBounds) {
            _telemetry.update { current ->
                current.copy(
                    alertMessage = "Cannot set Point B: robot is outside the expected calibrated floor area."
                )
            }
            return
        }

        // Stage 4: Tapped Destination Inside Expected Calibrated Area Check (FR-007)
        val activeCal = _calibration.value
        val floorW = activeCal.floorWidthMeters
        val floorH = activeCal.floorHeightMeters
        val projectedMeters = homographySolver.imageToFloor(tapPointPx, activeCal.matrixH)

        val isTapInsideFloorBounds = projectedMeters.x in 0.0..floorW &&
            projectedMeters.y in 0.0..floorH

        if (!isTapInsideFloorBounds) {
            _telemetry.update { current ->
                current.copy(
                    alertMessage = "Cannot set Point B: tapped location (%.2fm, %.2fm) is outside the expected calibrated floor area [0..%.1fm, 0..%.1fm].".format(
                        projectedMeters.x,
                        projectedMeters.y,
                        floorW,
                        floorH
                    )
                )
            }
            return
        }

        // Stage 5: Valid Tap -> Imply Point A from robot's standing position, set Point B, and drive immediately (FR-008)
        val impliedPointA = currentPose.positionMeters
        val updatedWaypoints = NavigationWaypoints(
            pointAMeters = impliedPointA,
            pointBMeters = projectedMeters
        )
        _waypoints.value = updatedWaypoints

        if (stateMachine.state.value == SystemState.IDLE_UNSET) {
            stateMachine.onCalibrationAndWaypointsConfirmed(
                isHomographyValid = isHomographyCalibrated,
                areWaypointsInBounds = true
            )
        }

        val started = stateMachine.onStartNavigationRequested(
            isHomographyValid = isHomographyCalibrated,
            areWaypointsInBounds = true,
            isPoseVisible = true
        )

        if (!started) {
            _telemetry.update { current ->
                current.copy(
                    alertMessage = "Cannot set Point B from state ${stateMachine.state.value}."
                )
            }
            return
        }

        val newDistance = impliedPointA.distanceTo(projectedMeters)
        _telemetry.update { current ->
            current.copy(
                systemState = stateMachine.state.value,
                distanceToTargetMeters = newDistance,
                alertMessage = "Point B set at (%.2fm, %.2fm) — driving to destination.".format(
                    projectedMeters.x,
                    projectedMeters.y
                )
            )
        }

        navigationCoordinator.startNavigationLoop(
            poseProvider = { _telemetry.value.robotPose },
            waypointsProvider = { _waypoints.value }
        )
    }

    private fun onCatSightingForRepellentAudio() {
        lastCatDetectedTimestampMs = clockMs()
        // Always ensure volume is set to 100% upon cat detection (007 FR-001, SC-001)
        repellentSoundPlayer.setVolumeToMax()
        if (!_telemetry.value.isRepellentSoundPlaying) {
            startNextRandomRepellentTrack()
        }
        repellentHoldoverJob?.cancel()
        repellentHoldoverJob = viewModelScope.launch {
            delay(REPELLENT_HOLDOVER_MS)
            stopRepellentSound()
        }
    }

    private fun startNextRandomRepellentTrack() {
        val tracks = repellentSoundPlayer.availableTracks()
        if (tracks.isEmpty()) return
        repellentSoundPlayer.setVolumeToMax()
        val selectedTrack = tracks[random.nextInt(tracks.size)]
        val started = repellentSoundPlayer.playTrack(selectedTrack) {
            onRepellentTrackCompleted()
        }
        if (started) {
            _telemetry.update { current ->
                current.copy(
                    isRepellentSoundPlaying = true,
                    activeRepellentTrack = selectedTrack
                )
            }
        }
    }

    private fun onRepellentTrackCompleted() {
        val snapshot = _telemetry.value
        if (snapshot.isRepellentSoundPlaying &&
            !snapshot.isRecalibrating &&
            stateMachine.state.value != SystemState.EMERGENCY_STOP
        ) {
            startNextRandomRepellentTrack()
        }
    }

    private fun stopRepellentSound() {
        repellentHoldoverJob?.cancel()
        repellentHoldoverJob = null
        repellentSoundPlayer.stop()
        if (_telemetry.value.isRepellentSoundPlaying || _telemetry.value.activeRepellentTrack != null) {
            _telemetry.update { current ->
                current.copy(
                    isRepellentSoundPlaying = false,
                    activeRepellentTrack = null
                )
            }
        }
    }

    private fun handleEmergencyStop() {
        stopRepellentSound()
        navigationCoordinator.stopNavigationLoop(sendZeroCommand = false)
        _waypoints.value = NavigationWaypoints()
        stateMachine.onEmergencyStopPressed()
        bleDriver.sendEmergencyStopBurst()
        val stopCmd = MotorCommand.stop(clockMs())
        _telemetry.update { current ->
            current.copy(
                isRecalibrating = false,
                detectedCat = null,
                distanceToTargetMeters = null,
                lastMotorCommand = stopCmd,
                alertMessage = "EMERGENCY STOP ACTIVE — Motors halted ([0, 0] x3 sent)."
            )
        }
    }

    private fun handleAcknowledgeEmergencyStop() {
        val isConnected = bleDriver.connectionState.value.isConnected
        stateMachine.onManualResetConfirmed(
            isConnected = isConnected,
            isCalibratedAndWaypointsValid = isHomographyCalibrated
        )
        _telemetry.update { current ->
            current.copy(
                lastMotorCommand = MotorCommand.stop(),
                trackingLostRemainingMs = 0L,
                isOutOfBoundsFault = false,
                alertMessage = if (isConnected) {
                    "Emergency Stop reset. Tap inside the calibrated floor quad to set Point B."
                } else {
                    null
                }
            )
        }
    }

    override fun onCleared() {
        stopRepellentSound()
        repellentSoundPlayer.release()
        navigationCoordinator.stopNavigationLoop(sendZeroCommand = false)
        thermalAdaptationManager.releaseWakeLock()
        super.onCleared()
    }

    companion object {
        private const val DEFAULT_FRAME_WIDTH = 960
        private const val DEFAULT_FRAME_HEIGHT = 1280
        const val CAT_RETARGET_DEADBAND_METERS = 0.15
        const val REPELLENT_HOLDOVER_MS = 15_000L
    }
}
