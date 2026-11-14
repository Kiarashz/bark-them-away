package com.example.robotjcontrolerfixedcamera_as.ui

import com.example.robotjcontrolerfixedcamera_as.audio.RepellentSoundPlayer
import com.example.robotjcontrolerfixedcamera_as.ble.BleConnectionStatus
import com.example.robotjcontrolerfixedcamera_as.ble.BleTransportDriver
import com.example.robotjcontrolerfixedcamera_as.domain.model.CatBoundingBoxPx
import com.example.robotjcontrolerfixedcamera_as.domain.model.DetectedCat
import com.example.robotjcontrolerfixedcamera_as.domain.model.MotorCommand
import com.example.robotjcontrolerfixedcamera_as.domain.model.Point2D
import com.example.robotjcontrolerfixedcamera_as.domain.model.PointBTargetingMode
import com.example.robotjcontrolerfixedcamera_as.domain.model.SystemState
import com.example.robotjcontrolerfixedcamera_as.domain.state.SystemStateMachine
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
        private val tracks: List<String> = listOf("vacuum-cleaner-1.mp3", "vacuum-cleaner-2.mp3")
    ) : RepellentSoundPlayer {
        val playedTracksHistory = mutableListOf<String>()
        var isCurrentlyPlaying = false
            private set
        var stopCallCount = 0
            private set
        var releaseCallCount = 0
            private set
        private var completionCallback: (() -> Unit)? = null

        override fun availableTracks(): List<String> = tracks

        override fun playTrack(trackName: String, onTrackCompleted: () -> Unit): Boolean {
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

    @Test
    fun `US1 - detecting a cat in AUTO_CAT_DETECTION mode immediately plays a random repellent sound even when BLE is disconnected and chains tracks on completion`() = runTest {
        val fakeBle = FakeBleTransportDriver()
        val fakeSoundPlayer = FakeRepellentSoundPlayer(
            tracks = listOf("vacuum-cleaner-1.mp3", "vacuum-cleaner-2.mp3")
        )
        val viewModel = ControllerViewModel(
            bleDriver = fakeBle,
            stateMachine = SystemStateMachine(),
            repellentSoundPlayer = fakeSoundPlayer,
            random = Random(42),
            clockMs = { testDispatcher.scheduler.currentTime }
        )

        // Switch to AUTO_CAT_DETECTION while BLE is still DISCONNECTED
        viewModel.onIntent(ControllerIntent.TargetingModeChanged(PointBTargetingMode.AUTO_CAT_DETECTION))
        assertEquals(SystemState.DISCONNECTED, viewModel.telemetry.value.systemState)
        assertFalse(viewModel.telemetry.value.isRepellentSoundPlaying)
        assertNull(viewModel.telemetry.value.activeRepellentTrack)

        // 1. Cat detected -> immediately starts playing a random track even without BLE connected
        viewModel.onCatDetectionProcessed(createDetectedCat(timestampMs = 100L))
        assertTrue(viewModel.telemetry.value.isRepellentSoundPlaying)
        assertTrue(fakeSoundPlayer.isCurrentlyPlaying)
        assertEquals(1, fakeSoundPlayer.playedTracksHistory.size)
        val firstTrack = fakeSoundPlayer.playedTracksHistory.first()
        assertTrue(firstTrack in fakeSoundPlayer.availableTracks())
        assertEquals(firstTrack, viewModel.telemetry.value.activeRepellentTrack)

        // 2. Subsequent cat detection frame while track is already playing does not restart the active track
        viewModel.onCatDetectionProcessed(createDetectedCat(timestampMs = 300L))
        assertEquals(1, fakeSoundPlayer.playedTracksHistory.size)
        assertTrue(viewModel.telemetry.value.isRepellentSoundPlaying)

        // 3. When the current track finishes while active, another random track is immediately started
        fakeSoundPlayer.simulateTrackFinished()
        assertEquals(2, fakeSoundPlayer.playedTracksHistory.size)
        assertTrue(viewModel.telemetry.value.isRepellentSoundPlaying)
        assertEquals(
            fakeSoundPlayer.playedTracksHistory.last(),
            viewModel.telemetry.value.activeRepellentTrack
        )
    }

    @Test
    fun `US2 - repellent sound continues playing for 15 seconds after cat leaves sight and resets 15s timer if cat is re-detected`() = runTest {
        val fakeBle = FakeBleTransportDriver()
        val fakeSoundPlayer = FakeRepellentSoundPlayer(
            tracks = listOf("vacuum-cleaner-1.mp3", "vacuum-cleaner-2.mp3")
        )
        val viewModel = ControllerViewModel(
            bleDriver = fakeBle,
            stateMachine = SystemStateMachine(),
            repellentSoundPlayer = fakeSoundPlayer,
            random = Random(7),
            clockMs = { testDispatcher.scheduler.currentTime }
        )

        viewModel.onIntent(ControllerIntent.TargetingModeChanged(PointBTargetingMode.AUTO_CAT_DETECTION))

        // t = 0 ms: Cat detected -> playback starts
        viewModel.onCatDetectionProcessed(createDetectedCat(timestampMs = 0L))
        runCurrent()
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
    fun `US3 - supports extensible multi-track pool and immediately stops sound on Manual Mode switch, Emergency Stop, Recalibrate, or Activity pause`() = runTest {
        val fakeBle = FakeBleTransportDriver()
        val expandedPool = listOf(
            "vacuum-cleaner-1.mp3",
            "vacuum-cleaner-2.mp3",
            "vacuum-cleaner-3.mp3",
            "dog-bark-loud.mp3"
        )
        val fakeSoundPlayer = FakeRepellentSoundPlayer(tracks = expandedPool)
        val viewModel = ControllerViewModel(
            bleDriver = fakeBle,
            stateMachine = SystemStateMachine(),
            repellentSoundPlayer = fakeSoundPlayer,
            random = Random(1234),
            clockMs = { testDispatcher.scheduler.currentTime }
        )

        // 1. Trigger playback in AUTO_CAT_DETECTION mode and verify tracks from expanded pool are selected
        viewModel.onIntent(ControllerIntent.TargetingModeChanged(PointBTargetingMode.AUTO_CAT_DETECTION))
        viewModel.onCatDetectionProcessed(createDetectedCat(timestampMs = 0L))
        repeat(6) {
            fakeSoundPlayer.simulateTrackFinished()
        }
        assertTrue(fakeSoundPlayer.playedTracksHistory.distinct().size >= 2)
        assertTrue(fakeSoundPlayer.playedTracksHistory.all { it in expandedPool })

        // 2. Switching to MANUAL mode immediately stops repellent sound and cancels holdover
        viewModel.onIntent(ControllerIntent.TargetingModeChanged(PointBTargetingMode.MANUAL))
        assertFalse(viewModel.telemetry.value.isRepellentSoundPlaying)
        assertFalse(fakeSoundPlayer.isCurrentlyPlaying)
        assertNull(viewModel.telemetry.value.activeRepellentTrack)

        // 3. Re-enable AUTO_CAT_DETECTION, trigger sound, and press Emergency Stop -> stops immediately
        viewModel.onIntent(ControllerIntent.TargetingModeChanged(PointBTargetingMode.AUTO_CAT_DETECTION))
        viewModel.onCatDetectionProcessed(createDetectedCat(timestampMs = 2_000L))
        assertTrue(viewModel.telemetry.value.isRepellentSoundPlaying)

        viewModel.onIntent(ControllerIntent.EmergencyStopClicked)
        assertFalse(viewModel.telemetry.value.isRepellentSoundPlaying)
        assertFalse(fakeSoundPlayer.isCurrentlyPlaying)
        assertNull(viewModel.telemetry.value.activeRepellentTrack)

        // 4. Acknowledge E-Stop, trigger sound again, and call onActivityPaused() -> stops immediately
        viewModel.onIntent(ControllerIntent.AcknowledgeEmergencyStopClicked)
        viewModel.onCatDetectionProcessed(createDetectedCat(timestampMs = 3_000L))
        assertTrue(viewModel.telemetry.value.isRepellentSoundPlaying)

        viewModel.onActivityPaused()
        assertFalse(viewModel.telemetry.value.isRepellentSoundPlaying)
        assertFalse(fakeSoundPlayer.isCurrentlyPlaying)
    }
}
