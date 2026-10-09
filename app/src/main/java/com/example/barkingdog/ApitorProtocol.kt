package com.example.barkingdog

import java.util.UUID

object ApitorProtocol {
    val UUID_SERVICE: UUID = UUID.fromString("0000f0ff-0000-1000-8000-00805f9b34fb")
    val UUID_WRITE: UUID = UUID.fromString("0000f001-0000-1000-8000-00805f9b34fb")
    val UUID_NOTIFY: UUID = UUID.fromString("0000f002-0000-1000-8000-00805f9b34fb")

    const val DEVICE_NAME_PREFIX = "apitortj"

    // Authorization frame for Robot J
    val AUTH_FRAME_ROBOT_J: ByteArray = byteArrayOf(
        0x55.toByte(), 0xAA.toByte(), 0x11.toByte(), 0x20.toByte(),
        'C'.code.toByte(), 'n'.code.toByte(), '5'.code.toByte(), 'A'.code.toByte(),
        't'.code.toByte(), 'g'.code.toByte(), 'Z'.code.toByte(), 'L'.code.toByte(),
        'J'.code.toByte(), 'v'.code.toByte(), 'q'.code.toByte(), 'r'.code.toByte(),
        '8'.code.toByte(), 'c'.code.toByte(), 'D'.code.toByte(), 'z'.code.toByte()
    )

    object MotorPort {
        const val M1: Byte = 0x06 // Left Track
        const val M2: Byte = 0x07 // Right Track
        const val M3: Byte = 0x08
        const val ALL: Byte = 0x09
        const val STOP_ALL: Byte = 0x10
    }

    object Direction {
        const val STOP: Byte = 0x00
        const val FORWARD: Byte = 0x01
        const val BACKWARD: Byte = 0x02
    }

    object Steering {
        const val MOVE_FORWARD = "MOVE_FORWARD"
        const val MOVE_BACKWARD = "MOVE_BACKWARD"
        const val TURN_LEFT = "TURN_LEFT"
        const val TURN_RIGHT = "TURN_RIGHT"
        const val ROTATE_IN_PLACE = "ROTATE_IN_PLACE"
    }

    const val MOVE_FORWARD = Steering.MOVE_FORWARD
    const val MOVE_BACKWARD = Steering.MOVE_BACKWARD
    const val TURN_LEFT = Steering.TURN_LEFT
    const val TURN_RIGHT = Steering.TURN_RIGHT
    const val ROTATE_IN_PLACE = Steering.ROTATE_IN_PLACE

    enum class SteeringMode {
        MOVE_FORWARD,
        MOVE_BACKWARD,
        TURN_LEFT,
        TURN_RIGHT,
        ROTATE_IN_PLACE
    }

    enum class LedColor(val code: Byte) {
        OFF(0x00),
        RED(0x01),
        ORANGE(0x02),
        YELLOW(0x03),
        GREEN(0x04),
        CYAN(0x05),
        BLUE(0x06),
        PURPLE(0x07),
        WHITE(0x0A)
    }

    fun buildMotorCommand(motor: Byte, direction: Byte, speed: Int = 12): ByteArray {
        val cappedSpeed = speed.coerceIn(0, 12).toByte()
        return byteArrayOf(
            0x55.toByte(),
            0xAA.toByte(),
            0x03.toByte(),
            motor,
            direction,
            cappedSpeed
        )
    }

    fun buildDualMotorCommand(
        leftDir: Byte,
        leftSpeed: Int = 12,
        rightDir: Byte,
        rightSpeed: Int = 12
    ): ByteArray {
        val m1Frame = buildMotorCommand(MotorPort.M1, leftDir, leftSpeed)
        val m2Frame = buildMotorCommand(MotorPort.M2, rightDir, rightSpeed)
        return m1Frame + m2Frame
    }

    fun buildSequentialDualMotorCommands(
        leftDir: Byte,
        leftSpeed: Int = 12,
        rightDir: Byte,
        rightSpeed: Int = 12
    ): List<ByteArray> {
        return listOf(
            buildMotorCommand(MotorPort.M1, leftDir, leftSpeed),
            buildMotorCommand(MotorPort.M2, rightDir, rightSpeed)
        )
    }

    fun buildDriveForwardCommand(speed: Int = 12): ByteArray {
        return buildDualMotorCommand(
            leftDir = Direction.FORWARD,
            leftSpeed = speed,
            rightDir = Direction.FORWARD,
            rightSpeed = speed
        )
    }

    fun buildDriveBackwardCommand(speed: Int = 12): ByteArray {
        return buildDualMotorCommand(
            leftDir = Direction.BACKWARD,
            leftSpeed = speed,
            rightDir = Direction.BACKWARD,
            rightSpeed = speed
        )
    }

    fun buildTurnLeftCommand(speed: Int = 12, innerSpeed: Int = 0): ByteArray {
        val leftDir = if (innerSpeed > 0) Direction.FORWARD else Direction.STOP
        return buildDualMotorCommand(
            leftDir = leftDir,
            leftSpeed = innerSpeed,
            rightDir = Direction.FORWARD,
            rightSpeed = speed
        )
    }

    fun buildTurnRightCommand(speed: Int = 12, innerSpeed: Int = 0): ByteArray {
        val rightDir = if (innerSpeed > 0) Direction.FORWARD else Direction.STOP
        return buildDualMotorCommand(
            leftDir = Direction.FORWARD,
            leftSpeed = speed,
            rightDir = rightDir,
            rightSpeed = innerSpeed
        )
    }

    fun buildRotateInPlaceCommand(speed: Int = 12, clockwise: Boolean = true): ByteArray {
        val (leftDir, rightDir) = if (clockwise) {
            Direction.FORWARD to Direction.BACKWARD
        } else {
            Direction.BACKWARD to Direction.FORWARD
        }
        return buildDualMotorCommand(
            leftDir = leftDir,
            leftSpeed = speed,
            rightDir = rightDir,
            rightSpeed = speed
        )
    }

    fun buildSteeringCommand(steeringMode: String, speed: Int = 12): ByteArray {
        return when (steeringMode) {
            Steering.MOVE_FORWARD -> buildDriveForwardCommand(speed)
            Steering.MOVE_BACKWARD -> buildDriveBackwardCommand(speed)
            Steering.TURN_LEFT -> buildTurnLeftCommand(speed)
            Steering.TURN_RIGHT -> buildTurnRightCommand(speed)
            Steering.ROTATE_IN_PLACE -> buildRotateInPlaceCommand(speed)
            else -> buildStopAllCommand()
        }
    }

    fun buildSteeringCommand(mode: SteeringMode, speed: Int = 12): ByteArray {
        return buildSteeringCommand(mode.name, speed)
    }

    fun buildStopAllCommand(): ByteArray {
        return buildMotorCommand(MotorPort.STOP_ALL, Direction.STOP, 0)
    }

    fun buildLedCommand(index: Byte = 0x04, color: LedColor): ByteArray {
        return byteArrayOf(
            0x55.toByte(),
            0xAA.toByte(),
            0x04.toByte(),
            index,
            color.code,
            0x00.toByte(),
            0x00.toByte()
        )
    }

    fun isRobotJDevice(deviceName: String?): Boolean {
        if (deviceName.isNullOrBlank()) return false
        val trimmed = deviceName.trim().lowercase()
        return trimmed.startsWith(DEVICE_NAME_PREFIX) || trimmed.contains("apitor")
    }
}
