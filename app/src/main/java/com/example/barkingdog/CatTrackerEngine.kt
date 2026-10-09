package com.example.barkingdog

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

enum class TrackerState {
    IDLE,
    TRACKING,
    COMPLETED
}

/**
 * Controller managing the 5.0-second active cat tracking window, steering adjustments based on spatial zone,
 * and movement journaling into CommandJournal.
 */
class CatTrackerEngine(
    private val scope: CoroutineScope,
    private val bleManager: ApitorBleManager? = null,
    private val journal: CommandJournal = CommandJournal(),
    private val trackingDurationMs: Long = DEFAULT_TRACKING_DURATION_MS,
    private val controlIntervalMs: Long = DEFAULT_CONTROL_INTERVAL_MS,
    private val dispatcher: CoroutineDispatcher? = null,
    private val onTrackingFinished: (suspend () -> Unit)? = null
) {

    companion object {
        const val DEFAULT_TRACKING_DURATION_MS = 5_000L // 5.0 seconds
        const val DEFAULT_CONTROL_INTERVAL_MS = 250L    // 250 ms
        const val DEFAULT_SPEED = 12
    }

    private var trackingJob: Job? = null

    private val _state = MutableStateFlow(TrackerState.IDLE)
    val state: StateFlow<TrackerState> = _state.asStateFlow()

    private val _remainingTrackingMs = MutableStateFlow(trackingDurationMs)
    val remainingTrackingMs: StateFlow<Long> = _remainingTrackingMs.asStateFlow()

    private val _currentZone = MutableStateFlow(SpatialZone.CENTER)
    val currentZone: StateFlow<SpatialZone> = _currentZone.asStateFlow()

    private val _currentSteeringMode = MutableStateFlow<ApitorProtocol.SteeringMode>(ApitorProtocol.SteeringMode.MOVE_FORWARD)
    val currentSteeringMode: StateFlow<ApitorProtocol.SteeringMode> = _currentSteeringMode.asStateFlow()

    /**
     * Updates detected cat state and spatial zone.
     */
    fun updateDetectedCat(cat: DetectedCat?) {
        if (cat != null) {
            _currentZone.value = cat.zone
        }
    }

    /**
     * Triggers the 5.0-second active cat tracking process.
     */
    fun startTracking(initialCat: DetectedCat? = null) {
        if (_state.value == TrackerState.TRACKING && trackingJob?.isActive == true) return

        initialCat?.let { updateDetectedCat(it) }

        _state.value = TrackerState.TRACKING
        _remainingTrackingMs.value = trackingDurationMs

        // Set RED LED on Robot J
        bleManager?.sendCommand(ApitorProtocol.buildLedCommand(color = ApitorProtocol.LedColor.RED))

        trackingJob?.cancel()

        val block: suspend CoroutineScope.() -> Unit = {
            var elapsedMs = 0L

            while (isActive && elapsedMs < trackingDurationMs && _state.value == TrackerState.TRACKING) {
                val zone = _currentZone.value
                val (steeringMode, leftDir, leftSpeed, rightDir, rightSpeed) = mapZoneToSteering(zone, DEFAULT_SPEED)

                _currentSteeringMode.value = steeringMode

                // Send motor steering command to Robot J
                bleManager?.sendCommand(
                    ApitorProtocol.buildDualMotorCommand(
                        leftDir = leftDir,
                        leftSpeed = leftSpeed,
                        rightDir = rightDir,
                        rightSpeed = rightSpeed
                    )
                )

                // Log movement segment into CommandJournal
                journal.record(
                    leftMotorDir = leftDir,
                    leftMotorSpeed = leftSpeed,
                    rightMotorDir = rightDir,
                    rightMotorSpeed = rightSpeed,
                    durationMs = controlIntervalMs
                )

                delay(controlIntervalMs)
                elapsedMs += controlIntervalMs
                _remainingTrackingMs.value = (trackingDurationMs - elapsedMs).coerceAtLeast(0L)
            }

            // 5.0-second tracking window finished
            bleManager?.stopMovementAndLights()
            _state.value = TrackerState.COMPLETED
            onTrackingFinished?.invoke()
        }

        trackingJob = if (dispatcher != null) {
            scope.launch(dispatcher, block = block)
        } else {
            scope.launch(block = block)
        }
    }

    /**
     * Maps SpatialZone to steering mode, motor directions, and speeds.
     */
    fun mapZoneToSteering(zone: SpatialZone, speed: Int = DEFAULT_SPEED): SteeringMapping {
        return when (zone) {
            SpatialZone.LEFT -> SteeringMapping(
                steeringMode = ApitorProtocol.SteeringMode.TURN_LEFT,
                leftDir = ApitorProtocol.Direction.STOP,
                leftSpeed = 0,
                rightDir = ApitorProtocol.Direction.FORWARD,
                rightSpeed = speed
            )
            SpatialZone.CENTER -> SteeringMapping(
                steeringMode = ApitorProtocol.SteeringMode.MOVE_FORWARD,
                leftDir = ApitorProtocol.Direction.FORWARD,
                leftSpeed = speed,
                rightDir = ApitorProtocol.Direction.FORWARD,
                rightSpeed = speed
            )
            SpatialZone.RIGHT -> SteeringMapping(
                steeringMode = ApitorProtocol.SteeringMode.TURN_RIGHT,
                leftDir = ApitorProtocol.Direction.FORWARD,
                leftSpeed = speed,
                rightDir = ApitorProtocol.Direction.STOP,
                rightSpeed = 0
            )
        }
    }

    /**
     * Cancels active tracking immediately and halts motors.
     */
    fun cancelTracking() {
        trackingJob?.cancel()
        trackingJob = null
        bleManager?.stopMovementAndLights()
        _state.value = TrackerState.IDLE
        _remainingTrackingMs.value = trackingDurationMs
    }

    data class SteeringMapping(
        val steeringMode: ApitorProtocol.SteeringMode,
        val leftDir: Byte,
        val leftSpeed: Int,
        val rightDir: Byte,
        val rightSpeed: Int
    )
}
