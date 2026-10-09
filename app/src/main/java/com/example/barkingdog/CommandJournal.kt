package com.example.barkingdog

/**
 * Data class representing a single recorded motor command frame and its duration.
 */
data class MotorCommandLog(
    val leftMotorDir: Byte,
    val leftMotorSpeed: Int,
    val rightMotorDir: Byte,
    val rightMotorSpeed: Int,
    val durationMs: Long,
    val timestamp: Long = System.currentTimeMillis()
) {
    /**
     * Creates an inverted MotorCommandLog entry with swapped directions:
     * FORWARD (0x01) -> BACKWARD (0x02)
     * BACKWARD (0x02) -> FORWARD (0x01)
     * STOP (0x00) -> STOP (0x00)
     */
    fun invert(): MotorCommandLog {
        val invertedLeftDir = when (leftMotorDir) {
            ApitorProtocol.Direction.FORWARD -> ApitorProtocol.Direction.BACKWARD
            ApitorProtocol.Direction.BACKWARD -> ApitorProtocol.Direction.FORWARD
            else -> leftMotorDir
        }
        val invertedRightDir = when (rightMotorDir) {
            ApitorProtocol.Direction.FORWARD -> ApitorProtocol.Direction.BACKWARD
            ApitorProtocol.Direction.BACKWARD -> ApitorProtocol.Direction.FORWARD
            else -> rightMotorDir
        }
        return copy(
            leftMotorDir = invertedLeftDir,
            rightMotorDir = invertedRightDir
        )
    }
}

/**
 * Thread-safe journal manager storing sequential movement logs for active tracking and LIFO return playback.
 */
class CommandJournal {
    private val journalLock = Any()
    private val _logs = mutableListOf<MotorCommandLog>()

    /**
     * Records a new movement entry thread-safely.
     */
    fun record(entry: MotorCommandLog) {
        synchronized(journalLock) {
            _logs.add(entry)
        }
    }

    /**
     * Records a new movement entry thread-safely with parameters.
     */
    fun record(
        leftMotorDir: Byte,
        leftMotorSpeed: Int,
        rightMotorDir: Byte,
        rightMotorSpeed: Int,
        durationMs: Long,
        timestamp: Long = System.currentTimeMillis()
    ) {
        record(
            MotorCommandLog(
                leftMotorDir = leftMotorDir,
                leftMotorSpeed = leftMotorSpeed,
                rightMotorDir = rightMotorDir,
                rightMotorSpeed = rightMotorSpeed,
                durationMs = durationMs,
                timestamp = timestamp
            )
        )
    }

    /**
     * Returns a copy of all recorded entries in chronological order.
     */
    fun getJournal(): List<MotorCommandLog> {
        synchronized(journalLock) {
            return _logs.toList()
        }
    }

    /**
     * Returns LIFO inverted sequence for Return-to-Origin execution.
     * Entries are reversed in order and each entry is inverted (Forward <-> Backward).
     */
    fun getInvertedJournal(): List<MotorCommandLog> {
        synchronized(journalLock) {
            return _logs.asReversed().map { it.invert() }
        }
    }

    /**
     * Clears all recorded entries.
     */
    fun clear() {
        synchronized(journalLock) {
            _logs.clear()
        }
    }

    /**
     * Returns current journal size.
     */
    val size: Int
        get() = synchronized(journalLock) { _logs.size }

    /**
     * Returns whether the journal is empty.
     */
    val isEmpty: Boolean
        get() = synchronized(journalLock) { _logs.isEmpty() }
}
