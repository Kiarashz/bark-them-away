package com.example.robotjcontrolerfixedcamera_as.ui

import com.example.robotjcontrolerfixedcamera_as.ble.BleConnectionStatus
import com.example.robotjcontrolerfixedcamera_as.ble.BleTransportDriver
import com.example.robotjcontrolerfixedcamera_as.domain.model.CatBoundingBoxPx
import com.example.robotjcontrolerfixedcamera_as.domain.model.DetectedCat
import com.example.robotjcontrolerfixedcamera_as.domain.model.DetectedMarker
import com.example.robotjcontrolerfixedcamera_as.domain.model.MotorCommand
import com.example.robotjcontrolerfixedcamera_as.domain.model.Point2D
import com.example.robotjcontrolerfixedcamera_as.domain.model.PointBTargetingMode
import com.example.robotjcontrolerfixedcamera_as.domain.model.SystemState
import com.example.robotjcontrolerfixedcamera_as.domain.state.SystemStateMachine
import com.example.robotjcontrolerfixedcamera_as.homography.CalibrationRepository
import com.example.robotjcontrolerfixedcamera_as.homography.InMemoryCalibrationStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ControllerViewModelCatAutoTargetTest {

    private val testDispatcher = StandardTestDispatcher()

    private class FakeBleTransportDriver : BleTransportDriver {
        private val _connectionState = MutableStateFlow(BleConnectionStatus())
        override val connectionState: StateFlow<BleConnectionStatus> = _connectionState

        val enqueuedCommands = mutableListOf<MotorCommand>()
        var emergencyStopBursts = 0
        var shouldSucceedConnect = true

        override suspend fun startScanAndConnect(timeoutMs: Long): Boolean {
            return if (shouldSucceedConnect) {
                _connectionState.value = BleConnectionStatus(
                    isConnected = true,
                    isConnecting = false,
                    deviceName = "Apitor Robot J"
                )
                true
            } else {
                _connectionState.value = BleConnectionStatus(
                    isConnected = false,
                    isConnecting = false,
                    errorMessage = "Device not found"
                )
                false
            }
        }

        override fun enqueueMotorCommand(command: MotorCommand) {
            enqueuedCommands.add(command)
        }

        override fun sendEmergencyStopBurst() {
            emergencyStopBursts++
            enqueuedCommands.add(MotorCommand.stop())
        }

        override fun disconnect() {
            _connectionState.value = BleConnectionStatus(isConnected = false)
        }
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createSeededRepository(): CalibrationRepository {
        val repo = CalibrationRepository(storage = InMemoryCalibrationStorage())
        repo.saveCalibration(
            imageCornersPx = CalibrationRepository.defaultInsetCorners(960.0, 1280.0),
            floorWidthMeters = 2.0,
            floorHeightMeters = 1.5
        )
        return repo
    }

    private fun createRobotMarkerAt(
        xPx: Double = 480.0,
        yPx: Double = 640.0,
        timestampMs: Long = 1000L
    ): DetectedMarker {
        return DetectedMarker(
            id = 0,
            cornersPx = listOf(
                Point2D(xPx - 10.0, yPx - 10.0),
                Point2D(xPx + 10.0, yPx - 10.0),
                Point2D(xPx + 10.0, yPx + 10.0),
                Point2D(xPx - 10.0, yPx + 10.0)
            ),
            centroidPx = Point2D(xPx, yPx),
            headingRadPx = 0.0,
            timestampMs = timestampMs,
            detectionLatencyMs = 8L,
            frameWidthPx = 960,
            frameHeightPx = 1280
        )
    }

    private fun createDetectedCatAtGroundPoint(
        groundX: Double,
        groundY: Double,
        confidence: Float = 0.82f,
        timestampMs: Long = 1100L
    ): DetectedCat {
        val box = CatBoundingBoxPx(
            left = (groundX - 40.0).coerceAtLeast(0.0),
            top = (groundY - 80.0).coerceAtLeast(0.0),
            right = (groundX + 40.0).coerceAtMost(960.0),
            bottom = (groundY + 10.0).coerceAtMost(1280.0)
        )
        return DetectedCat(
            boundingBoxPx = box,
            groundContactPx = Point2D(groundX, groundY),
            confidence = confidence,
            timestampMs = timestampMs,
            frameWidthPx = 960,
            frameHeightPx = 1280
        )
    }

    @Test
    fun `US1 - targetingMode defaults to MANUAL on launch and resets to MANUAL whenever Connect BLE is tapped`() = runTest {
        val fakeBle = FakeBleTransportDriver()
        val viewModel = ControllerViewModel(
            bleDriver = fakeBle,
            stateMachine = SystemStateMachine(),
            calibrationRepository = createSeededRepository(),
            clockMs = { 1000L }
        )

        // 1. Defaults to MANUAL on launch
        assertEquals(PointBTargetingMode.MANUAL, viewModel.telemetry.value.targetingMode)

        // 2. Connect BLE -> still MANUAL
        viewModel.onIntent(ControllerIntent.ConnectBleClicked)
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(SystemState.READY_CALIBRATED, viewModel.telemetry.value.systemState)
        assertEquals(PointBTargetingMode.MANUAL, viewModel.telemetry.value.targetingMode)

        // 3. Switch to AUTO_CAT_DETECTION
        viewModel.onIntent(ControllerIntent.TargetingModeChanged(PointBTargetingMode.AUTO_CAT_DETECTION))
        assertEquals(PointBTargetingMode.AUTO_CAT_DETECTION, viewModel.telemetry.value.targetingMode)

        // 4. Disconnect and tap Connect BLE again -> must reset to MANUAL by default (FR-002)
        viewModel.onIntent(ControllerIntent.DisconnectBleClicked)
        viewModel.onIntent(ControllerIntent.ConnectBleClicked)
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(PointBTargetingMode.MANUAL, viewModel.telemetry.value.targetingMode)
    }

    @Test
    fun `US1 and US2 - in MANUAL mode cat detections play alert sound and update detectedCat without setting Point B or moving robot while user taps inside floor quad move robot`() = runTest {
        val fakeBle = FakeBleTransportDriver()
        val viewModel = ControllerViewModel(
            bleDriver = fakeBle,
            stateMachine = SystemStateMachine(),
            calibrationRepository = createSeededRepository(),
            clockMs = { 1000L }
        )

        viewModel.onIntent(ControllerIntent.ConnectBleClicked)
        testDispatcher.scheduler.advanceUntilIdle()

        viewModel.onVisionFrameProcessed(
            marker = createRobotMarkerAt(480.0, 640.0),
            fps = 30.0,
            frameWidthPx = 960,
            frameHeightPx = 1280
        )

        // Cat detection arrives while in MANUAL mode -> plays repellent sound and updates detectedCat,
        // but MUST NOT set Point B or start robot navigation (007 FR-003, FR-004)
        viewModel.onCatDetectionProcessed(createDetectedCatAtGroundPoint(600.0, 500.0))
        assertTrue(viewModel.telemetry.value.isRepellentSoundPlaying)
        assertNotNull(viewModel.telemetry.value.detectedCat)
        assertNull(viewModel.waypoints.value.pointBMeters)
        assertEquals(SystemState.READY_CALIBRATED, viewModel.telemetry.value.systemState)

        // User taps floor in MANUAL mode -> sets Point B and drives immediately
        viewModel.onIntent(ControllerIntent.ScreenTappedForWaypoint(Point2D(620.0, 480.0)))
        assertEquals(SystemState.NAVIGATING, viewModel.telemetry.value.systemState)
        val manualPointB = viewModel.waypoints.value.pointBMeters
        assertNotNull(manualPointB)

        // Another cat detection arrives while driving in MANUAL mode -> must not overwrite manual Point B
        viewModel.onCatDetectionProcessed(createDetectedCatAtGroundPoint(300.0, 750.0))
        assertEquals(manualPointB!!.x, viewModel.waypoints.value.pointBMeters!!.x, 1e-4)
        assertEquals(manualPointB.y, viewModel.waypoints.value.pointBMeters!!.y, 1e-4)
        assertTrue(viewModel.telemetry.value.isRepellentSoundPlaying)

        viewModel.onIntent(ControllerIntent.DisconnectBleClicked)
    }

    @Test
    fun `US2 - in AUTO_CAT_DETECTION mode detecting a cat inside floor area sets Point B to cat position and starts NAVIGATING with 15cm deadband`() = runTest {
        val fakeBle = FakeBleTransportDriver()
        val viewModel = ControllerViewModel(
            bleDriver = fakeBle,
            stateMachine = SystemStateMachine(),
            calibrationRepository = createSeededRepository(),
            clockMs = { 1000L }
        )

        viewModel.onIntent(ControllerIntent.ConnectBleClicked)
        testDispatcher.scheduler.advanceUntilIdle()

        // Robot standing at center of calibrated floor quad
        viewModel.onVisionFrameProcessed(
            marker = createRobotMarkerAt(480.0, 640.0),
            fps = 30.0,
            frameWidthPx = 960,
            frameHeightPx = 1280
        )
        val robotStandingMeters = viewModel.telemetry.value.robotPose!!.positionMeters

        // Enable Auto Cat-Detection Mode
        viewModel.onIntent(ControllerIntent.TargetingModeChanged(PointBTargetingMode.AUTO_CAT_DETECTION))
        assertEquals(PointBTargetingMode.AUTO_CAT_DETECTION, viewModel.telemetry.value.targetingMode)

        // 1. Cat detected inside calibrated floor quad at (650, 450) px
        val initialCat = createDetectedCatAtGroundPoint(650.0, 450.0, confidence = 0.85f)
        viewModel.onCatDetectionProcessed(initialCat)

        assertEquals(SystemState.NAVIGATING, viewModel.telemetry.value.systemState)
        val firstPointB = viewModel.waypoints.value.pointBMeters
        val firstPointA = viewModel.waypoints.value.pointAMeters
        assertNotNull(firstPointB)
        assertNotNull(firstPointA)
        assertEquals(robotStandingMeters.x, firstPointA!!.x, 1e-4)
        assertEquals(robotStandingMeters.y, firstPointA.y, 1e-4)
        assertNotNull(viewModel.telemetry.value.detectedCat?.floorPositionMeters)
        assertEquals(firstPointB!!.x, viewModel.telemetry.value.detectedCat!!.floorPositionMeters!!.x, 1e-4)

        // 2. Slight cat bounding-box jitter (< 15 cm shift on floor, e.g. 2 px shift) -> Point B must NOT reset
        val jitterCat = createDetectedCatAtGroundPoint(652.0, 451.0, confidence = 0.84f)
        viewModel.onCatDetectionProcessed(jitterCat)
        assertEquals(firstPointB.x, viewModel.waypoints.value.pointBMeters!!.x, 1e-5)
        assertEquals(firstPointB.y, viewModel.waypoints.value.pointBMeters!!.y, 1e-5)

        // 3. Cat walks to a new spot inside calibrated floor quad (>= 15 cm away, e.g. (300, 820) px) -> Point B updates
        val movedCat = createDetectedCatAtGroundPoint(300.0, 820.0, confidence = 0.90f)
        viewModel.onCatDetectionProcessed(movedCat)
        val updatedPointB = viewModel.waypoints.value.pointBMeters!!
        assertTrue(firstPointB.distanceTo(updatedPointB) >= 0.15)
        assertEquals(
            updatedPointB.x,
            viewModel.telemetry.value.detectedCat!!.floorPositionMeters!!.x,
            1e-4
        )

        // 4. Cat walks out of camera view mid-navigation (detectedCat == null) -> robot keeps navigating to last valid Point B
        viewModel.onCatDetectionProcessed(null)
        assertNull(viewModel.telemetry.value.detectedCat)
        assertEquals(SystemState.NAVIGATING, viewModel.telemetry.value.systemState)
        assertEquals(updatedPointB.x, viewModel.waypoints.value.pointBMeters!!.x, 1e-4)
        assertEquals(updatedPointB.y, viewModel.waypoints.value.pointBMeters!!.y, 1e-4)

        viewModel.onIntent(ControllerIntent.DisconnectBleClicked)
    }

    @Test
    fun `US2 - in AUTO_CAT_DETECTION mode cat outside calibrated floor or missing robot keeps motors halted with diagnostic message`() = runTest {
        val fakeBle = FakeBleTransportDriver()
        val viewModel = ControllerViewModel(
            bleDriver = fakeBle,
            stateMachine = SystemStateMachine(),
            calibrationRepository = createSeededRepository(),
            clockMs = { 1000L }
        )

        // 1. While BLE is disconnected, switch to AUTO_CAT_DETECTION and detect a cat -> rejected with BLE message
        viewModel.onIntent(ControllerIntent.TargetingModeChanged(PointBTargetingMode.AUTO_CAT_DETECTION))
        viewModel.onVisionFrameProcessed(
            marker = createRobotMarkerAt(480.0, 640.0),
            fps = 30.0,
            frameWidthPx = 960,
            frameHeightPx = 1280
        )
        viewModel.onCatDetectionProcessed(createDetectedCatAtGroundPoint(600.0, 500.0))
        assertEquals(SystemState.DISCONNECTED, viewModel.telemetry.value.systemState)
        assertNull(viewModel.waypoints.value.pointBMeters)
        assertTrue(viewModel.telemetry.value.alertMessage!!.contains("Connect BLE", ignoreCase = true))

        // 2. Connect BLE (resets to MANUAL), then switch to AUTO_CAT_DETECTION
        viewModel.onIntent(ControllerIntent.ConnectBleClicked)
        testDispatcher.scheduler.advanceUntilIdle()
        viewModel.onIntent(ControllerIntent.TargetingModeChanged(PointBTargetingMode.AUTO_CAT_DETECTION))

        // 3. Cat detected outside calibrated floor quad at (10, 10) px -> rejected with outside floor message
        viewModel.onCatDetectionProcessed(createDetectedCatAtGroundPoint(10.0, 10.0))
        assertEquals(SystemState.READY_CALIBRATED, viewModel.telemetry.value.systemState)
        assertNull(viewModel.waypoints.value.pointBMeters)
        assertTrue(viewModel.telemetry.value.alertMessage!!.contains("outside", ignoreCase = true))

        // 4. Cat detected inside floor quad, but robot marker is missing -> rejected with robot not found message
        viewModel.onVisionFrameProcessed(
            marker = null,
            fps = 30.0,
            frameWidthPx = 960,
            frameHeightPx = 1280
        )
        viewModel.onCatDetectionProcessed(createDetectedCatAtGroundPoint(600.0, 500.0))
        assertEquals(SystemState.READY_CALIBRATED, viewModel.telemetry.value.systemState)
        assertNull(viewModel.waypoints.value.pointBMeters)
        assertTrue(viewModel.telemetry.value.alertMessage!!.contains("not found", ignoreCase = true))

        // 5. Robot detected outside floor quad at (10, 10) px while cat is inside floor quad -> rejected
        viewModel.onVisionFrameProcessed(
            marker = createRobotMarkerAt(10.0, 10.0),
            fps = 30.0,
            frameWidthPx = 960,
            frameHeightPx = 1280
        )
        viewModel.onCatDetectionProcessed(createDetectedCatAtGroundPoint(600.0, 500.0))
        assertEquals(SystemState.READY_CALIBRATED, viewModel.telemetry.value.systemState)
        assertNull(viewModel.waypoints.value.pointBMeters)
        assertTrue(viewModel.telemetry.value.alertMessage!!.contains("robot is outside", ignoreCase = true))
    }

    @Test
    fun `US3 - switching from AUTO_CAT_DETECTION to MANUAL immediately halts auto-navigation, zeroes motors, clears Point B, and restores manual tap`() = runTest {
        val fakeBle = FakeBleTransportDriver()
        val viewModel = ControllerViewModel(
            bleDriver = fakeBle,
            stateMachine = SystemStateMachine(),
            calibrationRepository = createSeededRepository(),
            clockMs = { 1000L }
        )

        viewModel.onIntent(ControllerIntent.ConnectBleClicked)
        testDispatcher.scheduler.advanceUntilIdle()
        viewModel.onVisionFrameProcessed(
            marker = createRobotMarkerAt(480.0, 640.0),
            fps = 30.0,
            frameWidthPx = 960,
            frameHeightPx = 1280
        )

        viewModel.onIntent(ControllerIntent.TargetingModeChanged(PointBTargetingMode.AUTO_CAT_DETECTION))
        viewModel.onCatDetectionProcessed(createDetectedCatAtGroundPoint(650.0, 450.0))
        assertEquals(SystemState.NAVIGATING, viewModel.telemetry.value.systemState)
        assertNotNull(viewModel.waypoints.value.pointBMeters)

        // Screen tap while in AUTO_CAT_DETECTION mode prompts user to switch to Manual Mode
        val autoPointB = viewModel.waypoints.value.pointBMeters!!
        viewModel.onIntent(ControllerIntent.ScreenTappedForWaypoint(Point2D(320.0, 780.0)))
        assertEquals(autoPointB.x, viewModel.waypoints.value.pointBMeters!!.x, 1e-4)
        assertTrue(viewModel.telemetry.value.alertMessage!!.contains("Manual mode", ignoreCase = true))

        // Switch back to MANUAL -> halts auto-navigation, zeroes motors, clears Point B,
        // while keeping active repellent alert sound playing (007 FR-006) and restoring manual tap
        viewModel.onIntent(ControllerIntent.TargetingModeChanged(PointBTargetingMode.MANUAL))
        assertEquals(PointBTargetingMode.MANUAL, viewModel.telemetry.value.targetingMode)
        assertEquals(SystemState.READY_CALIBRATED, viewModel.telemetry.value.systemState)
        assertNull(viewModel.waypoints.value.pointBMeters)
        assertTrue(viewModel.telemetry.value.isRepellentSoundPlaying)
        assertEquals(0, viewModel.telemetry.value.lastMotorCommand.leftPwm)
        assertEquals(0, viewModel.telemetry.value.lastMotorCommand.rightPwm)

        // Manual screen tap immediately works again
        viewModel.onIntent(ControllerIntent.ScreenTappedForWaypoint(Point2D(320.0, 780.0)))
        assertEquals(SystemState.NAVIGATING, viewModel.telemetry.value.systemState)
        assertNotNull(viewModel.waypoints.value.pointBMeters)

        viewModel.onIntent(ControllerIntent.DisconnectBleClicked)
    }
}
