package com.example.robotjcontrolerfixedcamera_as.ble

import com.example.robotjcontrolerfixedcamera_as.domain.model.MotorCommand
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BlePacketSerializerTest {

    @Test
    fun `full stop reference vector matches 0xAB 0xCD 0x00 0x00 0x66`() {
        val bytes = BlePacketSerializer.serialize(MotorCommand(0, 0))
        assertArrayEquals(
            byteArrayOf(0xAB.toByte(), 0xCD.toByte(), 0x00, 0x00, 0x66),
            bytes
        )
        assertTrue(BlePacketSerializer.isValidFrame(bytes))
    }

    @Test
    fun `forward cruise +70 +70 reference vector matches 0xAB 0xCD 0x46 0x46 0x66`() {
        val bytes = BlePacketSerializer.serialize(MotorCommand(70, 70))
        assertArrayEquals(
            byteArrayOf(0xAB.toByte(), 0xCD.toByte(), 0x46, 0x46, 0x66),
            bytes
        )
        assertTrue(BlePacketSerializer.isValidFrame(bytes))
    }

    @Test
    fun `pivot left -50 +50 reference vector matches 0xAB 0xCD 0xCE 0x32 0x9A`() {
        val bytes = BlePacketSerializer.serialize(MotorCommand(-50, 50))
        assertArrayEquals(
            byteArrayOf(0xAB.toByte(), 0xCD.toByte(), 0xCE.toByte(), 0x32, 0x9A.toByte()),
            bytes
        )
        assertTrue(BlePacketSerializer.isValidFrame(bytes))
    }

    @Test
    fun `out of range PWM inputs are clamped to -100 and +100`() {
        val cmd = MotorCommand(-250, 180)
        assertEquals(-100, cmd.leftPwm)
        assertEquals(100, cmd.rightPwm)

        val bytes = BlePacketSerializer.serialize(-250, 180)
        assertEquals((-100).toByte(), bytes[2])
        assertEquals(100.toByte(), bytes[3])
        assertTrue(BlePacketSerializer.isValidFrame(bytes))
    }

    @Test
    fun `corrupted header or checksum fails validation`() {
        val corruptedChecksum = byteArrayOf(0xAB.toByte(), 0xCD.toByte(), 0x00, 0x00, 0x00)
        assertFalse(BlePacketSerializer.isValidFrame(corruptedChecksum))

        val corruptedHeader = byteArrayOf(0x00, 0xCD.toByte(), 0x00, 0x00, 0x66)
        assertFalse(BlePacketSerializer.isValidFrame(corruptedHeader))
    }
}
