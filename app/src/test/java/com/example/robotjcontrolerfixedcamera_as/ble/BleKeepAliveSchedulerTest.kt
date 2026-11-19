package com.example.robotjcontrolerfixedcamera_as.ble

import com.example.robotjcontrolerfixedcamera_as.domain.model.LedColor
import kotlin.random.Random
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BleKeepAliveSchedulerTest {

    @Test(expected = IllegalArgumentException::class)
    fun `rejects non-positive keep-alive interval`() = runTest {
        BleKeepAliveScheduler(
            scope = backgroundScope,
            intervalMs = 0L,
            onKeepAliveTick = {}
        )
    }

    @Test
    fun `emits 30 non-repeating visible LED colors across 30 virtual minutes at 60s cadence`() = runTest {
        val dispatchedColors = mutableListOf<LedColor>()
        val scheduler = BleKeepAliveScheduler(
            scope = backgroundScope,
            intervalMs = BleKeepAliveScheduler.DEFAULT_INTERVAL_MS,
            random = Random(12345L)
        ) { color ->
            dispatchedColors.add(color)
        }

        assertEquals(60_000L, BleKeepAliveScheduler.DEFAULT_INTERVAL_MS)
        assertFalse(scheduler.isRunning)
        assertNull(scheduler.lastColor)

        scheduler.start()
        assertTrue(scheduler.isRunning)

        // Just before first 60s boundary -> 0 ticks sent yet
        advanceTimeBy(59_999L)
        runCurrent()
        assertEquals(0, dispatchedColors.size)

        // Crossing 60,000 ms -> first tick fires
        advanceTimeBy(1L)
        runCurrent()
        assertEquals(1, dispatchedColors.size)
        assertEquals(dispatchedColors.last(), scheduler.lastColor)

        // Advance remaining 29 minutes (total 30 minutes = 1,800,000 ms)
        advanceTimeBy(29 * 60_000L)
        runCurrent()
        assertEquals(30, dispatchedColors.size)

        dispatchedColors.forEachIndexed { index, color ->
            assertNotEquals("Tick $index must never select OFF", LedColor.OFF, color)
            if (index > 0) {
                assertNotEquals(
                    "Tick $index must not repeat previous color",
                    dispatchedColors[index - 1],
                    color
                )
            }
        }

        scheduler.stop()
        assertFalse(scheduler.isRunning)
        assertNull(scheduler.lastColor)
    }

    @Test
    fun `continues scheduling subsequent ticks after transient tick callback exception`() = runTest {
        val dispatchedColors = mutableListOf<LedColor>()
        var callCount = 0
        val scheduler = BleKeepAliveScheduler(
            scope = backgroundScope,
            intervalMs = 60_000L,
            random = Random(99L)
        ) { color ->
            callCount++
            if (callCount == 2) {
                throw IllegalStateException("Simulated transient BLE write failure")
            }
            dispatchedColors.add(color)
        }

        scheduler.start()
        advanceTimeBy(3 * 60_000L)
        runCurrent()

        assertEquals(3, callCount)
        assertEquals(2, dispatchedColors.size)
        scheduler.stop()
    }

    @Test
    fun `emits zero ticks before start and stops immediately on stop`() = runTest {
        val dispatchedColors = mutableListOf<LedColor>()
        val scheduler = BleKeepAliveScheduler(
            scope = backgroundScope,
            intervalMs = 60_000L,
            random = Random(7L)
        ) { color ->
            dispatchedColors.add(color)
        }

        // Never started -> 0 ticks even after 5 minutes
        advanceTimeBy(5 * 60_000L)
        runCurrent()
        assertEquals(0, dispatchedColors.size)

        // Start, let 1 tick fire, then stop
        scheduler.start()
        advanceTimeBy(60_000L)
        runCurrent()
        assertEquals(1, dispatchedColors.size)

        scheduler.stop()
        assertFalse(scheduler.isRunning)
        assertNull(scheduler.lastColor)

        // Advance another 5 minutes while stopped -> still only 1 tick
        advanceTimeBy(5 * 60_000L)
        runCurrent()
        assertEquals(1, dispatchedColors.size)
    }

    @Test
    fun `start is idempotent while running and five reconnect cycles keep exactly one active schedule`() = runTest {
        val dispatchedColors = mutableListOf<LedColor>()
        val scheduler = BleKeepAliveScheduler(
            scope = backgroundScope,
            intervalMs = 60_000L,
            random = Random(2026L)
        ) { color ->
            dispatchedColors.add(color)
        }

        // Duplicate start() calls while active must not spawn overlapping timers
        scheduler.start()
        scheduler.start()
        scheduler.start()
        advanceTimeBy(60_000L)
        runCurrent()
        assertEquals(1, dispatchedColors.size)
        scheduler.stop()

        // 5 consecutive disconnect/reconnect cycles
        repeat(5) { cycle ->
            val countBeforeCycle = dispatchedColors.size
            // While disconnected: 0 ticks over 2 minutes
            advanceTimeBy(2 * 60_000L)
            runCurrent()
            assertEquals("Cycle $cycle emitted ticks while disconnected", countBeforeCycle, dispatchedColors.size)

            // Reconnect and verify strictly 1 tick per 60s
            scheduler.start()
            advanceTimeBy(60_000L)
            runCurrent()
            assertEquals("Cycle $cycle expected exactly 1 tick after 60s", countBeforeCycle + 1, dispatchedColors.size)
            scheduler.stop()
        }

        // Final connected session: 3 minutes -> strictly 3 ticks (no duplicate schedules accumulated)
        val countBeforeFinal = dispatchedColors.size
        scheduler.start()
        advanceTimeBy(3 * 60_000L)
        runCurrent()
        assertEquals(countBeforeFinal + 3, dispatchedColors.size)
        scheduler.stop()
    }
}
