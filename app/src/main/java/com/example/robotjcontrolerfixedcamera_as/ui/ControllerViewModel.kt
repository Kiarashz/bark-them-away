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
import com.example.robotjcontrolerfixedcamera_as.domain.model.ArUcoCalibrationSample
import com.example.robotjcontrolerfixedcamera_as.domain.model.AutoCalibrationSessionState
import com.example.robotjcontrolerfixedcamera_as.domain.model.CameraIntrinsics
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
import com.example.robotjcontrolerfixedcamera_as.homography.ArUcoFloorCalibrator
import com.example.robotjcontrolerfixedcamera_as.homography.AutoCalibrationSolveResult
import com.example.robotjcontrolerfixedcamera_as.homography.BurstCaptureUpdate
import com.example.robotjcontrolerfixedcamera_as.homography.CalibrationRepository
import com.example.robotjcontrolerfixedcamera_as.homography.CalibrationSampleCollector
import com.example.robotjcontrolerfixedcamera_as.homography.HomographyMath
import com.example.robotjcontrolerfixedcamera_as.homography.HomographySolver
import com.example.robotjcontrolerfixedcamera_as.vision.Camera2IntrinsicsExtractor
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
 * live ArUco marker vision telemetry, stationary ArUco `solvePnP` automatic floor calibration,
 * decoupled 4-point convex safe drive boundary management, direct tap-to-drive Point B selection,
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
    private val thermalAdaptationManager: com.example.robotjcontrolerfixedcamera_as.thermal.ThermalAdaptationManager =
        com.example.robotjcontrolerfixedcamera_as.thermal.ThermalAdaptationManager(),
    private val repellentSoundPlayer: RepellentSoundPlayer = NoOpRepellentSoundPlayer,
    private val random: Random = Random.Default,
    private val clockMs: () -> Long = { SystemClock.elapsedRealtime() },
    private val arUcoFloorCalibrator: ArUcoFloorCalibrator = ArUcoFloorCalibrator(),
    private val calibrationSampleCollector: CalibrationSampleCollector = CalibrationSampleCollector()
) : ViewModel() {

    private val initialLoadResult = calibrationRepository.loadCalibrationWithMigrationStatus()

    private val _telemetry = MutableStateFlow(
        TelemetrySnapshot(
            alertMessage = if (initialLoadResult.wasLegacyCleared) {
                "Floor calibration upgraded to ArUco Auto-Calibration. Tap 'Recalibrate Floor' to auto-calibrate."
            } else {
                null
            }
        )
    )
    val telemetry: StateFlow<TelemetrySnapshot> = _telemetry.asStateFlow()

    private val _detectedMarker = MutableStateFlow<DetectedMarker?>(null)
    val detectedMarker: StateFlow<DetectedMarker?> = _detectedMarker.asStateFlow()

    private val _analyzedFrameSize = MutableStateFlow(Pair(DEFAULT_FRAME_WIDTH, DEFAULT_FRAME_HEIGHT))
    val analyzedFrameSize: StateFlow<Pair<Int, Int>> = _analyzedFrameSize.asStateFlow()

    private val _calibration = MutableStateFlow(
        initialLoadResult.calibration
            ?: calibrationRepository.createDefaultCalibration(DEFAULT_FRAME_WIDTH, DEFAULT_FRAME_HEIGHT)
    )
    val calibration: StateFlow<HomographyCalibration> = _calibration.asStateFlow()

    private val _editingCornersPx = MutableStateFlow(_calibration.value.imageCornersPx)
    val editingCornersPx: StateFlow<List<Point2D>> = _editingCornersPx.asStateFlow()

    private val _isFloorCalibrated = MutableStateFlow(initialLoadResult.calibration != null)
    val isFloorCalibrated: StateFlow<Boolean> = _isFloorCalibrated.asStateFlow()

    private val _calibrationSession = MutableStateFlow(
        AutoCalibrationSessionState(
            markerSizeInputText = formatMarkerSizeCm(initialLoadResult.markerSizeCm),
            parsedMarkerSizeCm = initialLoadResult.markerSizeCm,
            candidateCalibration = initialLoadResult.calibration
        )
    )
    val calibrationSession: StateFlow<AutoCalibrationSessionState> = _calibrationSession.asStateFlow()

    private val _waypoints = MutableStateFlow(NavigationWaypoints())
    val waypoints: StateFlow<NavigationWaypoints> = _waypoints.asStateFlow()

    private val _thermalPolicy = MutableStateFlow(
        com.example.robotjcontrolerfixedcamera_as.thermal.ThermalAdaptationPolicy()
    )
    val thermalPolicy: StateFlow<com.example.robotjcontrolerfixedcamera_as.thermal.ThermalAdaptationPolicy> =
        _thermalPolicy.asStateFlow()

    private var hasInitializedDefaultFrameSize = initialLoadResult.calibration != null
    private var preEditCalibration: HomographyCalibration? = null
    private var preEditIsFloorCalibrated: Boolean = initialLoadResult.calibration != null
    private var latestCameraIntrinsics: CameraIntrinsics? = null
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
                        "ARRIVED at Point B (within %.0f cm)! Tap inside safe drive boundary to set a new Point B.".format(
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
     * Supplies upright [CameraIntrinsics] extracted from CameraX/Camera2 for the active lens.
     */
    fun onCameraIntrinsicsUpdated(intrinsics: CameraIntrinsics) {
        latestCameraIntrinsics = intrinsics
        val warning = if (intrinsics.isEstimated) {
            "Camera optics estimated — multi-spot Add Sample recommended for best accuracy."
        } else {
            null
        }
        _calibrationSession.update { it.copy(intrinsicsWarning = warning) }
    }

    /**
     * Receives real-time vision pipeline outputs from [com.example.robotjcontrolerfixedcamera_as.vision.CameraFrameAnalyzer],
     * feeds any active ArUco auto-calibration burst, projects marker centroid and heading through the active
     * 3x3 homography matrix H into ground coordinates, applies smoothing, and updates passive preview telemetry.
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
            if (!hasInitializedDefaultFrameSize && !_telemetry.value.isRecalibrating && !_isFloorCalibrated.value) {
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

        if (_telemetry.value.isRecalibrating) {
            _calibrationSession.update { it.copy(isMarkerCurrentlyVisible = marker != null) }
            if (calibrationSampleCollector.isActive) {
                processCalibrationBurstFrame(marker)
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
            val rawInSafeBoundary = activeCal.isFloorPointInSafeBoundary(rawFloorPos)
            val unsmoothedPose = RobotPose(
                positionMeters = rawFloorPos,
                normalizedPosition = Point2D(rawFloorPos.x / floorW, rawFloorPos.y / floorH),
                headingRadFloor = rawFloorHeading,
                rawCentroidPx = m.centroidPx,
                rawCornersPx = m.cornersPx,
                markerId = m.id,
                timestampMs = m.timestampMs,
                isWithinSafeBoundary = rawInSafeBoundary
            )
            groundPoseSmoother.smoothPose(
                pose = unsmoothedPose,
                floorWidthMeters = floorW,
                floorHeightMeters = floorH,
                isWithinSafeBoundaryCheck = { filteredPos ->
                    activeCal.isFloorPointInSafeBoundary(filteredPos)
                }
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

        val (currentW, currentH) = _analyzedFrameSize.value
        _thermalPolicy.value = thermalAdaptationManager.onThermalStatusChanged(
            thermalStatus = _telemetry.value.thermalStatusLevel,
            lastKnownMarkerCentroidPx = marker?.centroidPx,
            frameWidthPx = currentW,
            frameHeightPx = currentH
        )
    }

    private fun processCalibrationBurstFrame(marker: DetectedMarker?) {
        val update = calibrationSampleCollector.onFrame(marker, clockMs()) ?: return
        when (update) {
            is BurstCaptureUpdate.InProgress -> {
                _calibrationSession.update { current ->
                    current.copy(
                        isCapturingBurst = true,
                        captureProgressFrames = update.collectedFrames,
                        captureTargetFrames = update.targetFrames,
                        statusMessage = "Capturing steady marker (${update.collectedFrames}/${update.targetFrames})...",
                        isErrorStatus = false
                    )
                }
            }

            is BurstCaptureUpdate.Failed -> {
                _calibrationSession.update { current ->
                    current.copy(
                        isCapturingBurst = false,
                        captureProgressFrames = 0,
                        statusMessage = update.reason,
                        isErrorStatus = true
                    )
                }
                _telemetry.update { it.copy(alertMessage = update.reason) }
            }

            is BurstCaptureUpdate.Completed -> {
                val (frameW, frameH) = _analyzedFrameSize.value
                val intrinsics = (latestCameraIntrinsics ?: Camera2IntrinsicsExtractor.buildDefaultFovIntrinsics(
                    rawWidthPx = frameW,
                    rawHeightPx = frameH,
                    rotationDegrees = 0
                )).scaledToFrame(frameW, frameH)

                val currentSamples = _calibrationSession.value.samples
                val proposedSamples = currentSamples + update.sample
                val boundary = _editingCornersPx.value
                val safeBoundary = if (boundary.size == 4 && HomographyMath.isStrictlyConvexQuad(boundary)) {
                    boundary
                } else {
                    CalibrationRepository.defaultInsetCorners(frameW.toDouble(), frameH.toDouble())
                }

                when (val result = arUcoFloorCalibrator.calibrateFloor(proposedSamples, intrinsics, safeBoundary)) {
                    is AutoCalibrationSolveResult.Failure -> {
                        _calibrationSession.update { current ->
                            current.copy(
                                isCapturingBurst = false,
                                captureProgressFrames = 0,
                                statusMessage = result.reason,
                                isErrorStatus = true
                            )
                        }
                        _telemetry.update { it.copy(alertMessage = result.reason) }
                    }

                    is AutoCalibrationSolveResult.Success -> {
                        val cal = result.calibration
                        _calibration.value = cal
                        groundPoseSmoother.reset()
                        val summary = buildSolvedStatusSummary(
                            sampleCount = proposedSamples.size,
                            cal = cal,
                            warning = result.qualityWarning
                        )
                        _calibrationSession.update { current ->
                            current.copy(
                                isCapturingBurst = false,
                                captureProgressFrames = update.sample.frameCount,
                                samples = proposedSamples,
                                candidateCalibration = cal,
                                statusMessage = summary,
                                isErrorStatus = result.qualityWarning != null
                            )
                        }
                        _telemetry.update { it.copy(alertMessage = summary) }
                    }
                }
            }
        }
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
            is ControllerIntent.MarkerSizeCmChanged -> handleMarkerSizeCmChanged(intent.inputText)
            ControllerIntent.AutoCalibrateClicked -> handleStartBurstCapture(isAddSample = false)
            ControllerIntent.AddCalibrationSampleClicked -> handleStartBurstCapture(isAddSample = true)
            ControllerIntent.ConfirmAutoCalibrationClicked -> handleConfirmAutoCalibration()
            is ControllerIntent.ConfirmCalibrationClicked -> handleConfirmAutoCalibration()
            ControllerIntent.ResetCalibrationClicked -> handleResetCalibration()
            is ControllerIntent.ScreenTappedForWaypoint -> handleScreenTappedForWaypoint(intent.tapPointPx)
            is ControllerIntent.TargetingModeChanged -> handleTargetingModeChanged(intent.mode)
            ControllerIntent.EmergencyStopClicked -> handleEmergencyStop()
            ControllerIntent.AcknowledgeEmergencyStopClicked -> handleAcknowledgeEmergencyStop()
        }
    }

    private fun handleConnectBle() {
        if (!stateMachine.onConnectRequested(bleEnabled = true)) return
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
                val calibrated = _isFloorCalibrated.value
                stateMachine.onGattReady(isCalibratedAndWaypointsValid = calibrated)
                _telemetry.update { current ->
                    current.copy(
                        systemState = stateMachine.state.value,
                        targetingMode = PointBTargetingMode.MANUAL,
                        alertMessage = if (calibrated) {
                            "Connected in Manual Mode! Tap inside the safe drive boundary to send the robot to Point B, or switch to Auto (Cat) Mode."
                        } else {
                            "Connected! Floor not calibrated — tap 'Recalibrate Floor' and run Auto-Calibrate first."
                        }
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
     * Toggles full-screen ArUco floor calibration mode on/off.
     * Entering recalibration immediately halts motors and zeroes PWM `[0, 0]`;
     * cancelling reverts unsaved edits and restores prior calibration state.
     */
    private fun handleToggleRecalibrate() {
        val enteringRecalibrate = !_telemetry.value.isRecalibrating
        if (enteringRecalibrate) {
            stopRepellentSound()
            calibrationSampleCollector.cancel()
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

            val currentCal = _calibration.value
            preEditCalibration = currentCal
            preEditIsFloorCalibrated = _isFloorCalibrated.value
            _waypoints.value = NavigationWaypoints()
            _editingCornersPx.value = currentCal.imageCornersPx

            val savedMarkerCm = calibrationRepository.loadMarkerSizeCm()
            val existingAutoCandidate = if (_isFloorCalibrated.value && currentCal.isConfirmedAutoCalibrated) {
                currentCal
            } else {
                null
            }
            val entryMsg = if (existingAutoCandidate != null) {
                "Floor calibrated (%.1fm × %.1fm). Drag B0..B3 safe boundary or tap Auto-Calibrate to re-solve.".format(
                    existingAutoCandidate.floorWidthMeters,
                    existingAutoCandidate.floorHeightMeters
                )
            } else {
                AutoCalibrationSessionState.DEFAULT_STATUS_MESSAGE
            }

            _calibrationSession.update { current ->
                current.copy(
                    markerSizeInputText = formatMarkerSizeCm(savedMarkerCm),
                    parsedMarkerSizeCm = savedMarkerCm,
                    markerSizeError = null,
                    isCapturingBurst = false,
                    captureProgressFrames = 0,
                    samples = emptyList(),
                    candidateCalibration = existingAutoCandidate,
                    isMarkerCurrentlyVisible = _detectedMarker.value != null,
                    statusMessage = entryMsg,
                    isErrorStatus = false
                )
            }

            _telemetry.update { current ->
                current.copy(
                    systemState = stateMachine.state.value,
                    isRecalibrating = true,
                    detectedCat = null,
                    distanceToTargetMeters = null,
                    alertMessage = entryMsg
                )
            }
        } else {
            calibrationSampleCollector.cancel()
            val restoredCal = preEditCalibration ?: _calibration.value
            val restoredCalibratedFlag = preEditIsFloorCalibrated
            preEditCalibration = null
            _calibration.value = restoredCal
            _editingCornersPx.value = restoredCal.imageCornersPx
            _isFloorCalibrated.value = restoredCalibratedFlag
            groundPoseSmoother.reset()

            if (stateMachine.state.value == SystemState.IDLE_UNSET && restoredCalibratedFlag) {
                stateMachine.onCalibrationAndWaypointsConfirmed(
                    isHomographyValid = true,
                    areWaypointsInBounds = true
                )
            }

            _calibrationSession.update { current ->
                current.copy(
                    isCapturingBurst = false,
                    captureProgressFrames = 0,
                    samples = emptyList(),
                    candidateCalibration = if (restoredCalibratedFlag) restoredCal else null,
                    isErrorStatus = false
                )
            }

            _telemetry.update { current ->
                current.copy(
                    systemState = stateMachine.state.value,
                    isRecalibrating = false,
                    alertMessage = if (restoredCalibratedFlag) {
                        "Calibration editing cancelled. Tap inside safe drive boundary to set Point B."
                    } else {
                        "Calibration cancelled. Tap 'Recalibrate Floor' and run Auto-Calibrate before driving."
                    }
                )
            }
        }
    }

    private fun handleMarkerSizeCmChanged(inputText: String) {
        val parsed = inputText.trim().toDoubleOrNull()
        val isValid = parsed != null &&
            parsed.isFinite() &&
            parsed in HomographyCalibration.MIN_MARKER_SIZE_CM..HomographyCalibration.MAX_MARKER_SIZE_CM
        if (isValid) {
            calibrationRepository.saveMarkerSizeCm(parsed)
        }
        _calibrationSession.update { current ->
            current.copy(
                markerSizeInputText = inputText,
                parsedMarkerSizeCm = if (isValid) parsed else null,
                markerSizeError = if (isValid) {
                    null
                } else {
                    "Enter a marker size between %.0f and %.0f cm".format(
                        HomographyCalibration.MIN_MARKER_SIZE_CM,
                        HomographyCalibration.MAX_MARKER_SIZE_CM
                    )
                }
            )
        }
    }

    private fun handleStartBurstCapture(isAddSample: Boolean) {
        val session = _calibrationSession.value
        val markerSizeCm = session.parsedMarkerSizeCm
        if (markerSizeCm == null) {
            val msg = session.markerSizeError ?: "Enter a valid marker size (2.0–100.0 cm) first."
            _calibrationSession.update { it.copy(statusMessage = msg, isErrorStatus = true) }
            return
        }
        if (session.isCapturingBurst) return

        val existingSamples = if (isAddSample) session.samples else emptyList()
        if (existingSamples.size >= AutoCalibrationSessionState.MAX_SAMPLES) {
            _calibrationSession.update {
                it.copy(
                    statusMessage = "Maximum ${AutoCalibrationSessionState.MAX_SAMPLES} samples reached. Tap Confirm or Reset.",
                    isErrorStatus = false
                )
            }
            return
        }

        val (frameW, frameH) = _analyzedFrameSize.value
        calibrationSampleCollector.startBurst(
            markerSizeCm = markerSizeCm,
            nowMs = clockMs(),
            frameWidthPx = frameW,
            frameHeightPx = frameH,
            existingSamples = existingSamples
        )
        _calibrationSession.update { current ->
            current.copy(
                isCapturingBurst = true,
                captureProgressFrames = 0,
                samples = existingSamples,
                statusMessage = "Hold marker steady — capturing ${current.captureTargetFrames} frames...",
                isErrorStatus = false
            )
        }
    }

    /**
     * Updates the decoupled safe drive boundary handle [index] without mutating [matrixH] or [inverseMatrixH].
     */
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
            val activeCandidate = _calibrationSession.value.candidateCalibration
            if (activeCandidate != null) {
                try {
                    val boundaryUpdated = activeCandidate.withUpdatedSafeBoundary(updatedCorners)
                    _calibration.value = boundaryUpdated
                    _calibrationSession.update { it.copy(candidateCalibration = boundaryUpdated) }
                    groundPoseSmoother.reset()
                } catch (_: IllegalArgumentException) {
                }
            } else {
                try {
                    val previewDefault = homographySolver.computeHomography(
                        imageCornersPx = updatedCorners,
                        floorWidthMeters = _calibration.value.floorWidthMeters,
                        floorHeightMeters = _calibration.value.floorHeightMeters
                    ).copy(
                        calibrationMode = _calibration.value.calibrationMode,
                        markerSizeCm = _calibrationSession.value.parsedMarkerSizeCm
                            ?: HomographyCalibration.DEFAULT_MARKER_SIZE_CM
                    )
                    _calibration.value = previewDefault
                } catch (_: IllegalArgumentException) {
                }
            }
        }
    }

    private fun handleConfirmAutoCalibration() {
        val candidate = _calibrationSession.value.candidateCalibration
        if (candidate == null) {
            val msg = "Run Auto-Calibrate with an ArUco marker before confirming."
            _calibrationSession.update { it.copy(statusMessage = msg, isErrorStatus = true) }
            _telemetry.update { it.copy(isRecalibrating = true, alertMessage = msg) }
            return
        }

        val corners = _editingCornersPx.value
        if (!HomographyMath.isStrictlyConvexQuad(corners)) {
            val msg = "Invalid safe drive boundary: corners B0..B3 must form a convex quadrilateral."
            _calibrationSession.update { it.copy(statusMessage = msg, isErrorStatus = true) }
            _telemetry.update { it.copy(isRecalibrating = true, alertMessage = msg) }
            return
        }

        try {
            val finalCal = calibrationRepository.saveAutoCalibration(
                candidate.withUpdatedSafeBoundary(corners)
            )
            _calibration.value = finalCal
            _editingCornersPx.value = finalCal.imageCornersPx
            _isFloorCalibrated.value = true
            preEditCalibration = null
            preEditIsFloorCalibrated = true
            groundPoseSmoother.reset()

            if (stateMachine.state.value == SystemState.IDLE_UNSET ||
                stateMachine.state.value == SystemState.READY_CALIBRATED
            ) {
                stateMachine.onCalibrationAndWaypointsConfirmed(
                    isHomographyValid = true,
                    areWaypointsInBounds = true
                )
            }

            val doneMsg = "Floor calibrated (%.1fm × %.1fm, %s). Tap inside the safe drive boundary to set Point B.".format(
                finalCal.floorWidthMeters,
                finalCal.floorHeightMeters,
                finalCal.quality.name
            )
            _calibrationSession.update { current ->
                current.copy(
                    isCapturingBurst = false,
                    candidateCalibration = finalCal,
                    statusMessage = doneMsg,
                    isErrorStatus = false
                )
            }
            _telemetry.update { current ->
                current.copy(
                    systemState = stateMachine.state.value,
                    isRecalibrating = false,
                    alertMessage = doneMsg
                )
            }
        } catch (e: IllegalArgumentException) {
            val msg = e.message ?: "Failed to save floor calibration."
            _calibrationSession.update { it.copy(statusMessage = msg, isErrorStatus = true) }
            _telemetry.update { it.copy(isRecalibrating = true, alertMessage = msg) }
        }
    }

    private fun handleResetCalibration() {
        calibrationSampleCollector.cancel()
        val (frameW, frameH) = _analyzedFrameSize.value
        val resetCal = calibrationRepository.resetCalibration(
            frameWidthPx = frameW,
            frameHeightPx = frameH
        )
        _calibration.value = resetCal
        _editingCornersPx.value = resetCal.imageCornersPx
        _isFloorCalibrated.value = false
        preEditCalibration = resetCal
        preEditIsFloorCalibrated = false
        groundPoseSmoother.reset()

        if (stateMachine.state.value == SystemState.READY_CALIBRATED) {
            stateMachine.onRecalibrateRequested()
        }

        val resetMsg = "Calibration reset. Place ArUco marker on floor and tap Auto-Calibrate."
        _calibrationSession.update { current ->
            current.copy(
                isCapturingBurst = false,
                captureProgressFrames = 0,
                samples = emptyList(),
                candidateCalibration = null,
                statusMessage = resetMsg,
                isErrorStatus = false
            )
        }
        _telemetry.update { current ->
            current.copy(
                systemState = stateMachine.state.value,
                alertMessage = resetMsg
            )
        }
    }

    /**
     * Switches between Manual Tap Mode (PointBTargetingMode.MANUAL) and Auto Cat-Detection Mode
     * (PointBTargetingMode.AUTO_CAT_DETECTION).
     */
    private fun handleTargetingModeChanged(newMode: PointBTargetingMode) {
        val previousMode = _telemetry.value.targetingMode
        if (previousMode == newMode) return

        when (newMode) {
            PointBTargetingMode.MANUAL -> {
                val currentState = stateMachine.state.value
                val stopCmd = MotorCommand.stop(clockMs())
                if (currentState == SystemState.NAVIGATING ||
                    currentState == SystemState.TRACKING_LOST ||
                    currentState == SystemState.ARRIVED
                ) {
                    navigationCoordinator.stopNavigationLoop(sendZeroCommand = true)
                    stateMachine.onResetNavigation(isCalibratedAndWaypointsValid = _isFloorCalibrated.value)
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
                        alertMessage = "Switched to Manual Mode — tap inside the safe drive boundary to set Point B."
                    )
                }
            }

            PointBTargetingMode.AUTO_CAT_DETECTION -> {
                _telemetry.update { current ->
                    current.copy(
                        targetingMode = PointBTargetingMode.AUTO_CAT_DETECTION,
                        alertMessage = "Auto (Cat) Mode enabled — scanning for cat inside safe drive boundary..."
                    )
                }
            }
        }
    }

    /**
     * Evaluates asynchronous ~5 Hz cat detection outputs in BOTH Manual and Auto modes.
     */
    fun onCatDetectionProcessed(detectedCat: DetectedCat?) {
        if (_telemetry.value.isRecalibrating) {
            return
        }

        if (detectedCat == null) {
            _telemetry.update { current ->
                val scanningMsg = if (current.targetingMode == PointBTargetingMode.AUTO_CAT_DETECTION &&
                    stateMachine.state.value != SystemState.NAVIGATING &&
                    stateMachine.state.value != SystemState.TRACKING_LOST &&
                    current.detectedCat != null
                ) {
                    "Auto (Cat) Mode enabled — scanning for cat inside safe drive boundary..."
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
        val catFloorPos = homographySolver.imageToFloor(detectedCat.groundContactPx, activeCal.matrixH)
        val catWithFloorPos = detectedCat.copy(floorPositionMeters = catFloorPos)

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

        onCatSightingForRepellentAudio()

        if (_telemetry.value.targetingMode == PointBTargetingMode.MANUAL) {
            _telemetry.update { current ->
                val manualAlert = if (currentState != SystemState.NAVIGATING &&
                    currentState != SystemState.TRACKING_LOST
                ) {
                    "Cat detected at (%.2fm, %.2fm) — playing alert at 100%% volume! (Manual Mode: tap safe zone to move robot)".format(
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

        if (!_isFloorCalibrated.value) {
            _telemetry.update { current ->
                current.copy(
                    detectedCat = catWithFloorPos,
                    alertMessage = "Floor not calibrated — tap 'Recalibrate Floor' and run Auto-Calibrate first."
                )
            }
            return
        }

        val isCatInsideSafeBoundary = activeCal.isImagePointInSafeBoundary(detectedCat.groundContactPx) &&
            activeCal.isFloorPointInSafeBoundary(catFloorPos)
        if (!isCatInsideSafeBoundary) {
            _telemetry.update { current ->
                current.copy(
                    detectedCat = catWithFloorPos,
                    alertMessage = "Cat detected at (%.2fm, %.2fm), but it is outside the safe drive boundary.".format(
                        catFloorPos.x,
                        catFloorPos.y
                    )
                )
            }
            return
        }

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

        val currentMarker = _detectedMarker.value
        val currentPose = _telemetry.value.robotPose
        if (currentMarker == null || currentPose == null || currentState == SystemState.TRACKING_LOST) {
            _telemetry.update { current ->
                current.copy(
                    detectedCat = catWithFloorPos,
                    alertMessage = "Cat detected inside safe zone, but robot is not found in the camera view."
                )
            }
            return
        }

        if (!currentPose.isWithinBounds) {
            _telemetry.update { current ->
                current.copy(
                    detectedCat = catWithFloorPos,
                    alertMessage = "Cat detected, but robot is outside the safe drive boundary."
                )
            }
            return
        }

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

        val impliedPointA = currentPose.positionMeters
        val updatedWaypoints = NavigationWaypoints(
            pointAMeters = impliedPointA,
            pointBMeters = catFloorPos
        )
        _waypoints.value = updatedWaypoints

        if (stateMachine.state.value == SystemState.IDLE_UNSET) {
            stateMachine.onCalibrationAndWaypointsConfirmed(
                isHomographyValid = true,
                areWaypointsInBounds = true
            )
        }

        val started = stateMachine.onStartNavigationRequested(
            isHomographyValid = true,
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
     * and immediately start or retarget autonomous navigation.
     */
    private fun handleScreenTappedForWaypoint(tapPointPx: Point2D) {
        if (_telemetry.value.isRecalibrating) {
            return
        }

        if (_telemetry.value.targetingMode == PointBTargetingMode.AUTO_CAT_DETECTION) {
            _telemetry.update { current ->
                current.copy(
                    alertMessage = "Auto (Cat) mode is active — switch to Manual mode to tap Point B on the screen."
                )
            }
            return
        }

        val currentState = stateMachine.state.value

        if (currentState == SystemState.EMERGENCY_STOP) {
            _telemetry.update { current ->
                current.copy(
                    alertMessage = "Cannot set Point B: reset Emergency Stop first."
                )
            }
            return
        }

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

        if (!_isFloorCalibrated.value) {
            _telemetry.update { current ->
                current.copy(
                    alertMessage = "Floor not calibrated — tap 'Recalibrate Floor' and run Auto-Calibrate first."
                )
            }
            return
        }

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

        if (!currentPose.isWithinBounds) {
            _telemetry.update { current ->
                current.copy(
                    alertMessage = "Cannot set Point B: robot is outside the safe drive boundary."
                )
            }
            return
        }

        val activeCal = _calibration.value
        val projectedMeters = homographySolver.imageToFloor(tapPointPx, activeCal.matrixH)
        val isTapInsideSafeBoundary = activeCal.isImagePointInSafeBoundary(tapPointPx) &&
            activeCal.isFloorPointInSafeBoundary(projectedMeters)

        if (!isTapInsideSafeBoundary) {
            _telemetry.update { current ->
                current.copy(
                    alertMessage = "Cannot set Point B: tapped location (%.2fm, %.2fm) is outside the safe drive boundary.".format(
                        projectedMeters.x,
                        projectedMeters.y
                    )
                )
            }
            return
        }

        val impliedPointA = currentPose.positionMeters
        val updatedWaypoints = NavigationWaypoints(
            pointAMeters = impliedPointA,
            pointBMeters = projectedMeters
        )
        _waypoints.value = updatedWaypoints

        if (stateMachine.state.value == SystemState.IDLE_UNSET) {
            stateMachine.onCalibrationAndWaypointsConfirmed(
                isHomographyValid = true,
                areWaypointsInBounds = true
            )
        }

        val started = stateMachine.onStartNavigationRequested(
            isHomographyValid = true,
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
        calibrationSampleCollector.cancel()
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
        val calibrated = _isFloorCalibrated.value
        stateMachine.onManualResetConfirmed(
            isConnected = isConnected,
            isCalibratedAndWaypointsValid = calibrated
        )
        _telemetry.update { current ->
            current.copy(
                lastMotorCommand = MotorCommand.stop(),
                trackingLostRemainingMs = 0L,
                isOutOfBoundsFault = false,
                alertMessage = when {
                    isConnected && calibrated ->
                        "Emergency Stop reset. Tap inside the safe drive boundary to set Point B."
                    isConnected && !calibrated ->
                        "Emergency Stop reset. Tap 'Recalibrate Floor' and run Auto-Calibrate before driving."
                    else -> null
                }
            )
        }
    }

    private fun buildSolvedStatusSummary(
        sampleCount: Int,
        cal: HomographyCalibration,
        warning: String?
    ): String {
        val base = "Sample %d/%d • Quality: %s • Zone ~%.1fm × %.1fm".format(
            sampleCount,
            AutoCalibrationSessionState.MAX_SAMPLES,
            cal.quality.name,
            cal.floorWidthMeters,
            cal.floorHeightMeters
        )
        return if (warning != null) "$base — $warning" else "$base. Drag B0..B3 handles or tap Confirm."
    }

    private fun formatMarkerSizeCm(sizeCm: Double): String {
        return "%.1f".format(sizeCm)
    }

    override fun onCleared() {
        stopRepellentSound()
        repellentSoundPlayer.release()
        calibrationSampleCollector.cancel()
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
