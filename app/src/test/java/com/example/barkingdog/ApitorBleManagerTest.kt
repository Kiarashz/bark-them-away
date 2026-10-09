package com.example.barkingdog

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ApitorBleManagerTest {

    private lateinit var context: Context
    private lateinit var bleManager: ApitorBleManager

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        bleManager = ApitorBleManager(context)
    }

    @Test
    fun testInitialStatusIsIdle() {
        assertEquals(RobotConnectionStatus.IDLE, bleManager.connectionStatus.value)
        assertTrue(bleManager.commandQueue.value.isEmpty())
    }

    @Test
    fun testConnectionStatusUpdates() {
        bleManager.updateConnectionStatusForTesting(RobotConnectionStatus.SCANNING)
        assertEquals(RobotConnectionStatus.SCANNING, bleManager.connectionStatus.value)

        bleManager.updateConnectionStatusForTesting(RobotConnectionStatus.CONNECTING)
        assertEquals(RobotConnectionStatus.CONNECTING, bleManager.connectionStatus.value)

        bleManager.updateConnectionStatusForTesting(RobotConnectionStatus.CONNECTED)
        assertEquals(RobotConnectionStatus.CONNECTED, bleManager.connectionStatus.value)

        bleManager.updateConnectionStatusForTesting(RobotConnectionStatus.DISCONNECTED)
        assertEquals(RobotConnectionStatus.DISCONNECTED, bleManager.connectionStatus.value)

        bleManager.updateConnectionStatusForTesting(RobotConnectionStatus.ERROR)
        assertEquals(RobotConnectionStatus.ERROR, bleManager.connectionStatus.value)
    }

    @Test
    fun testDriveForwardEnqueuesCorrectFrame() {
        bleManager.driveForward(speed = 10)

        val queue = bleManager.commandQueue.value
        assertEquals(1, queue.size)

        val expected = ApitorProtocol.buildDriveForwardCommand(speed = 10)
        assertArrayEquals(expected, queue[0])
    }

    @Test
    fun testDriveBackwardEnqueuesCorrectFrame() {
        bleManager.driveBackward(speed = 8)

        val queue = bleManager.commandQueue.value
        assertEquals(1, queue.size)

        val expected = ApitorProtocol.buildDriveBackwardCommand(speed = 8)
        assertArrayEquals(expected, queue[0])
    }

    @Test
    fun testTurnLeftEnqueuesCorrectFrame() {
        bleManager.turnLeft(speed = 12, innerSpeed = 0)

        val queue = bleManager.commandQueue.value
        assertEquals(1, queue.size)

        val expected = ApitorProtocol.buildTurnLeftCommand(speed = 12, innerSpeed = 0)
        assertArrayEquals(expected, queue[0])
    }

    @Test
    fun testTurnRightEnqueuesCorrectFrame() {
        bleManager.turnRight(speed = 10, innerSpeed = 2)

        val queue = bleManager.commandQueue.value
        assertEquals(1, queue.size)

        val expected = ApitorProtocol.buildTurnRightCommand(speed = 10, innerSpeed = 2)
        assertArrayEquals(expected, queue[0])
    }

    @Test
    fun testRotatePulseEnqueuesCorrectFrame() {
        bleManager.rotatePulse(speed = 12, clockwise = true, durationMs = 500L)

        val queue = bleManager.commandQueue.value
        assertEquals(1, queue.size)

        val expected = ApitorProtocol.buildRotateInPlaceCommand(speed = 12, clockwise = true)
        assertArrayEquals(expected, queue[0])
    }

    @Test
    fun testDriveSteeringByModeEnqueuesCorrectFrame() {
        bleManager.driveSteering(ApitorProtocol.SteeringMode.ROTATE_IN_PLACE, speed = 8)

        val queue = bleManager.commandQueue.value
        assertEquals(1, queue.size)

        val expected = ApitorProtocol.buildSteeringCommand(ApitorProtocol.SteeringMode.ROTATE_IN_PLACE, speed = 8)
        assertArrayEquals(expected, queue[0])
    }

    @Test
    fun testEmergencyStopEnqueuesStopAllAndLedOffFrames() {
        bleManager.emergencyStop()

        val queue = bleManager.commandQueue.value
        assertEquals(2, queue.size)

        val expectedStop = ApitorProtocol.buildStopAllCommand()
        val expectedLedOff = ApitorProtocol.buildLedCommand(color = ApitorProtocol.LedColor.OFF)

        assertArrayEquals(expectedStop, queue[0])
        assertArrayEquals(expectedLedOff, queue[1])
    }

    @Test
    fun testClearCommandQueue() {
        bleManager.driveForward()
        bleManager.turnLeft()
        assertEquals(2, bleManager.commandQueue.value.size)

        bleManager.clearCommandQueue()
        assertTrue(bleManager.commandQueue.value.isEmpty())
    }
}
