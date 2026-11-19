package com.example.robotjcontrolerfixedcamera_as.ble

import com.example.robotjcontrolerfixedcamera_as.domain.model.LedColor
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Hardware-decoupled periodic keep-alive scheduler that dispatches a random visible [LedColor]
 * every [intervalMs] (default 60 seconds) while active to prevent the Apitor Robot J from
 * auto-powering off during idle periods.
 */
class BleKeepAliveScheduler(
    private val scope: CoroutineScope,
    private val intervalMs: Long = DEFAULT_INTERVAL_MS,
    private val random: Random = Random.Default,
    private val onKeepAliveTick: (LedColor) -> Unit
) {
    init {
        require(intervalMs > 0L) { "Keep-alive interval must be > 0 ms, was $intervalMs" }
    }

    private val lock = Any()
    private var keepAliveJob: Job? = null

    @Volatile
    var lastColor: LedColor? = null
        private set

    val isRunning: Boolean
        get() = synchronized(lock) { keepAliveJob?.isActive == true }

    /**
     * Starts a single periodic keep-alive loop if not already running.
     * Idempotent when called while active so reconnects never accumulate duplicate timers.
     */
    fun start() {
        synchronized(lock) {
            if (keepAliveJob?.isActive == true) return
            keepAliveJob = scope.launch {
                while (isActive) {
                    delay(intervalMs)
                    val nextColor = LedColor.pickNextRandomVisibleColor(
                        previousColor = lastColor,
                        random = random
                    )
                    lastColor = nextColor
                    try {
                        onKeepAliveTick(nextColor)
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Throwable) {
                        // Transient dispatch failure must not terminate future keep-alive ticks
                    }
                }
            }
        }
    }

    /**
     * Immediately cancels the periodic keep-alive loop and clears tracked color state.
     */
    fun stop() {
        synchronized(lock) {
            keepAliveJob?.cancel()
            keepAliveJob = null
            lastColor = null
        }
    }

    companion object {
        const val DEFAULT_INTERVAL_MS: Long = 60_000L
    }
}
