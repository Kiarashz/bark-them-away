package com.example.robotjcontrolerfixedcamera_as.ui

import com.example.robotjcontrolerfixedcamera_as.ble.BleConnectionStatus
import com.example.robotjcontrolerfixedcamera_as.ble.BleTransportDriver
import com.example.robotjcontrolerfixedcamera_as.domain.model.DetectedMarker
import com.example.robotjcontrolerfixedcamera_as.domain.model.MotorCommand
import com.example.robotjcontrolerfixedcamera_as.domain.model.Point2D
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
class ControllerViewModelTapToDriveTest {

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

    private fun createMarkerAtImageCenter(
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

    @Test
    fun `connecting BLE starts session in READY_CALIBRATED and valid screen tap immediately sets implied Point A, sets Point B, and enters NAVIGATING`() = runTest {
        val fakeBle = FakeBleTransportDriver()
        val stateMachine = SystemStateMachine()
        val viewModel = ControllerViewModel(
            bleDriver = fakeBle,
            stateMachine = stateMachine,
            calibrationRepository = createSeededRepository(),
            clockMs = { 1000L }
        )

        // 1. Connect BLE -> session active (READY_CALIBRATED)
        viewModel.onIntent(ControllerIntent.ConnectBleClicked)
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(SystemState.READY_CALIBRATED, viewModel.telemetry.value.systemState)

        // 2. Robot marker observed inside calibrated floor quad (center of 960x1280 frame)
        viewModel.onVisionFrameProcessed(
            marker = createMarkerAtImageCenter(xPx = 480.0, yPx = 640.0, timestampMs = 1000L),
            fps = 30.0,
            frameWidthPx = 960,
            frameHeightPx = 1280
        )
        val standingPose = viewModel.telemetry.value.robotPose
        assertNotNull(standingPose)
        assertTrue(standingPose!!.isWithinBounds)

        // 3. Tap another valid point inside the floor quad -> sets Point B, implies Point A, starts NAVIGATING
        viewModel.onIntent(ControllerIntent.ScreenTappedForWaypoint(Point2D(600.0, 450.0)))

        assertEquals(SystemState.NAVIGATING, viewModel.telemetry.value.systemState)
        val waypoints = viewModel.waypoints.value
        assertNotNull(waypoints.pointAMeters)
        assertNotNull(waypoints.pointBMeters)
        // Implied Point A matches the robot's standing position
        assertEquals(standingPose.positionMeters.x, waypoints.pointAMeters!!.x, 1e-4)
        assertEquals(standingPose.positionMeters.y, waypoints.pointAMeters!!.y, 1e-4)

        // 4. Mid-transit tap at a new floor coordinate dynamically retargets Point B and refreshes implied Point A
        viewModel.onVisionFrameProcessed(
            marker = createMarkerAtImageCenter(xPx = 520.0, yPx = 580.0, timestampMs = 1050L),
            fps = 30.0,
            frameWidthPx = 960,
            frameHeightPx = 1280
        )
        val updatedPose = viewModel.telemetry.value.robotPose!!
        viewModel.onIntent(ControllerIntent.ScreenTappedForWaypoint(Point2D(350.0, 400.0)))

        assertEquals(SystemState.NAVIGATING, viewModel.telemetry.value.systemState)
        assertEquals(updatedPose.positionMeters.x, viewModel.waypoints.value.pointAMeters!!.x, 1e-4)
        assertEquals(updatedPose.positionMeters.y, viewModel.waypoints.value.pointAMeters!!.y, 1e-4)

        // Stop navigation loop before test exits
        viewModel.onIntent(ControllerIntent.DisconnectBleClicked)
    }

    @Test
    fun `screen tap before connecting BLE is rejected with prompt to tap Connect BLE`() = runTest {
        val fakeBle = FakeBleTransportDriver()
        val viewModel = ControllerViewModel(
            bleDriver = fakeBle,
            calibrationRepository = createSeededRepository(),
            clockMs = { 1000L }
        )

        viewModel.onVisionFrameProcessed(
            marker = createMarkerAtImageCenter(),
            fps = 30.0,
            frameWidthPx = 960,
            frameHeightPx = 1280
        )

        viewModel.onIntent(ControllerIntent.ScreenTappedForWaypoint(Point2D(500.0, 500.0)))

        assertEquals(SystemState.DISCONNECTED, viewModel.telemetry.value.systemState)
        assertNull(viewModel.waypoints.value.pointBMeters)
        val alert = viewModel.telemetry.value.alertMessage
        assertNotNull(alert)
        assertTrue(alert!!.contains("Connect BLE", ignoreCase = true))
    }

    @Test
    fun `screen tap when robot marker is not found is rejected with robot not found message`() = runTest {
        val fakeBle = FakeBleTransportDriver()
        val viewModel = ControllerViewModel(
            bleDriver = fakeBle,
            calibrationRepository = createSeededRepository(),
            clockMs = { 1000L }
        )

        viewModel.onIntent(ControllerIntent.ConnectBleClicked)
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(SystemState.READY_CALIBRATED, viewModel.telemetry.value.systemState)

        // Marker is null (robot not detected in camera view)
        viewModel.onVisionFrameProcessed(
            marker = null,
            fps = 30.0,
            frameWidthPx = 960,
            frameHeightPx = 1280
        )

        viewModel.onIntent(ControllerIntent.ScreenTappedForWaypoint(Point2D(480.0, 640.0)))

        assertEquals(SystemState.READY_CALIBRATED, viewModel.telemetry.value.systemState)
        assertNull(viewModel.waypoints.value.pointBMeters)
        val alert = viewModel.telemetry.value.alertMessage
        assertNotNull(alert)
        assertTrue(alert!!.contains("not found", ignoreCase = true))
    }

    @Test
    fun `screen tap when robot is outside calibrated floor area is rejected with robot out of bounds message`() = runTest {
        val fakeBle = FakeBleTransportDriver()
        val viewModel = ControllerViewModel(
            bleDriver = fakeBle,
            calibrationRepository = createSeededRepository(),
            clockMs = { 1000L }
        )

        viewModel.onIntent(ControllerIntent.ConnectBleClicked)
        testDispatcher.scheduler.advanceUntilIdle()

        // Robot detected at (10, 10) px -> outside the default 15% inset calibrated floor quad
        viewModel.onVisionFrameProcessed(
            marker = createMarkerAtImageCenter(xPx = 10.0, yPx = 10.0, timestampMs = 1000L),
            fps = 30.0,
            frameWidthPx = 960,
            frameHeightPx = 1280
        )
        assertNotNull(viewModel.telemetry.value.robotPose)
        assertTrue(!viewModel.telemetry.value.robotPose!!.isWithinBounds)

        // Tap inside the quad
        viewModel.onIntent(ControllerIntent.ScreenTappedForWaypoint(Point2D(480.0, 640.0)))

        assertEquals(SystemState.READY_CALIBRATED, viewModel.telemetry.value.systemState)
        assertNull(viewModel.waypoints.value.pointBMeters)
        val alert = viewModel.telemetry.value.alertMessage
        assertNotNull(alert)
        assertTrue(alert!!.contains("robot is outside", ignoreCase = true))
    }

    @Test
    fun `screen tap outside calibrated floor area is rejected with destination out of bounds message`() = runTest {
        val fakeBle = FakeBleTransportDriver()
        val viewModel = ControllerViewModel(
            bleDriver = fakeBle,
            calibrationRepository = createSeededRepository(),
            clockMs = { 1000L }
        )

        viewModel.onIntent(ControllerIntent.ConnectBleClicked)
        testDispatcher.scheduler.advanceUntilIdle()

        // Robot is inside the calibrated floor quad
        viewModel.onVisionFrameProcessed(
            marker = createMarkerAtImageCenter(xPx = 480.0, yPx = 640.0, timestampMs = 1000L),
            fps = 30.0,
            frameWidthPx = 960,
            frameHeightPx = 1280
        )

        // User taps at (5, 5) px -> outside the calibrated floor quad
        viewModel.onIntent(ControllerIntent.ScreenTappedForWaypoint(Point2D(5.0, 5.0)))

        assertEquals(SystemState.READY_CALIBRATED, viewModel.telemetry.value.systemState)
        assertNull(viewModel.waypoints.value.pointBMeters)
        val alert = viewModel.telemetry.value.alertMessage
        assertNotNull(alert)
        assertTrue(alert!!.contains("outside", ignoreCase = true))
    }
}
