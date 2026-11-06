package com.example.robotjcontrolerfixedcamera_as.domain.model

/**
 * Differential drive actuation command dispatched to the BLE subsystem.
 * Left and right PWM effort values are automatically clamped to [-100, +100].
 */
class MotorCommand(
    leftPwm: Int,
    rightPwm: Int,
    val timestampMs: Long = 0L
) {
    val leftPwm: Int = leftPwm.coerceIn(MIN_PWM, MAX_PWM)
    val rightPwm: Int = rightPwm.coerceIn(MIN_PWM, MAX_PWM)

    /**
     * Serializes the command into the 5-byte Apitor Robot J BLE payload:
     * [0xAB, 0xCD, leftInt8, rightInt8, xorChecksum]
     */
    fun toPacketBytes(): ByteArray {
        val b0 = HEADER_HIGH
        val b1 = HEADER_LOW
        val b2 = this.leftPwm.toByte()
        val b3 = this.rightPwm.toByte()
        val checksumByte = (
            (b0.toInt() and 0xFF) xor
                (b1.toInt() and 0xFF) xor
                (b2.toInt() and 0xFF) xor
                (b3.toInt() and 0xFF)
            ).toByte()
        return byteArrayOf(b0, b1, b2, b3, checksumByte)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is MotorCommand) return false
        return leftPwm == other.leftPwm &&
            rightPwm == other.rightPwm &&
            timestampMs == other.timestampMs
    }

    override fun hashCode(): Int {
        var result = leftPwm
        result = 31 * result + rightPwm
        result = 31 * result + timestampMs.hashCode()
        return result
    }

    override fun toString(): String =
        "MotorCommand(leftPwm=$leftPwm, rightPwm=$rightPwm, timestampMs=$timestampMs)"

    companion object {
        const val MIN_PWM = -100
        const val MAX_PWM = 100
        const val HEADER_HIGH: Byte = 0xAB.toByte()
        const val HEADER_LOW: Byte = 0xCD.toByte()

        fun stop(timestampMs: Long = 0L): MotorCommand = MotorCommand(0, 0, timestampMs)
    }
}
