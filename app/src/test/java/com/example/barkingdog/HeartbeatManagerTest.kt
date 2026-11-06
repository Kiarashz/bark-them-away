package com.example.barkingdog

import android.content.Context
import android.content.ContextWrapper
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HeartbeatManagerTest {

    private class FakeContext : ContextWrapper(null) {
        override fun getApplicationContext(): Context = this
        override fun getSystemService(name: String): Any? = null
    }

    private var callbackTriggerCount = 0

    @Before
    fun setUp() {
        callbackTriggerCount = 0
    }

    @Test
    fun testInitialState() = runTest {
        val manager = HeartbeatManager(
            scope = backgroundScope,
            intervalMs = 60_000L,
            onHeartbeatTrigger = { callbackTriggerCount++ }
        )

        assertFalse(manager.isRunning.value)
        assertEquals(60, manager.remainingSeconds.value)
        assertEquals(0, manager.triggerCount.value)
        assertEquals(0, callbackTriggerCount)
    }

    @Test
    fun testStartHeartbeatDecrementsTimer() = runTest {
        val manager = HeartbeatManager(
            scope = backgroundScope,
            intervalMs = 60_000L,
            onHeartbeatTrigger = { callbackTriggerCount++ }
        )

        manager.startHeartbeat()
        assertTrue(manager.isRunning.value)

        advanceTimeBy(5001L) // 5 seconds + 1ms for tick execution

        assertEquals(55, manager.remainingSeconds.value)
        assertEquals(0, manager.triggerCount.value)
    }

    @Test
    fun testHeartbeatTriggersAt60Seconds() = runTest {
        val manager = HeartbeatManager(
            scope = backgroundScope,
            intervalMs = 60_000L,
            onHeartbeatTrigger = { callbackTriggerCount++ }
        )

        manager.startHeartbeat()

        advanceTimeBy(60_001L) // 60 seconds

        assertEquals(1, manager.triggerCount.value)
        assertEquals(1, callbackTriggerCount)
        assertEquals(60, manager.remainingSeconds.value)
    }

    @Test
    fun testMultipleTriggersOverTime() = runTest {
        val manager = HeartbeatManager(
            scope = backgroundScope,
            intervalMs = 60_000L,
            onHeartbeatTrigger = { callbackTriggerCount++ }
        )

        manager.startHeartbeat()

        advanceTimeBy(180_003L) // 3 full cycles of 60s

        assertEquals(3, manager.triggerCount.value)
        assertEquals(3, callbackTriggerCount)
    }

    @Test
    fun testPauseHeartbeatStopsTimer() = runTest {
        val manager = HeartbeatManager(
            scope = backgroundScope,
            intervalMs = 60_000L,
            onHeartbeatTrigger = { callbackTriggerCount++ }
        )

        manager.startHeartbeat()
        advanceTimeBy(10_001L) // 10s elapsed, 50s remaining

        assertEquals(50, manager.remainingSeconds.value)

        manager.pauseHeartbeat()
        assertFalse(manager.isRunning.value)

        advanceTimeBy(30_000L) // Advance time while paused

        // Should remain at 50s and no trigger
        assertEquals(50, manager.remainingSeconds.value)
        assertEquals(0, manager.triggerCount.value)
    }

    @Test
    fun testResumeHeartbeatContinuesCountdown() = runTest {
        val manager = HeartbeatManager(
            scope = backgroundScope,
            intervalMs = 60_000L,
            onHeartbeatTrigger = { callbackTriggerCount++ }
        )

        manager.startHeartbeat()
        advanceTimeBy(20_001L) // 20s elapsed, 40s remaining
        assertEquals(40, manager.remainingSeconds.value)

        manager.pauseHeartbeat()

        manager.startHeartbeat() // Resume
        assertTrue(manager.isRunning.value)

        advanceTimeBy(40_001L) // Complete remaining 40s

        assertEquals(1, manager.triggerCount.value)
        assertEquals(1, callbackTriggerCount)
    }

    @Test
    fun testResetTimer() = runTest {
        val manager = HeartbeatManager(
            scope = backgroundScope,
            intervalMs = 60_000L,
            onHeartbeatTrigger = { callbackTriggerCount++ }
        )

        manager.startHeartbeat()
        advanceTimeBy(30_001L) // 30s elapsed, 30s remaining
        assertEquals(30, manager.remainingSeconds.value)

        manager.resetTimer()

        assertEquals(60, manager.remainingSeconds.value)

        advanceTimeBy(60_001L) // Should take a full 60s from reset
        assertEquals(1, manager.triggerCount.value)
    }

    @Test
    fun testStopHeartbeatResetsAndPauses() = runTest {
        val manager = HeartbeatManager(
            scope = backgroundScope,
            intervalMs = 60_000L,
            onHeartbeatTrigger = { callbackTriggerCount++ }
        )

        manager.startHeartbeat()
        advanceTimeBy(40_001L) // 20s remaining

        manager.stopHeartbeat()

        assertFalse(manager.isRunning.value)
        assertEquals(60, manager.remainingSeconds.value)

        advanceTimeBy(60_000L)
        assertEquals(0, manager.triggerCount.value)
    }

    @Test
    fun testHeartbeatTriggersBleManagerRotationAndYellowLed() = runTest {
        val bleManager = ApitorBleManager(FakeContext())
        val manager = HeartbeatManager(
            scope = backgroundScope,
            intervalMs = 60_000L,
            bleManager = bleManager,
            isBusyCheck = { false }
        )

        manager.startHeartbeat()
        advanceTimeBy(62_001L) // 60s trigger + 2000ms delay inside 360° pulse

        val queue = bleManager.commandQueue.value
        assertEquals(4, queue.size)

        // Frame 0: Yellow LED
        val expectedYellow = ApitorProtocol.buildLedCommand(color = ApitorProtocol.LedColor.YELLOW)
        assertArrayEquals(expectedYellow, queue[0])

        // Frame 1: Rotate in place (360° at speed 12)
        val expectedRotate = ApitorProtocol.buildRotateInPlaceCommand(speed = 12, clockwise = true)
        assertArrayEquals(expectedRotate, queue[1])

        // Frame 2: Stop All
        val expectedStop = ApitorProtocol.buildStopAllCommand()
        assertArrayEquals(expectedStop, queue[2])

        // Frame 3: LED Off
        val expectedLedOff = ApitorProtocol.buildLedCommand(color = ApitorProtocol.LedColor.OFF)
        assertArrayEquals(expectedLedOff, queue[3])
    }

    @Test
    fun testHeartbeatSkipsWhenBusy() = runTest {
        val bleManager = ApitorBleManager(FakeContext())
        var isBusy = true
        val manager = HeartbeatManager(
            scope = backgroundScope,
            intervalMs = 60_000L,
            bleManager = bleManager,
            isBusyCheck = { isBusy },
            onHeartbeatTrigger = { callbackTriggerCount++ }
        )

        manager.startHeartbeat()
        advanceTimeBy(60_001L)

        // Should skip pulse and callback
        assertEquals(1, manager.skippedCount.value)
        assertEquals(0, manager.triggerCount.value)
        assertEquals(0, callbackTriggerCount)
        assertTrue(bleManager.commandQueue.value.isEmpty())

        // Now set isBusy = false and test next cycle
        isBusy = false
        advanceTimeBy(62_001L)

        assertEquals(1, manager.skippedCount.value)
        assertEquals(1, manager.triggerCount.value)
        assertEquals(1, callbackTriggerCount)
        assertEquals(4, bleManager.commandQueue.value.size)
    }
}
