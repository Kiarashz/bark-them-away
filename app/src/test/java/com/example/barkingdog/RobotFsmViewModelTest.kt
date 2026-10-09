package com.example.barkingdog

import android.content.Context
import android.graphics.Rect
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class RobotFsmViewModelTest {

    private lateinit var context: Context
    private lateinit var bleManager: ApitorBleManager
    private lateinit var journal: CommandJournal

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        bleManager = ApitorBleManager(context)
        journal = CommandJournal()
    }

    @Test
    fun testInitialUiState() = runTest {
        val viewModel = RobotFsmViewModel(
            bleManager = bleManager,
            journal = journal,
            customScope = backgroundScope
        )

        val state = viewModel.uiState.value
        assertEquals(RobotFsmState.IDLE, state.fsmState)
        assertEquals(RobotConnectionStatus.IDLE, state.connectionStatus)
        assertEquals(60, state.heartbeatSecondsRemaining)
        assertEquals(5.0f, state.trackingSecondsRemaining, 0.01f)
        assertEquals(0, state.journalSize)
    }

    @Test
    fun testFullLifecycleStateTransitionsIdleToTrackingToReturningToIdle() = runTest {
        val viewModel = RobotFsmViewModel(
            bleManager = bleManager,
            journal = journal,
            customScope = backgroundScope
        )

        // 1. Initial IDLE state
        assertEquals(RobotFsmState.IDLE, viewModel.uiState.value.fsmState)

        val cat = DetectedCat(
            label = "Cat",
            confidence = 0.88f,
            boundingBox = Rect(400, 100, 600, 300),
            frameWidth = 1000,
            frameHeight = 1000,
            xCenterRatio = 0.50f,
            zone = SpatialZone.CENTER
        )

        // 2. Cat detected -> Transition IDLE -> TRACKING
        viewModel.onCatDetected(cat)
        assertEquals(RobotFsmState.TRACKING, viewModel.uiState.value.fsmState)

        // 3. Advance 5.0 seconds (5000ms + 1ms) for active tracking window
        advanceTimeBy(5001L)

        // FSM automatically transitions TRACKING -> RETURNING
        assertEquals(RobotFsmState.RETURNING, viewModel.uiState.value.fsmState)
        assertTrue(journal.size > 0) // Journal has logged 20 entries (5000ms / 250ms)

        val totalReturnMs = journal.getJournal().sumOf { it.durationMs }

        // 4. Advance time for reverse return-to-origin playback
        advanceTimeBy(totalReturnMs + 10L)

        // FSM automatically transitions RETURNING -> IDLE
        assertEquals(RobotFsmState.IDLE, viewModel.uiState.value.fsmState)
        assertEquals(0, journal.size) // Journal cleared after successful return
    }

    @Test
    fun testTriggerEmergencyStop() = runTest {
        val viewModel = RobotFsmViewModel(
            bleManager = bleManager,
            journal = journal,
            customScope = backgroundScope
        )

        val cat = DetectedCat("Cat", 0.90f, Rect(0, 0, 200, 200), 1000, 1000, 0.1f, SpatialZone.LEFT)
        viewModel.onCatDetected(cat)

        advanceTimeBy(1001L) // Mid-way through tracking
        assertEquals(RobotFsmState.TRACKING, viewModel.uiState.value.fsmState)

        viewModel.triggerEmergencyStop()

        assertEquals(RobotFsmState.ERROR, viewModel.uiState.value.fsmState)
        assertEquals(0, journal.size)

        // Reset error state back to IDLE
        viewModel.resetErrorState()
        assertEquals(RobotFsmState.IDLE, viewModel.uiState.value.fsmState)
    }
}
