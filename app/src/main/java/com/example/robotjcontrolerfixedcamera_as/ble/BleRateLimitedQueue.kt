package com.example.robotjcontrolerfixedcamera_as.ble

import com.example.robotjcontrolerfixedcamera_as.domain.model.LedColor
import com.example.robotjcontrolerfixedcamera_as.domain.model.MotorCommand
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Prioritized single-writer BLE command queue running on the dedicated BLE transport scope:
 * 1. Highest priority: immediate 3x `[0, 0]` Emergency Stop burst (drains pending motor & LED slots).
 * 2. Second priority: conflated 20 Hz (50 ms min interval) differential [MotorCommand] slot.
 * 3. Third priority: isolated conflated [LedColor] slot for periodic keep-alive LED heartbeats.
 *
 * All [packetSender] invocations are serialized through [writeMutex] so Android's single-in-flight
 * GATT write constraint is never violated.
 */
class BleRateLimitedQueue(
    private val scope: CoroutineScope,
    private val minIntervalMs: Long = DEFAULT_MIN_INTERVAL_MS,
    private val emergencyBurstCount: Int = DEFAULT_EMERGENCY_BURST_COUNT,
    private val emergencyBurstSpacingMs: Long = DEFAULT_EMERGENCY_BURST_SPACING_MS,
    private val packetSender: suspend (ByteArray) -> Boolean
) {
    private val commandChannel = Channel<MotorCommand>(Channel.CONFLATED)
    private val ledChannel = Channel<LedColor>(Channel.CONFLATED)
    private val writeMutex = Mutex()
    private val activeEmergencyBursts = AtomicInteger(0)
    private var consumerJob: Job? = null

    fun start() {
        if (consumerJob?.isActive == true) return
        consumerJob = scope.launch {
            while (isActive) {
                val dispatchedMotor = select<Boolean> {
                    commandChannel.onReceive { command ->
                        if (activeEmergencyBursts.get() == 0) {
                            val payload = BlePacketSerializer.serialize(command)
                            writeMutex.withLock {
                                packetSender(payload)
                            }
                        }
                        true
                    }
                    ledChannel.onReceive { color ->
                        if (activeEmergencyBursts.get() == 0) {
                            val ledPayload = BlePacketSerializer.buildApitorLedFrame(color)
                            writeMutex.withLock {
                                packetSender(ledPayload)
                            }
                        }
                        false
                    }
                }

                // If a motor command just ran and a once-per-minute LED keep-alive is also waiting,
                // piggyback it right away (unless Emergency Stop is active) so continuous 20 Hz
                // navigation never starves the LED keep-alive while keeping motor commands first.
                if (dispatchedMotor && activeEmergencyBursts.get() == 0) {
                    val pendingLed = ledChannel.tryReceive().getOrNull()
                    if (pendingLed != null) {
                        val ledPayload = BlePacketSerializer.buildApitorLedFrame(pendingLed)
                        writeMutex.withLock {
                            packetSender(ledPayload)
                        }
                    }
                }

                delay(minIntervalMs)
            }
        }
    }

    fun enqueue(command: MotorCommand) {
        commandChannel.trySend(command)
    }

    fun enqueueLedColor(color: LedColor) {
        ledChannel.trySend(color)
    }

    fun triggerEmergencyStopBurst() {
        // Immediately drain any stale pending motor or LED commands before dispatching E-Stop
        commandChannel.tryReceive()
        ledChannel.tryReceive()
        activeEmergencyBursts.incrementAndGet()
        scope.launch {
            try {
                val stopPayload = BlePacketSerializer.serialize(MotorCommand.stop())
                repeat(emergencyBurstCount) { index ->
                    writeMutex.withLock {
                        packetSender(stopPayload)
                    }
                    if (index < emergencyBurstCount - 1 && emergencyBurstSpacingMs > 0L) {
                        delay(emergencyBurstSpacingMs)
                    }
                }
            } finally {
                activeEmergencyBursts.decrementAndGet()
            }
        }
    }

    fun stop() {
        commandChannel.tryReceive()
        ledChannel.tryReceive()
        consumerJob?.cancel()
        consumerJob = null
    }

    companion object {
        const val DEFAULT_MIN_INTERVAL_MS = 50L
        const val DEFAULT_EMERGENCY_BURST_COUNT = 3
        const val DEFAULT_EMERGENCY_BURST_SPACING_MS = 15L
    }
}
