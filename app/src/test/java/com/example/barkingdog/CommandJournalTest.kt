package com.example.barkingdog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import kotlin.concurrent.thread

class CommandJournalTest {

    private lateinit var journal: CommandJournal

    @Before
    fun setUp() {
        journal = CommandJournal()
    }

    @Test
    fun testInitialJournalIsEmpty() {
        assertTrue(journal.isEmpty)
        assertEquals(0, journal.size)
        assertTrue(journal.getJournal().isEmpty())
        assertTrue(journal.getInvertedJournal().isEmpty())
    }

    @Test
    fun testRecordAndGetJournalInChronologicalOrder() {
        val entry1 = MotorCommandLog(
            leftMotorDir = ApitorProtocol.Direction.FORWARD,
            leftMotorSpeed = 12,
            rightMotorDir = ApitorProtocol.Direction.FORWARD,
            rightMotorSpeed = 12,
            durationMs = 1000L
        )
        val entry2 = MotorCommandLog(
            leftMotorDir = ApitorProtocol.Direction.STOP,
            leftMotorSpeed = 0,
            rightMotorDir = ApitorProtocol.Direction.FORWARD,
            rightMotorSpeed = 12,
            durationMs = 500L
        )

        journal.record(entry1)
        journal.record(entry2)

        assertEquals(2, journal.size)
        assertFalse(journal.isEmpty)

        val logs = journal.getJournal()
        assertEquals(2, logs.size)
        assertEquals(entry1, logs[0])
        assertEquals(entry2, logs[1])
    }

    @Test
    fun testMotorCommandLogInvert() {
        // Forward + Forward -> Inverted to Backward + Backward
        val forwardEntry = MotorCommandLog(
            leftMotorDir = ApitorProtocol.Direction.FORWARD,
            leftMotorSpeed = 10,
            rightMotorDir = ApitorProtocol.Direction.FORWARD,
            rightMotorSpeed = 10,
            durationMs = 800L
        )
        val invertedForward = forwardEntry.invert()

        assertEquals(ApitorProtocol.Direction.BACKWARD, invertedForward.leftMotorDir)
        assertEquals(10, invertedForward.leftMotorSpeed)
        assertEquals(ApitorProtocol.Direction.BACKWARD, invertedForward.rightMotorDir)
        assertEquals(10, invertedForward.rightMotorSpeed)
        assertEquals(800L, invertedForward.durationMs)

        // Turn Left (Left STOP, Right FORWARD) -> Inverted to Left STOP, Right BACKWARD
        val turnLeftEntry = MotorCommandLog(
            leftMotorDir = ApitorProtocol.Direction.STOP,
            leftMotorSpeed = 0,
            rightMotorDir = ApitorProtocol.Direction.FORWARD,
            rightMotorSpeed = 12,
            durationMs = 400L
        )
        val invertedTurnLeft = turnLeftEntry.invert()

        assertEquals(ApitorProtocol.Direction.STOP, invertedTurnLeft.leftMotorDir)
        assertEquals(0, invertedTurnLeft.leftMotorSpeed)
        assertEquals(ApitorProtocol.Direction.BACKWARD, invertedTurnLeft.rightMotorDir)
        assertEquals(12, invertedTurnLeft.rightMotorSpeed)
        assertEquals(400L, invertedTurnLeft.durationMs)
    }

    @Test
    fun testGetInvertedJournalLIFOOrder() {
        // Step 1: Forward 1000ms
        // Step 2: Turn Right 500ms
        // Step 3: Forward 2000ms
        journal.record(
            leftMotorDir = ApitorProtocol.Direction.FORWARD,
            leftMotorSpeed = 12,
            rightMotorDir = ApitorProtocol.Direction.FORWARD,
            rightMotorSpeed = 12,
            durationMs = 1000L
        )
        journal.record(
            leftMotorDir = ApitorProtocol.Direction.FORWARD,
            leftMotorSpeed = 12,
            rightMotorDir = ApitorProtocol.Direction.STOP,
            rightMotorSpeed = 0,
            durationMs = 500L
        )
        journal.record(
            leftMotorDir = ApitorProtocol.Direction.FORWARD,
            leftMotorSpeed = 12,
            rightMotorDir = ApitorProtocol.Direction.FORWARD,
            rightMotorSpeed = 12,
            durationMs = 2000L
        )

        val invertedLogs = journal.getInvertedJournal()

        assertEquals(3, invertedLogs.size)

        // Inverted Step 1 (was Step 3): Backward 2000ms
        assertEquals(ApitorProtocol.Direction.BACKWARD, invertedLogs[0].leftMotorDir)
        assertEquals(ApitorProtocol.Direction.BACKWARD, invertedLogs[0].rightMotorDir)
        assertEquals(2000L, invertedLogs[0].durationMs)

        // Inverted Step 2 (was Step 2): Inverted Turn Right (Left BACKWARD, Right STOP) 500ms
        assertEquals(ApitorProtocol.Direction.BACKWARD, invertedLogs[1].leftMotorDir)
        assertEquals(ApitorProtocol.Direction.STOP, invertedLogs[1].rightMotorDir)
        assertEquals(500L, invertedLogs[1].durationMs)

        // Inverted Step 3 (was Step 1): Backward 1000ms
        assertEquals(ApitorProtocol.Direction.BACKWARD, invertedLogs[2].leftMotorDir)
        assertEquals(ApitorProtocol.Direction.BACKWARD, invertedLogs[2].rightMotorDir)
        assertEquals(1000L, invertedLogs[2].durationMs)
    }

    @Test
    fun testClearJournal() {
        journal.record(
            leftMotorDir = ApitorProtocol.Direction.FORWARD,
            leftMotorSpeed = 12,
            rightMotorDir = ApitorProtocol.Direction.FORWARD,
            rightMotorSpeed = 12,
            durationMs = 1000L
        )
        assertEquals(1, journal.size)

        journal.clear()

        assertTrue(journal.isEmpty)
        assertEquals(0, journal.size)
        assertTrue(journal.getJournal().isEmpty())
    }

    @Test
    fun testThreadSafeConcurrentRecording() {
        val threads = List(10) { threadId ->
            thread {
                repeat(50) { step ->
                    journal.record(
                        leftMotorDir = ApitorProtocol.Direction.FORWARD,
                        leftMotorSpeed = 10,
                        rightMotorDir = ApitorProtocol.Direction.FORWARD,
                        rightMotorSpeed = 10,
                        durationMs = 200L,
                        timestamp = (threadId * 100 + step).toLong()
                    )
                }
            }
        }

        threads.forEach { it.join() }

        assertEquals(500, journal.size)
    }
}
