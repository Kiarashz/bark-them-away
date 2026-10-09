package com.example.barkingdog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class InversionLogicTest {

    private lateinit var journal: CommandJournal

    @Before
    fun setUp() {
        journal = CommandJournal()
    }

    @Test
    fun testSingleLogDirectionInversion() {
        val forwardLog = MotorCommandLog(
            leftMotorDir = ApitorProtocol.Direction.FORWARD,
            leftMotorSpeed = 12,
            rightMotorDir = ApitorProtocol.Direction.FORWARD,
            rightMotorSpeed = 12,
            durationMs = 1000L
        )

        val invertedLog = forwardLog.invert()

        assertEquals(ApitorProtocol.Direction.BACKWARD, invertedLog.leftMotorDir)
        assertEquals(12, invertedLog.leftMotorSpeed)
        assertEquals(ApitorProtocol.Direction.BACKWARD, invertedLog.rightMotorDir)
        assertEquals(12, invertedLog.rightMotorSpeed)
        assertEquals(1000L, invertedLog.durationMs)
    }

    @Test
    fun testInversionGeneratorOnEmptyJournal() {
        val invertedSequence = InversionGenerator.generateInvertedSequence(journal)
        assertTrue(invertedSequence.isEmpty())
    }

    @Test
    fun testInversionGeneratorLIFOAndDirectionInversion() {
        // Step 1: Drive Forward 1000ms
        val step1 = MotorCommandLog(
            leftMotorDir = ApitorProtocol.Direction.FORWARD,
            leftMotorSpeed = 12,
            rightMotorDir = ApitorProtocol.Direction.FORWARD,
            rightMotorSpeed = 12,
            durationMs = 1000L
        )
        // Step 2: Turn Left 500ms (Left STOP, Right FORWARD)
        val step2 = MotorCommandLog(
            leftMotorDir = ApitorProtocol.Direction.STOP,
            leftMotorSpeed = 0,
            rightMotorDir = ApitorProtocol.Direction.FORWARD,
            rightMotorSpeed = 12,
            durationMs = 500L
        )
        // Step 3: Drive Forward 2000ms
        val step3 = MotorCommandLog(
            leftMotorDir = ApitorProtocol.Direction.FORWARD,
            leftMotorSpeed = 10,
            rightMotorDir = ApitorProtocol.Direction.FORWARD,
            rightMotorSpeed = 10,
            durationMs = 2000L
        )

        journal.record(step1)
        journal.record(step2)
        journal.record(step3)

        val invertedSequence = InversionGenerator.generateInvertedSequence(journal)

        assertEquals(3, invertedSequence.size)

        // Inverted Step 0 (was Step 3): Backward 2000ms
        assertEquals(ApitorProtocol.Direction.BACKWARD, invertedSequence[0].leftMotorDir)
        assertEquals(10, invertedSequence[0].leftMotorSpeed)
        assertEquals(ApitorProtocol.Direction.BACKWARD, invertedSequence[0].rightMotorDir)
        assertEquals(10, invertedSequence[0].rightMotorSpeed)
        assertEquals(2000L, invertedSequence[0].durationMs)

        // Inverted Step 1 (was Step 2): Left STOP, Right BACKWARD 500ms
        assertEquals(ApitorProtocol.Direction.STOP, invertedSequence[1].leftMotorDir)
        assertEquals(0, invertedSequence[1].leftMotorSpeed)
        assertEquals(ApitorProtocol.Direction.BACKWARD, invertedSequence[1].rightMotorDir)
        assertEquals(12, invertedSequence[1].rightMotorSpeed)
        assertEquals(500L, invertedSequence[1].durationMs)

        // Inverted Step 2 (was Step 1): Backward 1000ms
        assertEquals(ApitorProtocol.Direction.BACKWARD, invertedSequence[2].leftMotorDir)
        assertEquals(12, invertedSequence[2].leftMotorSpeed)
        assertEquals(ApitorProtocol.Direction.BACKWARD, invertedSequence[2].rightMotorDir)
        assertEquals(12, invertedSequence[2].rightMotorSpeed)
        assertEquals(1000L, invertedSequence[2].durationMs)
    }
}
