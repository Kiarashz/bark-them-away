package com.example.robotjcontrolerfixedcamera_as.ble

import com.example.robotjcontrolerfixedcamera_as.domain.model.LedColor
import com.example.robotjcontrolerfixedcamera_as.domain.model.MotorCommand
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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

    @Test
    fun `physical Apitor Robot J hardware frames match 0x55 0xAA 0x03 M1 M2 and STOP_ALL protocol`() {
        // 1. Full Stop [0, 0] -> single STOP_ALL (0x10) frame [0x55, 0xAA, 0x03, 0x10, 0x00, 0x00]
        val stopFrames = BlePacketSerializer.serializeApitorHardwareFrames(MotorCommand(0, 0))
        assertEquals(1, stopFrames.size)
        assertArrayEquals(
            byteArrayOf(0x55, 0xAA.toByte(), 0x03, 0x10, 0x00, 0x00),
            stopFrames[0]
        )

        // 2. Full Forward [+100, +100] -> M1 = 0x02 speed 12, M2 = 0x01 speed 12
        val forwardFrames = BlePacketSerializer.serializeApitorHardwareFrames(MotorCommand(100, 100))
        assertEquals(2, forwardFrames.size)
        assertArrayEquals(
            byteArrayOf(0x55, 0xAA.toByte(), 0x03, 0x06, 0x02, 0x0C),
            forwardFrames[0]
        )
        assertArrayEquals(
            byteArrayOf(0x55, 0xAA.toByte(), 0x03, 0x07, 0x01, 0x0C),
            forwardFrames[1]
        )

        // 3. Pivot Left [-50, +50] -> M1 backward (0x01) speed 6, M2 forward (0x01) speed 6
        val pivotLeftFrames = BlePacketSerializer.serializeApitorHardwareFrames(MotorCommand(-50, 50))
        assertEquals(2, pivotLeftFrames.size)
        assertArrayEquals(
            byteArrayOf(0x55, 0xAA.toByte(), 0x03, 0x06, 0x01, 0x06),
            pivotLeftFrames[0]
        )
        assertArrayEquals(
            byteArrayOf(0x55, 0xAA.toByte(), 0x03, 0x07, 0x01, 0x06),
            pivotLeftFrames[1]
        )
    }

    @Test
    fun `physical Apitor Robot J LED frames match 0x55 0xAA 0x04 0x04 color 0x00 0x00 reference vectors`() {
        val expectedVectors = mapOf(
            LedColor.OFF to byteArrayOf(0x55, 0xAA.toByte(), 0x04, 0x04, 0x00, 0x00, 0x00),
            LedColor.RED to byteArrayOf(0x55, 0xAA.toByte(), 0x04, 0x04, 0x01, 0x00, 0x00),
            LedColor.ORANGE to byteArrayOf(0x55, 0xAA.toByte(), 0x04, 0x04, 0x02, 0x00, 0x00),
            LedColor.YELLOW to byteArrayOf(0x55, 0xAA.toByte(), 0x04, 0x04, 0x03, 0x00, 0x00),
            LedColor.GREEN to byteArrayOf(0x55, 0xAA.toByte(), 0x04, 0x04, 0x04, 0x00, 0x00),
            LedColor.CYAN to byteArrayOf(0x55, 0xAA.toByte(), 0x04, 0x04, 0x05, 0x00, 0x00),
            LedColor.BLUE to byteArrayOf(0x55, 0xAA.toByte(), 0x04, 0x04, 0x06, 0x00, 0x00),
            LedColor.PURPLE to byteArrayOf(0x55, 0xAA.toByte(), 0x04, 0x04, 0x07, 0x00, 0x00),
            LedColor.WHITE to byteArrayOf(0x55, 0xAA.toByte(), 0x04, 0x04, 0x0A, 0x00, 0x00)
        )

        assertEquals(LedColor.entries.size, expectedVectors.size)
        expectedVectors.forEach { (color, expectedFrame) ->
            val actual = BlePacketSerializer.buildApitorLedFrame(color)
            assertEquals(BlePacketSerializer.APITOR_LED_FRAME_LENGTH_BYTES, actual.size)
            assertArrayEquals("Mismatch for $color", expectedFrame, actual)
            assertFalse("LED frame must never be treated as a 5-byte motor frame", BlePacketSerializer.isValidFrame(actual))
        }
    }

    @Test
    fun `pickNextRandomVisibleColor never selects OFF and never repeats consecutive colors`() {
        assertEquals(8, LedColor.VISIBLE_COLORS.size)
        assertFalse(LedColor.VISIBLE_COLORS.contains(LedColor.OFF))

        val seededRandom = Random(42L)
        var previous: LedColor? = null
        val seen = mutableSetOf<LedColor>()

        repeat(1_000) {
            val next = LedColor.pickNextRandomVisibleColor(previousColor = previous, random = seededRandom)
            assertNotEquals("Keep-alive must never pick OFF", LedColor.OFF, next)
            if (previous != null) {
                assertNotEquals("Consecutive keep-alive colors must not repeat", previous, next)
            }
            seen.add(next)
            previous = next
        }

        assertEquals(LedColor.VISIBLE_COLORS.toSet(), seen)
    }
}
