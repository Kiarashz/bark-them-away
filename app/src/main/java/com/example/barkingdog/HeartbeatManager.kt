package com.example.barkingdog

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Manages periodic 60-second heartbeat keep-alive timer for Robot J while in IDLE_MONITORING state.
 */
class HeartbeatManager(
    private val scope: CoroutineScope,
    private val dispatcher: CoroutineDispatcher? = null,
    private val intervalMs: Long = DEFAULT_INTERVAL_MS,
    private val bleManager: ApitorBleManager? = null,
    private val isBusyCheck: () -> Boolean = { false },
    private val onHeartbeatTrigger: (suspend () -> Unit)? = null
) {

    companion object {
        const val DEFAULT_INTERVAL_MS = 60_000L // 60 seconds
    }

    private var heartbeatJob: Job? = null

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private val totalIntervalSeconds: Int = (intervalMs / 1000L).toInt().coerceAtLeast(1)

    private val _remainingSeconds = MutableStateFlow(totalIntervalSeconds)
    val remainingSeconds: StateFlow<Int> = _remainingSeconds.asStateFlow()

    private val _heartbeatEvents = MutableSharedFlow<Unit>(replay = 0)
    val heartbeatEvents: SharedFlow<Unit> = _heartbeatEvents.asSharedFlow()

    private val _triggerCount = MutableStateFlow(0)
    val triggerCount: StateFlow<Int> = _triggerCount.asStateFlow()

    private val _skippedCount = MutableStateFlow(0)
    val skippedCount: StateFlow<Int> = _skippedCount.asStateFlow()

    /**
     * Starts or resumes the periodic heartbeat timer loop.
     */
    fun startHeartbeat() {
        if (_isRunning.value && heartbeatJob?.isActive == true) return

        _isRunning.value = true
        heartbeatJob?.cancel()

        val block: suspend CoroutineScope.() -> Unit = {
            while (isActive && _isRunning.value) {
                delay(1000L)
                if (!_isRunning.value) break

                val nextRemaining = _remainingSeconds.value - 1
                if (nextRemaining <= 0) {
                    _remainingSeconds.value = 0
                    if (isBusyCheck()) {
                        _skippedCount.value += 1
                    } else {
                        _triggerCount.value += 1
                        _heartbeatEvents.emit(Unit)
                        bleManager?.performHeartbeatPulse()
                        onHeartbeatTrigger?.invoke()
                    }
                    _remainingSeconds.value = totalIntervalSeconds
                } else {
                    _remainingSeconds.value = nextRemaining
                }
            }
        }

        heartbeatJob = if (dispatcher != null) {
            scope.launch(dispatcher, block = block)
        } else {
            scope.launch(block = block)
        }
    }

    /**
     * Pauses the heartbeat timer loop without resetting remaining seconds.
     */
    fun pauseHeartbeat() {
        _isRunning.value = false
        heartbeatJob?.cancel()
        heartbeatJob = null
    }

    /**
     * Resets the timer countdown back to full interval (60 seconds).
     * If currently running, restarts the countdown loop.
     */
    fun resetTimer() {
        _remainingSeconds.value = totalIntervalSeconds
        if (_isRunning.value) {
            startHeartbeat()
        }
    }

    /**
     * Stops the heartbeat timer, cancels the job, and resets countdown.
     */
    fun stopHeartbeat() {
        pauseHeartbeat()
        _remainingSeconds.value = totalIntervalSeconds
    }
}
