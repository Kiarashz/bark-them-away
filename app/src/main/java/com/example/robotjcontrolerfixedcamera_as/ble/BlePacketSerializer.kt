package com.example.robotjcontrolerfixedcamera_as.ble

import com.example.robotjcontrolerfixedcamera_as.domain.model.LedColor
import com.example.robotjcontrolerfixedcamera_as.domain.model.MotorCommand
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Formats differential motor commands and LED keep-alive commands into:
 * 1. The 5-byte specification reference motor frame (`[0xAB, 0xCD, leftInt8, rightInt8, xorChecksum]`),
 * 2. The physical Apitor Robot J hardware motor frames (`[0x55, 0xAA, 0x03, motorPort, direction, speed(0..12)]`)
 *    for left (`M1 = 0x06`) and right (`M2 = 0x07`, inverted physical mount) drive wheels, and
 * 3. The physical Apitor Robot J hardware LED frame (`[0x55, 0xAA, 0x04, ledIndex, colorCode, 0x00, 0x00]`).
 */
object BlePacketSerializer {
    const val HEADER_HIGH: Byte = 0xAB.toByte()
    const val HEADER_LOW: Byte = 0xCD.toByte()
    const val FRAME_LENGTH_BYTES: Int = 5

    // Physical Apitor Robot J BLE protocol constants
    const val APITOR_MAGIC_0: Byte = 0x55.toByte()
    const val APITOR_MAGIC_1: Byte = 0xAA.toByte()
    const val APITOR_CMD_MOTOR: Byte = 0x03.toByte()
    const val APITOR_CMD_LED: Byte = 0x04.toByte()
    const val APITOR_LED_INDEX_ALL: Byte = 0x04.toByte()
    const val APITOR_LED_FRAME_LENGTH_BYTES: Int = 7
    const val APITOR_PORT_M1: Byte = 0x06.toByte()
    const val APITOR_PORT_M2: Byte = 0x07.toByte()
    const val APITOR_PORT_STOP_ALL: Byte = 0x10.toByte()
    const val APITOR_DIR_STOP: Byte = 0x00.toByte()
    // Physical Apitor Robot J forward travel (toward the red heading arrow) corresponds to
    // M1 = 0x02 and M2 = 0x01; reverse travel corresponds to M1 = 0x01 and M2 = 0x02.
    const val APITOR_DIR_M1_FORWARD: Byte = 0x02.toByte()
    const val APITOR_DIR_M1_BACKWARD: Byte = 0x01.toByte()
    const val APITOR_DIR_M2_FORWARD: Byte = 0x01.toByte()
    const val APITOR_DIR_M2_BACKWARD: Byte = 0x02.toByte()
    const val APITOR_MAX_SPEED_STEP: Int = 12

    fun serialize(command: MotorCommand): ByteArray =
        serialize(command.leftPwm, command.rightPwm)

    fun serialize(leftPwm: Int, rightPwm: Int): ByteArray {
        val clampedLeft = leftPwm.coerceIn(MotorCommand.MIN_PWM, MotorCommand.MAX_PWM).toByte()
        val clampedRight = rightPwm.coerceIn(MotorCommand.MIN_PWM, MotorCommand.MAX_PWM).toByte()
        val checksum = computeChecksum(HEADER_HIGH, HEADER_LOW, clampedLeft, clampedRight)
        return byteArrayOf(HEADER_HIGH, HEADER_LOW, clampedLeft, clampedRight, checksum)
    }

    /**
     * Converts a signed PWM percentage `[-100, +100]` into the physical Apitor Robot J speed step `0..12`.
     * Any non-zero PWM maps to at least step `1` so low-speed PID approach commands still actuate the motors.
     */
    fun pwmToApitorSpeedStep(pwm: Int): Int {
        val absPwm = abs(pwm.coerceIn(MotorCommand.MIN_PWM, MotorCommand.MAX_PWM))
        if (absPwm == 0) return 0
        return ((absPwm * APITOR_MAX_SPEED_STEP) / 100.0).roundToInt().coerceIn(1, APITOR_MAX_SPEED_STEP)
    }

    /**
     * Builds a single 6-byte physical Apitor Robot J motor port frame:
     * `[0x55, 0xAA, 0x03, motorPort, direction, speedStep]`
     */
    fun buildApitorMotorPortFrame(
        motorPort: Byte,
        direction: Byte,
        speedStep: Int
    ): ByteArray {
        val cappedSpeed = speedStep.coerceIn(0, APITOR_MAX_SPEED_STEP).toByte()
        return byteArrayOf(
            APITOR_MAGIC_0,
            APITOR_MAGIC_1,
            APITOR_CMD_MOTOR,
            motorPort,
            direction,
            cappedSpeed
        )
    }

    /**
     * Builds the physical Apitor Robot J `STOP_ALL` frame (`[0x55, 0xAA, 0x03, 0x10, 0x00, 0x00]`).
     */
    fun buildApitorStopAllFrame(): ByteArray =
        buildApitorMotorPortFrame(APITOR_PORT_STOP_ALL, APITOR_DIR_STOP, 0)

    /**
     * Builds the 7-byte physical Apitor Robot J LED frame:
     * `[0x55, 0xAA, 0x04, ledIndex, color.protocolCode, 0x00, 0x00]`.
     */
    fun buildApitorLedFrame(
        color: LedColor,
        ledIndex: Byte = APITOR_LED_INDEX_ALL
    ): ByteArray = byteArrayOf(
        APITOR_MAGIC_0,
        APITOR_MAGIC_1,
        APITOR_CMD_LED,
        ledIndex,
        color.protocolCode,
        0x00,
        0x00
    )

    /**
     * Serializes a differential [MotorCommand] into the physical Apitor Robot J BLE GATT frames.
     *
     * Note on physical motor mounting:
     * - Left motor (`M1 = 0x06`): forward travel uses `APITOR_DIR_M1_FORWARD (0x02)`, backward uses `0x01`.
     * - Right motor (`M2 = 0x07`): mirrored physical orientation means forward robot travel uses
     *   `APITOR_DIR_M2_FORWARD (0x01)` and backward robot travel uses `APITOR_DIR_M2_BACKWARD (0x02)`.
     */
    fun serializeApitorHardwareFrames(command: MotorCommand): List<ByteArray> {
        val leftPwm = command.leftPwm.coerceIn(MotorCommand.MIN_PWM, MotorCommand.MAX_PWM)
        val rightPwm = command.rightPwm.coerceIn(MotorCommand.MIN_PWM, MotorCommand.MAX_PWM)

        if (leftPwm == 0 && rightPwm == 0) {
            return listOf(buildApitorStopAllFrame())
        }

        val leftSpeed = pwmToApitorSpeedStep(leftPwm)
        val leftDirection = when {
            leftPwm > 0 -> APITOR_DIR_M1_FORWARD
            leftPwm < 0 -> APITOR_DIR_M1_BACKWARD
            else -> APITOR_DIR_STOP
        }

        val rightSpeed = pwmToApitorSpeedStep(rightPwm)
        // Right wheel motor M2 is physically mounted opposite to M1 on Apitor Robot J
        val rightDirection = when {
            rightPwm > 0 -> APITOR_DIR_M2_FORWARD
            rightPwm < 0 -> APITOR_DIR_M2_BACKWARD
            else -> APITOR_DIR_STOP
        }

        return listOf(
            buildApitorMotorPortFrame(APITOR_PORT_M1, leftDirection, leftSpeed),
            buildApitorMotorPortFrame(APITOR_PORT_M2, rightDirection, rightSpeed)
        )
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
