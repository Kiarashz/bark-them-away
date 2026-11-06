package com.example.robotjcontrolerfixedcamera_as.ble

import com.example.robotjcontrolerfixedcamera_as.domain.model.MotorCommand

/**
 * Formats differential motor commands into 5-byte Apitor Robot J binary frames:
 * [0xAB, 0xCD, leftInt8, rightInt8, xorChecksum]
 */
object BlePacketSerializer {
    const val HEADER_HIGH: Byte = 0xAB.toByte()
    const val HEADER_LOW: Byte = 0xCD.toByte()
    const val FRAME_LENGTH_BYTES: Int = 5

    fun serialize(command: MotorCommand): ByteArray =
        serialize(command.leftPwm, command.rightPwm)

    fun serialize(leftPwm: Int, rightPwm: Int): ByteArray {
        val clampedLeft = leftPwm.coerceIn(MotorCommand.MIN_PWM, MotorCommand.MAX_PWM).toByte()
        val clampedRight = rightPwm.coerceIn(MotorCommand.MIN_PWM, MotorCommand.MAX_PWM).toByte()
        val checksum = computeChecksum(HEADER_HIGH, HEADER_LOW, clampedLeft, clampedRight)
        return byteArrayOf(HEADER_HIGH, HEADER_LOW, clampedLeft, clampedRight, checksum)
    }

    fun computeChecksum(b0: Byte, b1: Byte, b2: Byte, b3: Byte): Byte {
        return (
            (b0.toInt() and 0xFF) xor
                (b1.toInt() and 0xFF) xor
                (b2.toInt() and 0xFF) xor
                (b3.toInt() and 0xFF)
            ).toByte()
    }

    fun isValidFrame(frame: ByteArray): Boolean {
        if (frame.size != FRAME_LENGTH_BYTES) return false
        if (frame[0] != HEADER_HIGH || frame[1] != HEADER_LOW) return false
        val expectedChecksum = computeChecksum(frame[0], frame[1], frame[2], frame[3])
        return frame[4] == expectedChecksum
    }
}
