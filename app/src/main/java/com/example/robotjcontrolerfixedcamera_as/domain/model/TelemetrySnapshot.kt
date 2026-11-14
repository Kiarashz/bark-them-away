package com.example.robotjcontrolerfixedcamera_as.domain.model

/**
 * Immutable UI state snapshot emitted to the Compose HUD at up to 60 Hz.
 */
data class TelemetrySnapshot(
    val systemState: SystemState = SystemState.DISCONNECTED,
    val bleDeviceName: String? = null,
    val robotPose: RobotPose? = null,
    val headingErrorDeg: Double = 0.0,
    val crossTrackErrorMeters: Double = 0.0,
    val distanceToTargetMeters: Double? = null,
    val lastMotorCommand: MotorCommand = MotorCommand.stop(),
    val visionFps: Double = 0.0,
    val endToEndLatencyMs: Long = 0L,
    val isRecalibrating: Boolean = false,
    val thermalStatusLevel: Int = 0,
    val trackingLostRemainingMs: Long = 0L,
    val isOutOfBoundsFault: Boolean = false,
    val alertMessage: String? = null,
    val targetingMode: PointBTargetingMode = PointBTargetingMode.MANUAL,
    val detectedCat: DetectedCat? = null,
    val isRepellentSoundPlaying: Boolean = false,
    val activeRepellentTrack: String? = null
)
