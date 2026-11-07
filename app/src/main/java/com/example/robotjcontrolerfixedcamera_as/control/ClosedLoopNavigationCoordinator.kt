package com.example.robotjcontrolerfixedcamera_as.control

import android.media.AudioManager
import android.media.ToneGenerator
import android.os.SystemClock
import com.example.robotjcontrolerfixedcamera_as.ble.BleTransportDriver
import com.example.robotjcontrolerfixedcamera_as.domain.model.MotorCommand
import com.example.robotjcontrolerfixedcamera_as.domain.model.NavigationWaypoints
import com.example.robotjcontrolerfixedcamera_as.domain.model.RobotPose
import com.example.robotjcontrolerfixedcamera_as.domain.model.SystemState
import com.example.robotjcontrolerfixedcamera_as.domain.state.SystemStateMachine
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Telemetry snapshot emitted by [ClosedLoopNavigationCoordinator] on each 20 Hz control tick.
 */
data class NavigationTickUpdate(
    val motorCommand: MotorCommand,
    val headingErrorDeg: Double,
    val crossTrackErrorMeters: Double,
    val distanceToTargetMeters: Double,
    val endToEndLatencyMs: Long,
    val isPivotingInPlace: Boolean,
    val isArrived: Boolean
)

/**
 * Executes the fixed-rate 20 Hz (50 ms) closed-loop navigation control ticker on [Dispatchers.Default]
 * per Constitution Principle II and FR-016..FR-018.
 *
 * Responsibilities:
 * - Polls the latest ground-projected [RobotPose] and [NavigationWaypoints] every 50 ms
 * - Evaluates [PidMotionController.computeControlStep]
 * - Dispatches rate-limited [MotorCommand] frames via [BleTransportDriver.enqueueMotorCommand]
 * - Confirms 3-consecutive-tick arrival (`ARRIVED`), halts motors (`[0, 0]`), and triggers an arrival chime
 * - Tracks end-to-end pipeline latency from camera frame capture (`pose.timestampMs`) to motor command dispatch
 */
class ClosedLoopNavigationCoordinator(
    private val scope: CoroutineScope,
    private val stateMachine: SystemStateMachine,
    private val bleDriver: BleTransportDriver,
    private val pidController: PidMotionController = PidMotionController(),
    private val controlDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val clockMs: () -> Long = { SystemClock.elapsedRealtime() },
    private val arrivalChimePlayer: () -> Unit = ::playDefaultArrivalChime,
    private val onTickUpdate: (NavigationTickUpdate) -> Unit = {}
) {
    private var controlLoopJob: Job? = null

    val isRunning: Boolean
        get() = controlLoopJob?.isActive == true

    /**
     * Starts the 20 Hz (50 ms) closed-loop navigation coroutine.
     */
    fun startNavigationLoop(
        poseProvider: () -> RobotPose?,
        waypointsProvider: () -> NavigationWaypoints
    ) {
        stopNavigationLoop(sendZeroCommand = false)
        pidController.reset()

        controlLoopJob = scope.launch(controlDispatcher) {
            var lastTickTimestampMs = clockMs()
            while (isActive) {
                val tickStartMs = clockMs()
                val dtSeconds = ((tickStartMs - lastTickTimestampMs).coerceAtLeast(1L)) / 1000.0
                lastTickTimestampMs = tickStartMs

                val currentState = stateMachine.state.value
                if (currentState != SystemState.NAVIGATING && currentState != SystemState.TRACKING_LOST) {
                    break
                }

                if (currentState == SystemState.NAVIGATING) {
                    val pose = poseProvider()
                    val waypoints = waypointsProvider()

                    if (pose != null && waypoints.pointBMeters != null) {
                        val stepResult = pidController.computeControlStep(
                            pose = pose,
                            waypoints = waypoints,
                            dtSeconds = dtSeconds.coerceIn(0.01, 0.25),
                            timestampMs = tickStartMs
                        )

                        bleDriver.enqueueMotorCommand(stepResult.motorCommand)
                        val dispatchDoneMs = clockMs()
                        val endToEndLatencyMs = if (pose.timestampMs in 1..dispatchDoneMs) {
                            (dispatchDoneMs - pose.timestampMs).coerceAtLeast(1L)
                        } else {
                            (dispatchDoneMs - tickStartMs).coerceAtLeast(1L)
                        }

                        if (stepResult.isArrived) {
                            val transitioned = stateMachine.onTargetReached(
                                consecutiveTicksAtTarget = stepResult.consecutiveArrivalTicks,
                                requiredTicks = PidMotionController.REQUIRED_ARRIVAL_TICKS
                            )
                            if (transitioned) {
                                bleDriver.enqueueMotorCommand(MotorCommand.stop(dispatchDoneMs))
                                arrivalChimePlayer()
                            }
                        }

                        onTickUpdate(
                            NavigationTickUpdate(
                                motorCommand = stepResult.motorCommand,
                                headingErrorDeg = stepResult.headingErrorDeg,
                                crossTrackErrorMeters = stepResult.crossTrackErrorMeters,
                                distanceToTargetMeters = stepResult.distanceToTargetMeters,
                                endToEndLatencyMs = endToEndLatencyMs,
                                isPivotingInPlace = stepResult.isPivotingInPlace,
                                isArrived = stepResult.isArrived
                            )
                        )
                    }
                }

                val elapsedMs = clockMs() - tickStartMs
                val sleepMs = (CONTROL_INTERVAL_MS - elapsedMs).coerceAtLeast(5L)
                delay(sleepMs)
            }
        }
    }

    /**
     * Stops the 20 Hz control ticker and optionally dispatches an immediate `[0, 0]` stop command.
     */
    fun stopNavigationLoop(sendZeroCommand: Boolean = true) {
        controlLoopJob?.cancel()
        controlLoopJob = null
        pidController.reset()
        if (sendZeroCommand) {
            bleDriver.enqueueMotorCommand(MotorCommand.stop(clockMs()))
        }
    }

    companion object {
        const val CONTROL_INTERVAL_MS = 50L // 20 Hz fixed-rate control loop

        private fun playDefaultArrivalChime() {
            try {
                val toneGen = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 85)
                toneGen.startTone(ToneGenerator.TONE_PROP_ACK, 220)
            } catch (_: Throwable) {
                // Ignore audio errors on headless JVM or silent hardware
            }
        }
    }
}
