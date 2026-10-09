package com.example.barkingdog

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

enum class ReturnState {
    IDLE,
    RETURNING,
    COMPLETED
}

/**
 * Generator producing the exact LIFO inverted sequence of movement logs.
 */
object InversionGenerator {
    /**
     * Inverts a list of MotorCommandLog entries by reversing order (LIFO) and inverting motor directions.
     */
    fun generateInvertedSequence(logs: List<MotorCommandLog>): List<MotorCommandLog> {
        return logs.asReversed().map { it.invert() }
    }

    /**
     * Inverts recorded logs from a CommandJournal.
     */
    fun generateInvertedSequence(journal: CommandJournal): List<MotorCommandLog> {
        return generateInvertedSequence(journal.getJournal())
    }
}

/**
 * Sequential playback engine that executes the inverted command log entries on Robot J back to origin.
 */
class ReturnToOriginEngine(
    private val scope: CoroutineScope,
    private val bleManager: ApitorBleManager? = null,
    private val journal: CommandJournal = CommandJournal(),
    private val dispatcher: CoroutineDispatcher? = null,
    private val onReturnFinished: (suspend () -> Unit)? = null
) {

    private var returnJob: Job? = null

    private val _state = MutableStateFlow(ReturnState.IDLE)
    val state: StateFlow<ReturnState> = _state.asStateFlow()

    private val _currentStepIndex = MutableStateFlow(0)
    val currentStepIndex: StateFlow<Int> = _currentStepIndex.asStateFlow()

    private val _totalSteps = MutableStateFlow(0)
    val totalSteps: StateFlow<Int> = _totalSteps.asStateFlow()

    private val _remainingReturnMs = MutableStateFlow(0L)
    val remainingReturnMs: StateFlow<Long> = _remainingReturnMs.asStateFlow()

    /**
     * Starts execution of the reverse return-to-origin sequence.
     */
    fun startReturnSequence() {
        if (_state.value == ReturnState.RETURNING && returnJob?.isActive == true) return

        val invertedSequence = journal.getInvertedJournal()
        if (invertedSequence.isEmpty()) {
            _state.value = ReturnState.COMPLETED
            scope.launch { onReturnFinished?.invoke() }
            return
        }

        _state.value = ReturnState.RETURNING
        _totalSteps.value = invertedSequence.size
        _currentStepIndex.value = 0
        _remainingReturnMs.value = invertedSequence.sumOf { it.durationMs }

        // Set GREEN LED on Robot J
        bleManager?.sendCommand(ApitorProtocol.buildLedCommand(color = ApitorProtocol.LedColor.GREEN))

        returnJob?.cancel()

        val block: suspend CoroutineScope.() -> Unit = {
            for ((index, log) in invertedSequence.withIndex()) {
                if (!isActive || _state.value != ReturnState.RETURNING) break

                _currentStepIndex.value = index + 1

                // Dispatch inverted motor command to Robot J
                bleManager?.sendCommand(
                    ApitorProtocol.buildDualMotorCommand(
                        leftDir = log.leftMotorDir,
                        leftSpeed = log.leftMotorSpeed,
                        rightDir = log.rightMotorDir,
                        rightSpeed = log.rightMotorSpeed
                    )
                )

                delay(log.durationMs)
                _remainingReturnMs.value = (_remainingReturnMs.value - log.durationMs).coerceAtLeast(0L)
            }

            // Return sequence finished -> Halt motors, turn off LEDs, clear journal
            bleManager?.stopMovementAndLights()
            journal.clear()
            _state.value = ReturnState.COMPLETED
            onReturnFinished?.invoke()
        }

        returnJob = if (dispatcher != null) {
            scope.launch(dispatcher, block = block)
        } else {
            scope.launch(block = block)
        }
    }

    /**
     * Cancels active return playback immediately.
     */
    fun cancelReturn() {
        returnJob?.cancel()
        returnJob = null
        bleManager?.stopMovementAndLights()
        _state.value = ReturnState.IDLE
        _currentStepIndex.value = 0
        _totalSteps.value = 0
        _remainingReturnMs.value = 0L
    }
}
