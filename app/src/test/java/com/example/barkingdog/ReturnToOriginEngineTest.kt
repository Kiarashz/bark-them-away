package com.example.barkingdog

import android.content.Context
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class ReturnToOriginEngineTest {

    private lateinit var context: Context
    private lateinit var bleManager: ApitorBleManager
    private lateinit var journal: CommandJournal
    private var returnFinishedCalled = false

    @Before
    fun setUp() {
        context = ApplicationProviderHolder.getContext()
        bleManager = ApitorBleManager(context)
        journal = CommandJournal()
        returnFinishedCalled = false
    }

    private object ApplicationProviderHolder {
        fun getContext(): Context = androidx.test.core.app.ApplicationProvider.getApplicationContext()
    }

    @Test
    fun testInitialState() = runTest {
        val engine = ReturnToOriginEngine(
            scope = backgroundScope,
            bleManager = bleManager,
            journal = journal
        )

        assertEquals(ReturnState.IDLE, engine.state.value)
        assertEquals(0, engine.currentStepIndex.value)
        assertEquals(0, engine.totalSteps.value)
        assertEquals(0L, engine.remainingReturnMs.value)
    }

    @Test
    fun testStartReturnSequenceWithEmptyJournalCompletesImmediately() = runTest {
        val engine = ReturnToOriginEngine(
            scope = backgroundScope,
            bleManager = bleManager,
            journal = journal,
            onReturnFinished = { returnFinishedCalled = true }
        )

        engine.startReturnSequence()

        advanceTimeBy(1L)

        assertEquals(ReturnState.COMPLETED, engine.state.value)
        assertTrue(returnFinishedCalled)
    }

    @Test
    fun testSequentialInvertedPlaybackAndJournalClearing() = runTest {
        // Record Step 1: Forward 1000ms
        journal.record(
            leftMotorDir = ApitorProtocol.Direction.FORWARD,
            leftMotorSpeed = 12,
            rightMotorDir = ApitorProtocol.Direction.FORWARD,
            rightMotorSpeed = 12,
            durationMs = 1000L
        )
        // Record Step 2: Turn Left 500ms
        journal.record(
            leftMotorDir = ApitorProtocol.Direction.STOP,
            leftMotorSpeed = 0,
            rightMotorDir = ApitorProtocol.Direction.FORWARD,
            rightMotorSpeed = 12,
            durationMs = 500L
        )

        val engine = ReturnToOriginEngine(
            scope = backgroundScope,
            bleManager = bleManager,
            journal = journal,
            onReturnFinished = { returnFinishedCalled = true }
        )

        assertEquals(2, journal.size)

        engine.startReturnSequence()

        assertEquals(ReturnState.RETURNING, engine.state.value)
        assertEquals(2, engine.totalSteps.value)
        assertEquals(1500L, engine.remainingReturnMs.value)

        // Advance 501ms -> Step 1 completes and Step 2 starts
        advanceTimeBy(501L)
        assertEquals(2, engine.currentStepIndex.value)

        // Advance remaining 1000ms -> Step 2 completes
        advanceTimeBy(1001L)

        assertEquals(ReturnState.COMPLETED, engine.state.value)
        assertTrue(returnFinishedCalled)
        assertEquals(0, journal.size) // Journal cleared after successful return
        assertEquals(0L, engine.remainingReturnMs.value)

        // Verify initial GREEN LED frame was dispatched
        val expectedGreenLed = ApitorProtocol.buildLedCommand(color = ApitorProtocol.LedColor.GREEN)
        assertArrayEquals(expectedGreenLed, bleManager.commandQueue.value[0])
    }

    @Test
    fun testCancelReturn() = runTest {
        journal.record(
            leftMotorDir = ApitorProtocol.Direction.FORWARD,
            leftMotorSpeed = 12,
            rightMotorDir = ApitorProtocol.Direction.FORWARD,
            rightMotorSpeed = 12,
            durationMs = 2000L
        )

        val engine = ReturnToOriginEngine(
            scope = backgroundScope,
            bleManager = bleManager,
            journal = journal
        )

        engine.startReturnSequence()
        advanceTimeBy(500L)

        assertEquals(ReturnState.RETURNING, engine.state.value)

        engine.cancelReturn()

        assertEquals(ReturnState.IDLE, engine.state.value)
        assertEquals(0, engine.currentStepIndex.value)
    }
}
