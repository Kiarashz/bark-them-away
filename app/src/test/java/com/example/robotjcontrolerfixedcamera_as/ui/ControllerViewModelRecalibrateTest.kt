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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ControllerViewModelRecalibrateTest {

    private val testDispatcher = StandardTestDispatcher()

    private class FakeBleTransportDriver : BleTransportDriver {
        private val _connectionState = MutableStateFlow(BleConnectionStatus())
        override val connectionState: StateFlow<BleConnectionStatus> = _connectionState

        val enqueuedCommands = mutableListOf<MotorCommand>()

        override suspend fun startScanAndConnect(timeoutMs: Long): Boolean {
            _connectionState.value = BleConnectionStatus(
                isConnected = true,
                isConnecting = false,
                deviceName = "Apitor Robot J"
            )
            return true
        }

        override fun enqueueMotorCommand(command: MotorCommand) {
            enqueuedCommands.add(command)
        }

        override fun sendEmergencyStopBurst() {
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

    private fun createMarkerAtCenter(timestampMs: Long = 1000L): DetectedMarker {
        return DetectedMarker(
            id = 0,
            cornersPx = listOf(
                Point2D(470.0, 630.0),
                Point2D(490.0, 630.0),
                Point2D(490.0, 650.0),
                Point2D(470.0, 650.0)
            ),
            centroidPx = Point2D(480.0, 640.0),
            headingRadPx = 0.0,
            timestampMs = timestampMs,
            detectionLatencyMs = 8L,
            frameWidthPx = 960,
            frameHeightPx = 1280
        )
    }

    @Test
    fun `entering recalibration while NAVIGATING immediately halts motors to 0_0, clears waypoints, and enters full-screen calibration`() = runTest {
        val fakeBle = FakeBleTransportDriver()
        val stateMachine = SystemStateMachine()
        val viewModel = ControllerViewModel(
            bleDriver = fakeBle,
            stateMachine = stateMachine,
            clockMs = { 1000L }
        )

        viewModel.onIntent(ControllerIntent.ConnectBleClicked)
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(SystemState.READY_CALIBRATED, viewModel.telemetry.value.systemState)

        viewModel.onVisionFrameProcessed(
            marker = createMarkerAtCenter(),
            fps = 30.0,
            frameWidthPx = 960,
            frameHeightPx = 1280
        )

        // Start navigating to Point B
        viewModel.onIntent(ControllerIntent.ScreenTappedForWaypoint(Point2D(600.0, 500.0)))
        assertEquals(SystemState.NAVIGATING, viewModel.telemetry.value.systemState)
        assertNotNull(viewModel.waypoints.value.pointBMeters)
        fakeBle.enqueuedCommands.clear()

        // Tap "Recalibrate Floor" while NAVIGATING (FR-008)
        viewModel.onIntent(ControllerIntent.ToggleRecalibrateClicked)

        assertTrue(viewModel.telemetry.value.isRecalibrating)
        assertEquals(SystemState.IDLE_UNSET, viewModel.telemetry.value.systemState)
        assertNull(viewModel.waypoints.value.pointAMeters)
        assertNull(viewModel.waypoints.value.pointBMeters)
        assertNull(viewModel.telemetry.value.distanceToTargetMeters)
        assertEquals(0, viewModel.telemetry.value.lastMotorCommand.leftPwm)
        assertEquals(0, viewModel.telemetry.value.lastMotorCommand.rightPwm)
        assertTrue(fakeBle.enqueuedCommands.any { it.leftPwm == 0 && it.rightPwm == 0 })
    }

    @Test
    fun `entering recalibration while TRACKING_LOST halts navigation loop and commands zero motor output`() = runTest {
        val fakeBle = FakeBleTransportDriver()
        val stateMachine = SystemStateMachine(SystemState.TRACKING_LOST)
        val viewModel = ControllerViewModel(
            bleDriver = fakeBle,
            stateMachine = stateMachine,
            clockMs = { 2000L }
        )

        viewModel.onIntent(ControllerIntent.ToggleRecalibrateClicked)

        assertTrue(viewModel.telemetry.value.isRecalibrating)
        assertEquals(SystemState.IDLE_UNSET, viewModel.telemetry.value.systemState)
        assertEquals(0, viewModel.telemetry.value.lastMotorCommand.leftPwm)
        assertEquals(0, viewModel.telemetry.value.lastMotorCommand.rightPwm)
        assertTrue(fakeBle.enqueuedCommands.any { it.leftPwm == 0 && it.rightPwm == 0 })
    }

    @Test
    fun `dragging handles updates editingCornersPx clamped to frame bounds and ignores waypoint screen taps during calibration`() = runTest {
        val fakeBle = FakeBleTransportDriver()
        val viewModel = ControllerViewModel(
            bleDriver = fakeBle,
            clockMs = { 1000L }
        )

        viewModel.onVisionFrameProcessed(
            marker = createMarkerAtCenter(),
            fps = 30.0,
            frameWidthPx = 960,
            frameHeightPx = 1280
        )

        viewModel.onIntent(ControllerIntent.ToggleRecalibrateClicked)
        assertTrue(viewModel.telemetry.value.isRecalibrating)
        assertEquals(4, viewModel.editingCornersPx.value.size)

        // Update P0 inside bounds and P2 beyond frame bounds (clamped to [0..960, 0..1280])
        viewModel.onIntent(ControllerIntent.UpdateCalibrationHandle(0, Point2D(120.0, 160.0)))
        viewModel.onIntent(ControllerIntent.UpdateCalibrationHandle(2, Point2D(1500.0, -50.0)))

        val edited = viewModel.editingCornersPx.value
        assertEquals(120.0, edited[0].x, 1e-6)
        assertEquals(160.0, edited[0].y, 1e-6)
        assertEquals(960.0, edited[2].x, 1e-6)
        assertEquals(0.0, edited[2].y, 1e-6)

        // Screen tap for waypoint while isRecalibrating == true must be ignored (FR-009)
        viewModel.onIntent(ControllerIntent.ScreenTappedForWaypoint(Point2D(480.0, 640.0)))
        assertNull(viewModel.waypoints.value.pointBMeters)
    }

    @Test
    fun `Reset restores default 15 percent inset corners while remaining in full-screen recalibration mode`() = runTest {
        val fakeBle = FakeBleTransportDriver()
        val storage = InMemoryCalibrationStorage()
        val repo = CalibrationRepository(storage = storage)
        val viewModel = ControllerViewModel(
            bleDriver = fakeBle,
            calibrationRepository = repo,
            clockMs = { 1000L }
        )

        viewModel.onVisionFrameProcessed(
            marker = null,
            fps = 30.0,
            frameWidthPx = 1000,
            frameHeightPx = 800
        )

        viewModel.onIntent(ControllerIntent.ToggleRecalibrateClicked)
        viewModel.onIntent(ControllerIntent.UpdateCalibrationHandle(0, Point2D(50.0, 60.0)))
        assertEquals(50.0, viewModel.editingCornersPx.value[0].x, 1e-6)

        // Tap "Reset" -> restores default 15%..85% inset corners and stays in full-screen recalibration
        viewModel.onIntent(ControllerIntent.ResetCalibrationClicked)

        assertTrue(viewModel.telemetry.value.isRecalibrating)
        val corners = viewModel.editingCornersPx.value
        assertEquals(150.0, corners[0].x, 1e-6)
        assertEquals(120.0, corners[0].y, 1e-6)
        assertEquals(850.0, corners[2].x, 1e-6)
        assertEquals(680.0, corners[2].y, 1e-6)
    }

    @Test
    fun `Cancel discards unsaved handle edits, restores previous calibration, and exits full-screen mode`() = runTest {
        val fakeBle = FakeBleTransportDriver()
        val storage = InMemoryCalibrationStorage()
        val repo = CalibrationRepository(storage = storage)
        val savedCorners = listOf(
            Point2D(180.0, 200.0),
            Point2D(780.0, 200.0),
            Point2D(820.0, 1080.0),
            Point2D(140.0, 1080.0)
        )
        repo.saveCalibration(savedCorners, 2.0, 1.5)

        val viewModel = ControllerViewModel(
            bleDriver = fakeBle,
            calibrationRepository = repo,
            clockMs = { 1000L }
        )
        viewModel.onIntent(ControllerIntent.ConnectBleClicked)
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(SystemState.READY_CALIBRATED, viewModel.telemetry.value.systemState)

        // Enter recalibration and drag handle P0 to a new position
        viewModel.onIntent(ControllerIntent.ToggleRecalibrateClicked)
        assertTrue(viewModel.telemetry.value.isRecalibrating)
        viewModel.onIntent(ControllerIntent.UpdateCalibrationHandle(0, Point2D(50.0, 50.0)))
        assertEquals(50.0, viewModel.editingCornersPx.value[0].x, 1e-6)

        // Tap "Cancel" (ToggleRecalibrateClicked while isRecalibrating == true)
        viewModel.onIntent(ControllerIntent.ToggleRecalibrateClicked)

        assertFalse(viewModel.telemetry.value.isRecalibrating)
        assertEquals(SystemState.READY_CALIBRATED, viewModel.telemetry.value.systemState)
        assertEquals(180.0, viewModel.calibration.value.imageCornersPx[0].x, 1e-6)
        assertEquals(200.0, viewModel.calibration.value.imageCornersPx[0].y, 1e-6)
        assertEquals(180.0, viewModel.editingCornersPx.value[0].x, 1e-6)
        assertEquals(200.0, viewModel.editingCornersPx.value[0].y, 1e-6)
    }

    @Test
    fun `Confirm Quad rejects non-convex bowtie quad and degenerate small area quad while keeping full-screen mode active`() = runTest {
        val fakeBle = FakeBleTransportDriver()
        val storage = InMemoryCalibrationStorage()
        val repo = CalibrationRepository(storage = storage)
        val viewModel = ControllerViewModel(
            bleDriver = fakeBle,
            calibrationRepository = repo,
            clockMs = { 1000L }
        )

        viewModel.onIntent(ControllerIntent.ToggleRecalibrateClicked)
        assertTrue(viewModel.telemetry.value.isRecalibrating)

        // 1. Self-intersecting bowtie quad (swap P1 and P2)
        viewModel.onIntent(ControllerIntent.UpdateCalibrationHandle(0, Point2D(100.0, 100.0)))
        viewModel.onIntent(ControllerIntent.UpdateCalibrationHandle(1, Point2D(700.0, 900.0)))
        viewModel.onIntent(ControllerIntent.UpdateCalibrationHandle(2, Point2D(700.0, 100.0)))
        viewModel.onIntent(ControllerIntent.UpdateCalibrationHandle(3, Point2D(100.0, 900.0)))

        viewModel.onIntent(ControllerIntent.ConfirmCalibrationClicked(2.0, 1.5))

        assertTrue(viewModel.telemetry.value.isRecalibrating)
        assertFalse(repo.hasSavedCalibration())
        assertTrue(viewModel.telemetry.value.alertMessage.orEmpty().contains("Invalid calibration quad"))

        // 2. Degenerate tiny convex quad with area < 1000.0 px^2 (20x20 = 400 px^2)
        viewModel.onIntent(ControllerIntent.UpdateCalibrationHandle(0, Point2D(100.0, 100.0)))
        viewModel.onIntent(ControllerIntent.UpdateCalibrationHandle(1, Point2D(120.0, 100.0)))
        viewModel.onIntent(ControllerIntent.UpdateCalibrationHandle(2, Point2D(120.0, 120.0)))
        viewModel.onIntent(ControllerIntent.UpdateCalibrationHandle(3, Point2D(100.0, 120.0)))

        viewModel.onIntent(ControllerIntent.ConfirmCalibrationClicked(2.0, 1.5))

        assertTrue(viewModel.telemetry.value.isRecalibrating)
        assertFalse(repo.hasSavedCalibration())
        assertTrue(viewModel.telemetry.value.alertMessage.orEmpty().contains("Invalid calibration quad"))
    }

    @Test
    fun `Confirm Quad with valid convex quad persists calibration, exits full-screen mode, and transitions to READY_CALIBRATED`() = runTest {
        val fakeBle = FakeBleTransportDriver()
        val storage = InMemoryCalibrationStorage()
        val repo = CalibrationRepository(storage = storage)
        val viewModel = ControllerViewModel(
            bleDriver = fakeBle,
            calibrationRepository = repo,
            clockMs = { 1000L }
        )

        viewModel.onIntent(ControllerIntent.ConnectBleClicked)
        testDispatcher.scheduler.advanceUntilIdle()

        viewModel.onIntent(ControllerIntent.ToggleRecalibrateClicked)
        assertTrue(viewModel.telemetry.value.isRecalibrating)
        assertEquals(SystemState.IDLE_UNSET, viewModel.telemetry.value.systemState)

        val validCorners = listOf(
            Point2D(110.0, 140.0),
            Point2D(850.0, 150.0),
            Point2D(900.0, 1120.0),
            Point2D(70.0, 1100.0)
        )
        validCorners.forEachIndexed { idx, pt ->
            viewModel.onIntent(ControllerIntent.UpdateCalibrationHandle(idx, pt))
        }

        viewModel.onIntent(ControllerIntent.ConfirmCalibrationClicked(2.0, 1.5))

        assertFalse(viewModel.telemetry.value.isRecalibrating)
        assertEquals(SystemState.READY_CALIBRATED, viewModel.telemetry.value.systemState)
        assertTrue(repo.hasSavedCalibration())
        assertEquals(validCorners, viewModel.calibration.value.imageCornersPx)
        assertEquals(validCorners, repo.loadCalibration()?.imageCornersPx)
    }
}
