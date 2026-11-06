package com.example.robotjcontrolerfixedcamera_as.ble

import com.example.robotjcontrolerfixedcamera_as.domain.model.MotorCommand
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Conflated single-element overwrite queue that enforces a minimum 50 ms (20 Hz max) interval
 * between normal BLE writes while supporting immediate 3x [0, 0] Emergency Stop bursts.
 */
class BleRateLimitedQueue(
    private val scope: CoroutineScope,
    private val minIntervalMs: Long = DEFAULT_MIN_INTERVAL_MS,
    private val emergencyBurstCount: Int = DEFAULT_EMERGENCY_BURST_COUNT,
    private val emergencyBurstSpacingMs: Long = DEFAULT_EMERGENCY_BURST_SPACING_MS,
    private val packetSender: suspend (ByteArray) -> Boolean
) {
    private val commandChannel = Channel<MotorCommand>(Channel.CONFLATED)
    private var consumerJob: Job? = null

    fun start() {
        if (consumerJob?.isActive == true) return
        consumerJob = scope.launch {
            for (command in commandChannel) {
                if (!isActive) break
                val payload = BlePacketSerializer.serialize(command)
                packetSender(payload)
                delay(minIntervalMs)
            }
        }
    }

    fun enqueue(command: MotorCommand) {
        commandChannel.trySend(command)
    }

    fun triggerEmergencyStopBurst() {
        // Drain any stale pending command in the conflated slot
        commandChannel.tryReceive()
        scope.launch {
            val stopPayload = BlePacketSerializer.serialize(MotorCommand.stop())
            repeat(emergencyBurstCount) { index ->
                packetSender(stopPayload)
                if (index < emergencyBurstCount - 1 && emergencyBurstSpacingMs > 0L) {
                    delay(emergencyBurstSpacingMs)
                }
            }
        }
    }

    fun stop() {
        commandChannel.tryReceive()
        consumerJob?.cancel()
        consumerJob = null
    }

    companion object {
        const val DEFAULT_MIN_INTERVAL_MS = 50L
        const val DEFAULT_EMERGENCY_BURST_COUNT = 3
        const val DEFAULT_EMERGENCY_BURST_SPACING_MS = 15L
    }
}
