package com.example.robotjcontrolerfixedcamera_as.ble

import com.example.robotjcontrolerfixedcamera_as.domain.model.MotorCommand
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BleRateLimitedQueueTest {

    @Test
    fun `conflated queue overwrites intermediate stale commands within 50ms window`() = runTest {
        val sentPayloads = mutableListOf<ByteArray>()
        val queue = BleRateLimitedQueue(
            scope = backgroundScope,
            minIntervalMs = 50L
        ) { payload ->
            sentPayloads.add(payload)
            true
        }

        queue.start()
        runCurrent()

        // First command is dispatched immediately
        queue.enqueue(MotorCommand(20, 20))
        runCurrent()
        assertEquals(1, sentPayloads.size)
        assertEquals(20.toByte(), sentPayloads[0][2])

        // Rapidly enqueue 3 commands while within the 50ms throttle window
        queue.enqueue(MotorCommand(30, 30))
        queue.enqueue(MotorCommand(40, 40))
        queue.enqueue(MotorCommand(80, 80))
        advanceTimeBy(25L)
        runCurrent()
        // Still only 1 sent before 50ms elapses
        assertEquals(1, sentPayloads.size)

        // Advance past 50ms window -> only the latest command (80, 80) is sent
        advanceTimeBy(30L)
        runCurrent()
        assertEquals(2, sentPayloads.size)
        assertEquals(80.toByte(), sentPayloads[1][2])
        assertEquals(80.toByte(), sentPayloads[1][3])

        queue.stop()
    }

    @Test
    fun `emergency stop burst immediately transmits 3 consecutive full stop frames`() = runTest {
        val sentPayloads = mutableListOf<ByteArray>()
        val queue = BleRateLimitedQueue(
            scope = TestScope(StandardTestDispatcher(testScheduler)),
            minIntervalMs = 50L,
            emergencyBurstCount = 3,
            emergencyBurstSpacingMs = 15L
        ) { payload ->
            sentPayloads.add(payload)
            true
        }

        queue.triggerEmergencyStopBurst()
        advanceTimeBy(50L)
        runCurrent()

        assertEquals(3, sentPayloads.size)
        val expectedStop = byteArrayOf(0xAB.toByte(), 0xCD.toByte(), 0x00, 0x00, 0x66)
        sentPayloads.forEach { frame ->
            assertArrayEquals(expectedStop, frame)
        }
    }
}
