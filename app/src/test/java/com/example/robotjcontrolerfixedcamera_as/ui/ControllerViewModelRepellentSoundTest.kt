package com.example.robotjcontrolerfixedcamera_as.ui

import com.example.robotjcontrolerfixedcamera_as.audio.RepellentSoundPlayer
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
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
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
class ControllerViewModelRepellentSoundTest {

    private val testDispatcher = StandardTestDispatcher()

    private class FakeBleTransportDriver : BleTransportDriver {
        private val _connectionState = MutableStateFlow(BleConnectionStatus())
        override val connectionState: StateFlow<BleConnectionStatus> = _connectionState

        override suspend fun startScanAndConnect(timeoutMs: Long): Boolean {
            _connectionState.value = BleConnectionStatus(
                isConnected = true,
                isConnecting = false,
                deviceName = "Apitor Robot J"
            )
            return true
        }

        override fun enqueueMotorCommand(command: MotorCommand) {}
        override fun sendEmergencyStopBurst() {}
        override fun disconnect() {
            _connectionState.value = BleConnectionStatus(isConnected = false)
        }
    }

    private class FakeRepellentSoundPlayer(
        private val tracks: List<String> = listOf(
            "fireworks-close-1.mp3",
            "vacuum-cleaner-1.mp3",
            "vacuum-cleaner-2.mp3"
        ),
        initialVolumePercent: Int = 20
    ) : RepellentSoundPlayer {
        val playedTracksHistory = mutableListOf<String>()
        var isCurrentlyPlaying = false
            private set
        var currentVolumePercent = initialVolumePercent
            private set
        var setVolumeToMaxCallCount = 0
            private set
        var stopCallCount = 0
            private set
        var releaseCallCount = 0
            private set
        private var completionCallback: (() -> Unit)? = null

        override fun availableTracks(): List<String> = tracks

        override fun setVolumeToMax() {
            setVolumeToMaxCallCount++
            currentVolumePercent = 100
        }

        override fun playTrack(trackName: String, onTrackCompleted: () -> Unit): Boolean {
            setVolumeToMax()
            playedTracksHistory.add(trackName)
            isCurrentlyPlaying = true
            completionCallback = onTrackCompleted
            return true
        }

        override fun stop() {
            stopCallCount++
            isCurrentlyPlaying = false
            completionCallback = null
        }

        override fun release() {
            releaseCallCount++
            isCurrentlyPlaying = false
            completionCallback = null
        }

        fun simulateUserLoweringVolume(newPercent: Int) {
            currentVolumePercent = newPercent
        }

        fun simulateTrackFinished() {
            val cb = completionCallback
            completionCallback = null
            cb?.invoke()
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

    private fun createDetectedCat(timestampMs: Long = 1000L): DetectedCat {
        val box = CatBoundingBoxPx(
            left = 420.0,
            top = 500.0,
            right = 540.0,
            bottom = 620.0
        )
        return DetectedCat(
            boundingBoxPx = box,
            groundContactPx = Point2D(480.0, 608.0),
            confidence = 0.85f,
            timestampMs = timestampMs,
            frameWidthPx = 960,
            frameHeightPx = 1280
        )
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

    @Test
    fun `US1 - detecting a cat automatically sets volume to 100 percent and plays a random mp3 track across track completions`() = runTest {
        val fakeBle = FakeBleTransportDriver()
        val fakeSoundPlayer = FakeRepellentSoundPlayer(
            tracks = listOf("fireworks-close-1.mp3", "vacuum-cleaner-1.mp3", "vacuum-cleaner-2.mp3"),
            initialVolumePercent = 15 // Start at low volume (15%)
        )
        val viewModel = ControllerViewModel(
            bleDriver = fakeBle,
            stateMachine = SystemStateMachine(),
            repellentSoundPlayer = fakeSoundPlayer,
            random = Random(42),
            clockMs = { testDispatcher.scheduler.currentTime }
        )

        assertEquals(15, fakeSoundPlayer.currentVolumePercent)
        assertFalse(viewModel.telemetry.value.isRepellentSoundPlaying)

        // 1. Cat detected -> volume is boosted to 100% and a random track starts playing
        viewModel.onCatDetectionProcessed(createDetectedCat(timestampMs = 100L))
        assertEquals(100, fakeSoundPlayer.currentVolumePercent)
        assertTrue(fakeSoundPlayer.setVolumeToMaxCallCount >= 1)
        assertTrue(viewModel.telemetry.value.isRepellentSoundPlaying)
        assertTrue(fakeSoundPlayer.isCurrentlyPlaying)
        assertEquals(1, fakeSoundPlayer.playedTracksHistory.size)
        val firstTrack = fakeSoundPlayer.playedTracksHistory.first()
        assertTrue(firstTrack in fakeSoundPlayer.availableTracks())
        assertEquals(firstTrack, viewModel.telemetry.value.activeRepellentTrack)

        // 2. If volume was lowered mid-playback, next cat sighting frame immediately restores volume to 100%
        fakeSoundPlayer.simulateUserLoweringVolume(30)
        assertEquals(30, fakeSoundPlayer.currentVolumePercent)
        viewModel.onCatDetectionProcessed(createDetectedCat(timestampMs = 300L))
        assertEquals(100, fakeSoundPlayer.currentVolumePercent)
        assertEquals(1, fakeSoundPlayer.playedTracksHistory.size)

        // 3. When the current track finishes, next random track chains at 100% volume
        fakeSoundPlayer.simulateUserLoweringVolume(40)
        fakeSoundPlayer.simulateTrackFinished()
        assertEquals(100, fakeSoundPlayer.currentVolumePercent)
        assertEquals(2, fakeSoundPlayer.playedTracksHistory.size)
        assertTrue(viewModel.telemetry.value.isRepellentSoundPlaying)
        assertEquals(
            fakeSoundPlayer.playedTracksHistory.last(),
            viewModel.telemetry.value.activeRepellentTrack
        )
    }

    @Test
    fun `US2 - in MANUAL mode cat detection plays 100 percent volume alert sound without moving robot while manual tap moves robot`() = runTest {
        val fakeBle = FakeBleTransportDriver()
        val fakeSoundPlayer = FakeRepellentSoundPlayer(initialVolumePercent = 0)
        val viewModel = ControllerViewModel(
            bleDriver = fakeBle,
            stateMachine = SystemStateMachine(),
            calibrationRepository = createSeededRepository(),
            repellentSoundPlayer = fakeSoundPlayer,
            random = Random(99),
            clockMs = { testDispatcher.scheduler.currentTime }
        )

        // Connect BLE (defaults to MANUAL mode) and detect robot standing at center of floor
        viewModel.onIntent(ControllerIntent.ConnectBleClicked)
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(PointBTargetingMode.MANUAL, viewModel.telemetry.value.targetingMode)
        assertEquals(SystemState.READY_CALIBRATED, viewModel.telemetry.value.systemState)

        viewModel.onVisionFrameProcessed(
            marker = createRobotMarkerAt(480.0, 640.0),
            fps = 30.0,
            frameWidthPx = 960,
            frameHeightPx = 1280
        )

        // 1. Cat detected while in MANUAL mode -> MUST play repellent sound at 100% volume,
        //    update detectedCat, and MUST NOT set Point B or move robot!
        viewModel.onCatDetectionProcessed(createDetectedCat(timestampMs = 500L))
        assertEquals(100, fakeSoundPlayer.currentVolumePercent)
        assertTrue(viewModel.telemetry.value.isRepellentSoundPlaying)
        assertTrue(fakeSoundPlayer.isCurrentlyPlaying)
        assertNotNull(viewModel.telemetry.value.detectedCat)
        assertNull(viewModel.waypoints.value.pointBMeters)
        assertEquals(SystemState.READY_CALIBRATED, viewModel.telemetry.value.systemState)

        // 2. While in MANUAL mode and alert sound is playing, user taps inside calibrated floor quad ->
        //    robot moves to tapped destination while cat alert sound continues playing
        viewModel.onIntent(ControllerIntent.ScreenTappedForWaypoint(Point2D(620.0, 480.0)))
        assertEquals(SystemState.NAVIGATING, viewModel.telemetry.value.systemState)
        assertNotNull(viewModel.waypoints.value.pointBMeters)
        assertTrue(viewModel.telemetry.value.isRepellentSoundPlaying)

        // 3. Track finishes in MANUAL mode -> chains to next random track at 100% volume!
        fakeSoundPlayer.simulateTrackFinished()
        assertEquals(2, fakeSoundPlayer.playedTracksHistory.size)
        assertTrue(viewModel.telemetry.value.isRepellentSoundPlaying)
        assertEquals(100, fakeSoundPlayer.currentVolumePercent)

        viewModel.onIntent(ControllerIntent.DisconnectBleClicked)
    }

    @Test
    fun `US2 - repellent sound continues playing for 15 seconds after cat leaves sight and resets 15s timer if cat is re-detected in both Manual and Auto modes`() = runTest {
        val fakeBle = FakeBleTransportDriver()
        val fakeSoundPlayer = FakeRepellentSoundPlayer(
            tracks = listOf("vacuum-cleaner-1.mp3", "vacuum-cleaner-2.mp3"),
            initialVolumePercent = 10
        )
        val viewModel = ControllerViewModel(
            bleDriver = fakeBle,
            stateMachine = SystemStateMachine(),
            repellentSoundPlayer = fakeSoundPlayer,
            random = Random(7),
            clockMs = { testDispatcher.scheduler.currentTime }
        )

        // Default is MANUAL mode -> t = 0 ms: Cat detected -> playback starts at 100% volume
        assertEquals(PointBTargetingMode.MANUAL, viewModel.telemetry.value.targetingMode)
        viewModel.onCatDetectionProcessed(createDetectedCat(timestampMs = 0L))
        runCurrent()
        assertEquals(100, fakeSoundPlayer.currentVolumePercent)
        assertTrue(viewModel.telemetry.value.isRepellentSoundPlaying)
        assertEquals(1, fakeSoundPlayer.playedTracksHistory.size)

        // t = 1,000 ms: Cat leaves camera view (detectedCat == null)
        advanceTimeBy(1_000L)
        viewModel.onCatDetectionProcessed(null)
        runCurrent()
        // Sound must remain playing after cat is out of sight
        assertTrue(viewModel.telemetry.value.isRepellentSoundPlaying)
        assertTrue(fakeSoundPlayer.isCurrentlyPlaying)

        // t = 8,000 ms (8s after last detection at t = 0): Track finishes during 15s holdover -> chains to next track
        advanceTimeBy(7_000L)
        fakeSoundPlayer.simulateTrackFinished()
        assertEquals(2, fakeSoundPlayer.playedTracksHistory.size)
        assertTrue(viewModel.telemetry.value.isRepellentSoundPlaying)

        // t = 10,000 ms (10s after t = 0): Cat is detected again! Holdover timer must reset for a new 15s window (until t = 25,000 ms)
        advanceTimeBy(2_000L)
        viewModel.onCatDetectionProcessed(createDetectedCat(timestampMs = 10_000L))
        runCurrent()

        // t = 10,200 ms: Cat leaves camera view again
        advanceTimeBy(200L)
        viewModel.onCatDetectionProcessed(null)
        runCurrent()

        // t = 16,000 ms (past the original 15s mark, but only 6s after the t = 10,000 ms sighting) -> must STILL be playing!
        advanceTimeBy(5_800L)
        runCurrent()
        assertTrue(viewModel.telemetry.value.isRepellentSoundPlaying)
        assertTrue(fakeSoundPlayer.isCurrentlyPlaying)

        // t = 24,999 ms (14,999 ms after the t = 10,000 ms sighting) -> still playing
        advanceTimeBy(8_999L)
        runCurrent()
        assertTrue(viewModel.telemetry.value.isRepellentSoundPlaying)

        // t = 25,000 ms (15,000 ms after the t = 10,000 ms sighting) -> stops automatically!
        advanceTimeBy(1L)
        runCurrent()
        assertFalse(viewModel.telemetry.value.isRepellentSoundPlaying)
        assertFalse(fakeSoundPlayer.isCurrentlyPlaying)
        assertNull(viewModel.telemetry.value.activeRepellentTrack)
    }

    @Test
    fun `US2 and US3 - switching between Manual and Auto modes preserves active repellent sound while Emergency Stop, Recalibrate, and Activity pause stop sound immediately`() = runTest {
        val fakeBle = FakeBleTransportDriver()
        val expandedPool = listOf(
            "fireworks-close-1.mp3",
            "vacuum-cleaner-1.mp3",
            "vacuum-cleaner-2.mp3",
            "dog-bark-loud.mp3"
        )
        val fakeSoundPlayer = FakeRepellentSoundPlayer(tracks = expandedPool, initialVolumePercent = 25)
        val viewModel = ControllerViewModel(
            bleDriver = fakeBle,
            stateMachine = SystemStateMachine(),
            repellentSoundPlayer = fakeSoundPlayer,
            random = Random(1234),
            clockMs = { testDispatcher.scheduler.currentTime }
        )

        // 1. Trigger playback in AUTO_CAT_DETECTION mode and verify tracks from expanded pool are selected at 100% volume
        viewModel.onIntent(ControllerIntent.TargetingModeChanged(PointBTargetingMode.AUTO_CAT_DETECTION))
        viewModel.onCatDetectionProcessed(createDetectedCat(timestampMs = 0L))
        assertEquals(100, fakeSoundPlayer.currentVolumePercent)
        repeat(6) {
            fakeSoundPlayer.simulateTrackFinished()
        }
        assertTrue(fakeSoundPlayer.playedTracksHistory.distinct().size >= 2)
        assertTrue(fakeSoundPlayer.playedTracksHistory.all { it in expandedPool })

        // 2. Switching between AUTO_CAT_DETECTION and MANUAL mode MUST NOT stop repellent sound!
        viewModel.onIntent(ControllerIntent.TargetingModeChanged(PointBTargetingMode.MANUAL))
        assertTrue(viewModel.telemetry.value.isRepellentSoundPlaying)
        assertTrue(fakeSoundPlayer.isCurrentlyPlaying)
        assertNotNull(viewModel.telemetry.value.activeRepellentTrack)

        viewModel.onIntent(ControllerIntent.TargetingModeChanged(PointBTargetingMode.AUTO_CAT_DETECTION))
        assertTrue(viewModel.telemetry.value.isRepellentSoundPlaying)
        assertTrue(fakeSoundPlayer.isCurrentlyPlaying)

        // 3. Pressing Emergency Stop -> stops repellent sound immediately
        viewModel.onIntent(ControllerIntent.EmergencyStopClicked)
        assertFalse(viewModel.telemetry.value.isRepellentSoundPlaying)
        assertFalse(fakeSoundPlayer.isCurrentlyPlaying)
        assertNull(viewModel.telemetry.value.activeRepellentTrack)

        // 4. Acknowledge E-Stop, trigger sound in MANUAL mode, and call onActivityPaused() -> stops immediately
        viewModel.onIntent(ControllerIntent.AcknowledgeEmergencyStopClicked)
        viewModel.onIntent(ControllerIntent.TargetingModeChanged(PointBTargetingMode.MANUAL))
        viewModel.onCatDetectionProcessed(createDetectedCat(timestampMs = 3_000L))
        assertTrue(viewModel.telemetry.value.isRepellentSoundPlaying)

        viewModel.onActivityPaused()
        assertFalse(viewModel.telemetry.value.isRepellentSoundPlaying)
        assertFalse(fakeSoundPlayer.isCurrentlyPlaying)

        // 5. Trigger sound again and enter Recalibrate Floor -> stops immediately
        viewModel.onCatDetectionProcessed(createDetectedCat(timestampMs = 4_000L))
        assertTrue(viewModel.telemetry.value.isRepellentSoundPlaying)
        viewModel.onIntent(ControllerIntent.ToggleRecalibrateClicked)
        assertFalse(viewModel.telemetry.value.isRepellentSoundPlaying)
        assertFalse(fakeSoundPlayer.isCurrentlyPlaying)
    }
}
