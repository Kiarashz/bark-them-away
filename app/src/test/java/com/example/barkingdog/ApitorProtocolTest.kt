package com.example.barkingdog

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class ApitorProtocolTest {

    @Test
    fun testMotorPortConstants() {
        assertEquals(0x06.toByte(), ApitorProtocol.MotorPort.M1) // Left track
        assertEquals(0x07.toByte(), ApitorProtocol.MotorPort.M2) // Right track
        assertEquals(0x08.toByte(), ApitorProtocol.MotorPort.M3)
        assertEquals(0x09.toByte(), ApitorProtocol.MotorPort.ALL)
        assertEquals(0x10.toByte(), ApitorProtocol.MotorPort.STOP_ALL)
    }

    @Test
    fun testDirectionConstants() {
        assertEquals(0x00.toByte(), ApitorProtocol.Direction.STOP)
        assertEquals(0x01.toByte(), ApitorProtocol.Direction.FORWARD)
        assertEquals(0x02.toByte(), ApitorProtocol.Direction.BACKWARD)
    }

    @Test
    fun testSteeringConstants() {
        assertEquals("MOVE_FORWARD", ApitorProtocol.MOVE_FORWARD)
        assertEquals("MOVE_BACKWARD", ApitorProtocol.MOVE_BACKWARD)
        assertEquals("TURN_LEFT", ApitorProtocol.TURN_LEFT)
        assertEquals("TURN_RIGHT", ApitorProtocol.TURN_RIGHT)
        assertEquals("ROTATE_IN_PLACE", ApitorProtocol.ROTATE_IN_PLACE)

        assertEquals("MOVE_FORWARD", ApitorProtocol.Steering.MOVE_FORWARD)
        assertEquals("MOVE_BACKWARD", ApitorProtocol.Steering.MOVE_BACKWARD)
        assertEquals("TURN_LEFT", ApitorProtocol.Steering.TURN_LEFT)
        assertEquals("TURN_RIGHT", ApitorProtocol.Steering.TURN_RIGHT)
        assertEquals("ROTATE_IN_PLACE", ApitorProtocol.Steering.ROTATE_IN_PLACE)
    }

    @Test
    fun testSingleMotorCommandFrameAlignment() {
        // M1 (Left track) Forward speed 10
        val m1Frame = ApitorProtocol.buildMotorCommand(
            motor = ApitorProtocol.MotorPort.M1,
            direction = ApitorProtocol.Direction.FORWARD,
            speed = 10
        )
        val expectedM1 = byteArrayOf(
            0x55.toByte(), 0xAA.toByte(), 0x03.toByte(),
            0x06.toByte(), 0x01.toByte(), 0x0A.toByte()
        )
        assertArrayEquals(expectedM1, m1Frame)

        // M2 (Right track) Backward speed 8
        val m2Frame = ApitorProtocol.buildMotorCommand(
            motor = ApitorProtocol.MotorPort.M2,
            direction = ApitorProtocol.Direction.BACKWARD,
            speed = 8
        )
        val expectedM2 = byteArrayOf(
            0x55.toByte(), 0xAA.toByte(), 0x03.toByte(),
            0x07.toByte(), 0x02.toByte(), 0x08.toByte()
        )
        assertArrayEquals(expectedM2, m2Frame)
    }

    @Test
    fun testDualMotorCommandAlignment() {
        val dualFrame = ApitorProtocol.buildDualMotorCommand(
            leftDir = ApitorProtocol.Direction.FORWARD,
            leftSpeed = 12,
            rightDir = ApitorProtocol.Direction.BACKWARD,
            rightSpeed = 6
        )

        assertEquals(12, dualFrame.size)

        // M1 (Left track) frame [0..5]
        val expectedLeft = byteArrayOf(
            0x55.toByte(), 0xAA.toByte(), 0x03.toByte(),
            0x06.toByte(), 0x01.toByte(), 0x0C.toByte()
        )
        // M2 (Right track) frame [6..11]
        val expectedRight = byteArrayOf(
            0x55.toByte(), 0xAA.toByte(), 0x03.toByte(),
            0x07.toByte(), 0x02.toByte(), 0x06.toByte()
        )

        assertArrayEquals(expectedLeft, dualFrame.copyOfRange(0, 6))
        assertArrayEquals(expectedRight, dualFrame.copyOfRange(6, 12))
    }

    @Test
    fun testSequentialDualMotorCommands() {
        val frames = ApitorProtocol.buildSequentialDualMotorCommands(
            leftDir = ApitorProtocol.Direction.FORWARD,
            leftSpeed = 10,
            rightDir = ApitorProtocol.Direction.FORWARD,
            rightSpeed = 10
        )

        assertEquals(2, frames.size)

        val expectedM1 = byteArrayOf(
            0x55.toByte(), 0xAA.toByte(), 0x03.toByte(),
            0x06.toByte(), 0x01.toByte(), 0x0A.toByte()
        )
        val expectedM2 = byteArrayOf(
            0x55.toByte(), 0xAA.toByte(), 0x03.toByte(),
            0x07.toByte(), 0x01.toByte(), 0x0A.toByte()
        )

        assertArrayEquals(expectedM1, frames[0])
        assertArrayEquals(expectedM2, frames[1])
    }

    @Test
    fun testDriveForwardAndBackwardCommands() {
        val forwardFrame = ApitorProtocol.buildDriveForwardCommand(speed = 12)
        val expectedForwardLeft = byteArrayOf(0x55.toByte(), 0xAA.toByte(), 0x03.toByte(), 0x06.toByte(), 0x01.toByte(), 0x0C.toByte())
        val expectedForwardRight = byteArrayOf(0x55.toByte(), 0xAA.toByte(), 0x03.toByte(), 0x07.toByte(), 0x01.toByte(), 0x0C.toByte())
        assertArrayEquals(expectedForwardLeft, forwardFrame.copyOfRange(0, 6))
        assertArrayEquals(expectedForwardRight, forwardFrame.copyOfRange(6, 12))

        val backwardFrame = ApitorProtocol.buildDriveBackwardCommand(speed = 10)
        val expectedBackwardLeft = byteArrayOf(0x55.toByte(), 0xAA.toByte(), 0x03.toByte(), 0x06.toByte(), 0x02.toByte(), 0x0A.toByte())
        val expectedBackwardRight = byteArrayOf(0x55.toByte(), 0xAA.toByte(), 0x03.toByte(), 0x07.toByte(), 0x02.toByte(), 0x0A.toByte())
        assertArrayEquals(expectedBackwardLeft, backwardFrame.copyOfRange(0, 6))
        assertArrayEquals(expectedBackwardRight, backwardFrame.copyOfRange(6, 12))
    }

    @Test
    fun testTurnLeftAndTurnRightCommands() {
        val turnLeftFrame = ApitorProtocol.buildTurnLeftCommand(speed = 12, innerSpeed = 0)
        // Left track stopped, Right track moving forward at 12
        val expectedLeftStop = byteArrayOf(0x55.toByte(), 0xAA.toByte(), 0x03.toByte(), 0x06.toByte(), 0x00.toByte(), 0x00.toByte())
        val expectedRightFwd = byteArrayOf(0x55.toByte(), 0xAA.toByte(), 0x03.toByte(), 0x07.toByte(), 0x01.toByte(), 0x0C.toByte())
        assertArrayEquals(expectedLeftStop, turnLeftFrame.copyOfRange(0, 6))
        assertArrayEquals(expectedRightFwd, turnLeftFrame.copyOfRange(6, 12))

        val turnRightFrame = ApitorProtocol.buildTurnRightCommand(speed = 10, innerSpeed = 2)
        // Left track moving forward at 10, Right track moving forward at 2
        val expectedLeftFwd = byteArrayOf(0x55.toByte(), 0xAA.toByte(), 0x03.toByte(), 0x06.toByte(), 0x01.toByte(), 0x0A.toByte())
        val expectedRightSlow = byteArrayOf(0x55.toByte(), 0xAA.toByte(), 0x03.toByte(), 0x07.toByte(), 0x01.toByte(), 0x02.toByte())
        assertArrayEquals(expectedLeftFwd, turnRightFrame.copyOfRange(0, 6))
        assertArrayEquals(expectedRightSlow, turnRightFrame.copyOfRange(6, 12))
    }

    @Test
    fun testRotateInPlaceCommand() {
        val rotateCw = ApitorProtocol.buildRotateInPlaceCommand(speed = 12, clockwise = true)
        // Left forward, Right backward
        val expectedCwLeft = byteArrayOf(0x55.toByte(), 0xAA.toByte(), 0x03.toByte(), 0x06.toByte(), 0x01.toByte(), 0x0C.toByte())
        val expectedCwRight = byteArrayOf(0x55.toByte(), 0xAA.toByte(), 0x03.toByte(), 0x07.toByte(), 0x02.toByte(), 0x0C.toByte())
        assertArrayEquals(expectedCwLeft, rotateCw.copyOfRange(0, 6))
        assertArrayEquals(expectedCwRight, rotateCw.copyOfRange(6, 12))

        val rotateCcw = ApitorProtocol.buildRotateInPlaceCommand(speed = 8, clockwise = false)
        // Left backward, Right forward
        val expectedCcwLeft = byteArrayOf(0x55.toByte(), 0xAA.toByte(), 0x03.toByte(), 0x06.toByte(), 0x02.toByte(), 0x08.toByte())
        val expectedCcwRight = byteArrayOf(0x55.toByte(), 0xAA.toByte(), 0x03.toByte(), 0x07.toByte(), 0x01.toByte(), 0x08.toByte())
        assertArrayEquals(expectedCcwLeft, rotateCcw.copyOfRange(0, 6))
        assertArrayEquals(expectedCcwRight, rotateCcw.copyOfRange(6, 12))
    }

    @Test
    fun testSteeringCommandByStringAndEnum() {
        val forwardByString = ApitorProtocol.buildSteeringCommand(ApitorProtocol.MOVE_FORWARD, speed = 12)
        val forwardByEnum = ApitorProtocol.buildSteeringCommand(ApitorProtocol.SteeringMode.MOVE_FORWARD, speed = 12)
        assertArrayEquals(forwardByString, forwardByEnum)

        val rotateByString = ApitorProtocol.buildSteeringCommand(ApitorProtocol.ROTATE_IN_PLACE, speed = 10)
        val rotateByEnum = ApitorProtocol.buildSteeringCommand(ApitorProtocol.SteeringMode.ROTATE_IN_PLACE, speed = 10)
        assertArrayEquals(rotateByString, rotateByEnum)
    }

    @Test
    fun testSpeedCapping() {
        val overSpeed = ApitorProtocol.buildMotorCommand(ApitorProtocol.MotorPort.M1, ApitorProtocol.Direction.FORWARD, speed = 99)
        assertEquals(12.toByte(), overSpeed[5])

        val underSpeed = ApitorProtocol.buildMotorCommand(ApitorProtocol.MotorPort.M1, ApitorProtocol.Direction.FORWARD, speed = -5)
        assertEquals(0.toByte(), underSpeed[5])
    }
}
