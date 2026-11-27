package com.example.robotjcontrolerfixedcamera_as.ui

import com.example.robotjcontrolerfixedcamera_as.ble.BleConnectionStatus
import com.example.robotjcontrolerfixedcamera_as.ble.BleTransportDriver
import com.example.robotjcontrolerfixedcamera_as.control.OpticalWatchdog
import com.example.robotjcontrolerfixedcamera_as.control.WatchdogAction
import com.example.robotjcontrolerfixedcamera_as.domain.model.CalibrationMode
import com.example.robotjcontrolerfixedcamera_as.domain.model.CameraIntrinsics
import com.example.robotjcontrolerfixedcamera_as.domain.model.CatBoundingBoxPx
import com.example.robotjcontrolerfixedcamera_as.domain.model.DetectedCat
import com.example.robotjcontrolerfixedcamera_as.domain.model.DetectedMarker
import com.example.robotjcontrolerfixedcamera_as.domain.model.IntrinsicsSource
import com.example.robotjcontrolerfixedcamera_as.domain.model.MotorCommand
import com.example.robotjcontrolerfixedcamera_as.domain.model.Point2D
import com.example.robotjcontrolerfixedcamera_as.domain.model.PointBTargetingMode
import com.example.robotjcontrolerfixedcamera_as.domain.model.SystemState
import com.example.robotjcontrolerfixedcamera_as.domain.state.SystemStateMachine
import com.example.robotjcontrolerfixedcamera_as.homography.ArUcoFloorCalibrator
import com.example.robotjcontrolerfixedcamera_as.homography.CalibrationRepository
import com.example.robotjcontrolerfixedcamera_as.homography.HomographyMath
import com.example.robotjcontrolerfixedcamera_as.homography.InMemoryCalibrationStorage
import com.example.robotjcontrolerfixedcamera_as.homography.PureKotlinPlanarPoseEstimator
import kotlin.math.cos
import kotlin.math.sin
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
class ControllerViewModelAutoCalibrateTest {

    private val testDispatcher = StandardTestDispatcher()

    private class FakeBleTransportDriver : BleTransportDriver {
        private val _connectionState = MutableStateFlow(BleConnectionStatus())
        override val connectionState: StateFlow<BleConnectionStatus> = _connectionState

        val enqueuedCommands = mutableListOf<MotorCommand>()
        var emergencyStopBursts = 0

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
            emergencyStopBursts++
            enqueuedCommands.add(MotorCommand.stop())
        }

        override fun disconnect() {
            _connectionState.value = BleConnectionStatus(isConnected = false)
        }
    }

    private val frameW = 960
    private val frameH = 1280
    private val intrinsics = CameraIntrinsics(
        fx = 680.0,
        fy = 680.0,
        cx = 480.0,
        cy = 640.0,
        frameWidthPx = frameW,
        frameHeightPx = frameH,
        source = IntrinsicsSource.FACTORY_CALIBRATED,
        activeZoomRatio = 0.5f
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun syntheticFloorMarker(
        floorX: Double,
        floorY: Double,
        markerSizeMeters: Double = 0.12,
        heightMeters: Double = 2.0,
        tiltDeg: Double = 25.0,
        timestampMs: Long = 1000L
    ): DetectedMarker {
        val theta = Math.toRadians(tiltDeg)
        val ex = doubleArrayOf(1.0, 0.0, 0.0)
        val ey = doubleArrayOf(0.0, cos(theta), sin(theta))
        val origin = doubleArrayOf(0.0, 0.0, heightMeters / cos(theta))
        val h = markerSizeMeters / 2.0
        val local = listOf(
            Point2D(-h, -h),
            Point2D(h, -h),
            Point2D(h, h),
            Point2D(-h, h)
        )
        val corners = local.map { pt ->
            val fx = floorX + pt.x
            val fy = floorY + pt.y
            val px = origin[0] + fx * ex[0] + fy * ey[0]
            val py = origin[1] + fx * ex[1] + fy * ey[1]
            val pz = origin[2] + fx * ex[2] + fy * ey[2]
            Point2D(intrinsics.fx * (px / pz) + intrinsics.cx, intrinsics.fy * (py / pz) + intrinsics.cy)
        }
        val centroid = Point2D(corners.sumOf { it.x } / 4.0, corners.sumOf { it.y } / 4.0)
        return DetectedMarker(
            id = 0,
            cornersPx = corners,
            centroidPx = centroid,
            headingRadPx = 0.0,
            timestampMs = timestampMs,
            detectionLatencyMs = 8L,
            frameWidthPx = frameW,
            frameHeightPx = frameH
        )
    }

    private fun feedEightStationaryFrames(
        viewModel: ControllerViewModel,
        marker: DetectedMarker,
        nowMs: () -> Long,
        advanceClockBy: (Long) -> Unit
    ) {
        repeat(8) {
            advanceClockBy(33L)
            viewModel.onVisionFrameProcessed(
                marker = marker.copy(timestampMs = nowMs()),
                fps = 30.0,
                frameWidthPx = frameW,
                frameHeightPx = frameH
            )
        }
    }

    @Test
    fun `uncalibrated device blocks tap-to-drive and auto cat targeting while invalid marker size is rejected`() = runTest {
        val fakeBle = FakeBleTransportDriver()
        val storage = InMemoryCalibrationStorage()
        val repo = CalibrationRepository(storage = storage)
        var timeMs = 1000L

        val viewModel = ControllerViewModel(
            bleDriver = fakeBle,
            calibrationRepository = repo,
            clockMs = { timeMs },
            arUcoFloorCalibrator = ArUcoFloorCalibrator(PureKotlinPlanarPoseEstimator)
        )
        viewModel.onCameraIntrinsicsUpdated(intrinsics)

        // Fresh install is uncalibrated
        assertFalse(viewModel.isFloorCalibrated.value)
        viewModel.onIntent(ControllerIntent.ConnectBleClicked)
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(SystemState.IDLE_UNSET, viewModel.telemetry.value.systemState)

        // Tap-to-drive is blocked when uncalibrated
        viewModel.onVisionFrameProcessed(syntheticFloorMarker(0.0, 0.0), 30.0, frameW, frameH)
        viewModel.onIntent(ControllerIntent.ScreenTappedForWaypoint(Point2D(500.0, 500.0)))
        assertNull(viewModel.waypoints.value.pointBMeters)
        assertTrue(viewModel.telemetry.value.alertMessage.orEmpty().contains("not calibrated", ignoreCase = true))

        // Enter calibration -> test invalid marker size inputs (outside 2.0..100.0 cm)
        viewModel.onIntent(ControllerIntent.ToggleRecalibrateClicked)
        viewModel.onIntent(ControllerIntent.MarkerSizeCmChanged("1.0"))
        assertNull(viewModel.calibrationSession.value.parsedMarkerSizeCm)
        assertNotNull(viewModel.calibrationSession.value.markerSizeError)

        viewModel.onIntent(ControllerIntent.MarkerSizeCmChanged("150.0"))
        assertNull(viewModel.calibrationSession.value.parsedMarkerSizeCm)

        viewModel.onIntent(ControllerIntent.MarkerSizeCmChanged("12.0"))
        assertEquals(12.0, viewModel.calibrationSession.value.parsedMarkerSizeCm!!, 1e-6)
        assertNull(viewModel.calibrationSession.value.markerSizeError)
    }

    @Test
    fun `3-spot refinement updates sample count, rejects duplicate spot without losing samples, and persists on confirm`() = runTest {
        val fakeBle = FakeBleTransportDriver()
        val storage = InMemoryCalibrationStorage()
        val repo = CalibrationRepository(storage = storage)
        var timeMs = 1000L

        val viewModel = ControllerViewModel(
            bleDriver = fakeBle,
            calibrationRepository = repo,
            clockMs = { timeMs },
            arUcoFloorCalibrator = ArUcoFloorCalibrator(PureKotlinPlanarPoseEstimator)
        )
        viewModel.onCameraIntrinsicsUpdated(intrinsics)
        viewModel.onIntent(ControllerIntent.ConnectBleClicked)
        testDispatcher.scheduler.advanceUntilIdle()

        viewModel.onIntent(ControllerIntent.ToggleRecalibrateClicked)
        viewModel.onIntent(ControllerIntent.MarkerSizeCmChanged("12.0"))

        // Spot 1
        viewModel.onIntent(ControllerIntent.AutoCalibrateClicked)
        assertTrue(viewModel.calibrationSession.value.isCapturingBurst)
        feedEightStationaryFrames(viewModel, syntheticFloorMarker(-0.5, -0.3), { timeMs }, { timeMs += it })
        assertEquals(1, viewModel.calibrationSession.value.samples.size)
        assertNotNull(viewModel.calibrationSession.value.candidateCalibration)

        // Attempt Add Sample at identical spot -> rejected while preserving sample #1
        viewModel.onIntent(ControllerIntent.AddCalibrationSampleClicked)
        timeMs += 33L
        viewModel.onVisionFrameProcessed(syntheticFloorMarker(-0.5, -0.3, timestampMs = timeMs), 30.0, frameW, frameH)
        assertFalse(viewModel.calibrationSession.value.isCapturingBurst)
        assertTrue(viewModel.calibrationSession.value.isErrorStatus)
        assertEquals(1, viewModel.calibrationSession.value.samples.size)

        // Spot 2
        viewModel.onIntent(ControllerIntent.AddCalibrationSampleClicked)
        feedEightStationaryFrames(viewModel, syntheticFloorMarker(0.6, -0.2), { timeMs }, { timeMs += it })
        assertEquals(2, viewModel.calibrationSession.value.samples.size)

        // Spot 3
        viewModel.onIntent(ControllerIntent.AddCalibrationSampleClicked)
        feedEightStationaryFrames(viewModel, syntheticFloorMarker(0.0, 0.6), { timeMs }, { timeMs += it })
        assertEquals(3, viewModel.calibrationSession.value.samples.size)

        // Confirm saves v2 auto-calibration and transitions to READY_CALIBRATED
        viewModel.onIntent(ControllerIntent.ConfirmAutoCalibrationClicked)
        assertFalse(viewModel.telemetry.value.isRecalibrating)
        assertTrue(viewModel.isFloorCalibrated.value)
        assertEquals(SystemState.READY_CALIBRATED, viewModel.telemetry.value.systemState)
        assertEquals(CalibrationMode.ARUCO_AUTO, viewModel.calibration.value.calibrationMode)
        assertEquals(3, viewModel.calibration.value.sampleCount)
        assertEquals(12.0, viewModel.calibration.value.markerSizeCm, 1e-6)

        // Simulate restart -> restored identically
        val restoredRepo = CalibrationRepository(storage = storage)
        val restored = restoredRepo.loadCalibration()!!
        assertEquals(3, restored.sampleCount)
        assertEquals(12.0, restored.markerSizeCm, 1e-6)
        assertTrue(viewModel.calibration.value.matrixH.contentEquals(restored.matrixH))
    }

    @Test
    fun `decoupled safe drive boundary keeps zero metric drift and enforces tap, cat, and watchdog bounds`() = runTest {
        val fakeBle = FakeBleTransportDriver()
        val storage = InMemoryCalibrationStorage()
        val repo = CalibrationRepository(storage = storage)
        var timeMs = 1000L

        val viewModel = ControllerViewModel(
            bleDriver = fakeBle,
            calibrationRepository = repo,
            clockMs = { timeMs },
            arUcoFloorCalibrator = ArUcoFloorCalibrator(PureKotlinPlanarPoseEstimator)
        )
        viewModel.onCameraIntrinsicsUpdated(intrinsics)
        viewModel.onIntent(ControllerIntent.ConnectBleClicked)
        testDispatcher.scheduler.advanceUntilIdle()

        viewModel.onIntent(ControllerIntent.ToggleRecalibrateClicked)
        viewModel.onIntent(ControllerIntent.MarkerSizeCmChanged("12.0"))
        viewModel.onIntent(ControllerIntent.AutoCalibrateClicked)
        feedEightStationaryFrames(viewModel, syntheticFloorMarker(0.0, 0.0), { timeMs }, { timeMs += it })

        val fixedPixelA = Point2D(360.0, 500.0)
        val fixedPixelB = Point2D(620.0, 820.0)
        val beforeDist = HomographyMath.imageToFloor(fixedPixelA, viewModel.calibration.value.matrixH)
            .distanceTo(HomographyMath.imageToFloor(fixedPixelB, viewModel.calibration.value.matrixH))

        // Drag B0..B3 into a tight irregular convex safe drive boundary: [250..700, 350..900]
        val tightBoundary = listOf(
            Point2D(250.0, 350.0),
            Point2D(700.0, 380.0),
            Point2D(660.0, 900.0),
            Point2D(270.0, 860.0)
        )
        tightBoundary.forEachIndexed { idx, pt ->
            viewModel.onIntent(ControllerIntent.UpdateCalibrationHandle(idx, pt))
        }

        val afterDist = HomographyMath.imageToFloor(fixedPixelA, viewModel.calibration.value.matrixH)
            .distanceTo(HomographyMath.imageToFloor(fixedPixelB, viewModel.calibration.value.matrixH))
        assertEquals(beforeDist, afterDist, 1e-9)

        viewModel.onIntent(ControllerIntent.ConfirmAutoCalibrationClicked)
        assertTrue(viewModel.isFloorCalibrated.value)

        // Robot inside tight boundary -> tap outside tight boundary (at 150, 200) is rejected!
        viewModel.onVisionFrameProcessed(syntheticFloorMarker(0.0, 0.0, timestampMs = timeMs), 30.0, frameW, frameH)
        assertTrue(viewModel.telemetry.value.robotPose!!.isWithinBounds)
        viewModel.onIntent(ControllerIntent.ScreenTappedForWaypoint(Point2D(150.0, 200.0)))
        assertNull(viewModel.waypoints.value.pointBMeters)
        assertTrue(viewModel.telemetry.value.alertMessage.orEmpty().contains("outside", ignoreCase = true))

        // Cat outside tight boundary -> rejected in Auto Mode
        viewModel.onIntent(ControllerIntent.TargetingModeChanged(PointBTargetingMode.AUTO_CAT_DETECTION))
        viewModel.onCatDetectionProcessed(
            DetectedCat(
                boundingBoxPx = CatBoundingBoxPx(80.0, 100.0, 180.0, 200.0),
                groundContactPx = Point2D(130.0, 190.0),
                confidence = 0.9f,
                timestampMs = timeMs,
                frameWidthPx = frameW,
                frameHeightPx = frameH
            )
        )
        assertNull(viewModel.waypoints.value.pointBMeters)

        // OpticalWatchdog out-of-bounds triggers immediate E-Stop if robot exits tight boundary
        val sm = SystemStateMachine(SystemState.NAVIGATING)
        val watchdog = OpticalWatchdog()
        viewModel.onVisionFrameProcessed(syntheticFloorMarker(-1.5, -1.5, timestampMs = timeMs), 30.0, frameW, frameH)
        val outsidePose = viewModel.telemetry.value.robotPose!!
        assertFalse(outsidePose.isWithinBounds)
        val decision = watchdog.evaluate(SystemState.NAVIGATING, outsidePose, timeMs, sm)
        assertEquals(WatchdogAction.OUT_OF_BOUNDS_EMERGENCY_STOP, decision.action)
        assertTrue(decision.shouldSendEmergencyStopBurst)
    }

    @Test
    fun `legacy v1 saved calibration triggers upgrade prompt and blocks navigation until auto-calibrated`() = runTest {
        val fakeBle = FakeBleTransportDriver()
        val storage = InMemoryCalibrationStorage()
        storage.save(
            cornersPx = CalibrationRepository.defaultInsetCorners(960.0, 1280.0),
            floorWidthMeters = 2.0,
            floorHeightMeters = 1.5
        )
        val repo = CalibrationRepository(storage = storage)

        val viewModel = ControllerViewModel(
            bleDriver = fakeBle,
            calibrationRepository = repo
        )

        assertFalse(viewModel.isFloorCalibrated.value)
        assertFalse(repo.hasSavedCalibration())
        assertTrue(viewModel.telemetry.value.alertMessage.orEmpty().contains("upgraded", ignoreCase = true))
    }
}
