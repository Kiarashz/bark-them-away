package com.example.robotjcontrolerfixedcamera_as.ble

import com.example.robotjcontrolerfixedcamera_as.domain.model.LedColor
import com.example.robotjcontrolerfixedcamera_as.domain.model.MotorCommand
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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

    @Test
    fun `idle LED command dispatches exact 7-byte Apitor LED frame with zero motor frames`() = runTest {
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

        queue.enqueueLedColor(LedColor.BLUE)
        runCurrent()

        assertEquals(1, sentPayloads.size)
        assertArrayEquals(
            BlePacketSerializer.buildApitorLedFrame(LedColor.BLUE),
            sentPayloads[0]
        )
        assertFalse(BlePacketSerializer.isValidFrame(sentPayloads[0]))

        queue.stop()
    }

    @Test
    fun `stop drains pending LED commands so restart emits no stale frames`() = runTest {
        val sentPayloads = mutableListOf<ByteArray>()
        val queue = BleRateLimitedQueue(
            scope = backgroundScope,
            minIntervalMs = 50L
        ) { payload ->
            sentPayloads.add(payload)
            true
        }

        // Enqueue while stopped, then call stop() to drain
        queue.enqueueLedColor(LedColor.PURPLE)
        queue.stop()

        queue.start()
        advanceTimeBy(100L)
        runCurrent()

        assertEquals(0, sentPayloads.size)
        queue.stop()
    }

    @Test
    fun `motor commands take priority ahead of LED while still dispatching LED without starvation`() = runTest {
        val sentPayloads = mutableListOf<ByteArray>()
        val queue = BleRateLimitedQueue(
            scope = backgroundScope,
            minIntervalMs = 50L
        ) { payload ->
            sentPayloads.add(payload)
            true
        }

        // Queue both a motor command and an LED command before consumer starts
        queue.enqueueLedColor(LedColor.CYAN)
        queue.enqueue(MotorCommand(60, 60))

        queue.start()
        runCurrent()

        // Motor command MUST dispatch first, and pending LED command piggybacks without starvation
        assertEquals(2, sentPayloads.size)
        assertArrayEquals(BlePacketSerializer.serialize(MotorCommand(60, 60)), sentPayloads[0])
        assertArrayEquals(BlePacketSerializer.buildApitorLedFrame(LedColor.CYAN), sentPayloads[1])

        // Continuous 20 Hz driving continues cleanly on the 50 ms cadence
        advanceTimeBy(50L)
        queue.enqueue(MotorCommand(70, 70))
        runCurrent()
        assertEquals(3, sentPayloads.size)
        assertArrayEquals(BlePacketSerializer.serialize(MotorCommand(70, 70)), sentPayloads[2])

        queue.stop()
    }

    @Test
    fun `emergency stop drains pending LED command, prevents concurrent write overlap, and allows post-estop LED`() = runTest {
        val sentPayloads = mutableListOf<ByteArray>()
        val inFlightWrites = AtomicInteger(0)
        var maxConcurrentWrites = 0

        val queue = BleRateLimitedQueue(
            scope = backgroundScope,
            minIntervalMs = 50L,
            emergencyBurstCount = 3,
            emergencyBurstSpacingMs = 15L
        ) { payload ->
            val current = inFlightWrites.incrementAndGet()
            if (current > maxConcurrentWrites) {
                maxConcurrentWrites = current
            }
            delay(10L)
            sentPayloads.add(payload)
            inFlightWrites.decrementAndGet()
            true
        }

        // Pending motor + LED before Emergency Stop
        queue.enqueue(MotorCommand(80, 80))
        queue.enqueueLedColor(LedColor.RED)

        // Trigger Emergency Stop BEFORE starting consumer -> pending LED & motor are immediately drained
        queue.triggerEmergencyStopBurst()
        queue.start()
        advanceTimeBy(120L)
        runCurrent()

        val expectedStop = BlePacketSerializer.serialize(MotorCommand.stop())
        assertEquals(3, sentPayloads.size)
        sentPayloads.forEach { frame ->
            assertArrayEquals(expectedStop, frame)
        }
        assertEquals("BLE GATT writes must never overlap concurrently", 1, maxConcurrentWrites)

        // After Emergency Stop burst completes, subsequent keep-alive LED frame dispatches with 0 motor frames
        queue.enqueueLedColor(LedColor.GREEN)
        advanceTimeBy(60L)
        runCurrent()

        assertEquals(4, sentPayloads.size)
        assertArrayEquals(BlePacketSerializer.buildApitorLedFrame(LedColor.GREEN), sentPayloads[3])
        assertTrue(maxConcurrentWrites <= 1)

        queue.stop()
    }
}
