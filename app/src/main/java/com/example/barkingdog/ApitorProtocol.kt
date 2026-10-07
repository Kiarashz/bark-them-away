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
        const val M1: Byte = 0x06
        const val M2: Byte = 0x07
        const val M3: Byte = 0x08
        const val ALL: Byte = 0x09
        const val STOP_ALL: Byte = 0x10
    }

    object Direction {
        const val STOP: Byte = 0x00
        const val FORWARD: Byte = 0x01
        const val BACKWARD: Byte = 0x02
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
