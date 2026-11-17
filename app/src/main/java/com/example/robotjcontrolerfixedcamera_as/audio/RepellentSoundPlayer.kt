package com.example.robotjcontrolerfixedcamera_as.audio

/**
 * Hardware-decoupled contract for discovering and playing bundled cat-repellent `.mp3` tracks
 * (FR-001..FR-009, Constitution Principle V).
 */
interface RepellentSoundPlayer {
    /**
     * Returns all `.mp3` track filenames available in the bundled repellent sound pool
     * (e.g., `["fireworks-close-1.mp3", "vacuum-cleaner-1.mp3", "vacuum-cleaner-2.mp3"]`).
     */
    fun availableTracks(): List<String>

    /**
     * Unmutes and sets both the device system media stream (`STREAM_MUSIC`) and the active
     * player instance to 100% maximum volume (`FR-001`, `SC-001`).
     */
    fun setVolumeToMax()

    /**
     * Sets volume to 100% (`setVolumeToMax()`), starts playing [trackName] loudly from the
     * beginning, and invokes [onTrackCompleted] when the track reaches its natural end so
     * the caller can immediately chain another random track while repellent playback remains active.
     *
     * @return `true` if playback started successfully, `false` otherwise.
     */
    fun playTrack(trackName: String, onTrackCompleted: () -> Unit = {}): Boolean

    /**
     * Immediately stops any active repellent sound playback.
     */
    fun stop()

    /**
     * Releases underlying native audio player resources.
     */
    fun release()
}

/**
 * Default no-op implementation used when no platform audio context is provided.
 */
object NoOpRepellentSoundPlayer : RepellentSoundPlayer {
    private val defaultTracks = listOf(
        "fireworks-close-1.mp3",
        "vacuum-cleaner-1.mp3",
        "vacuum-cleaner-2.mp3"
    )

    override fun availableTracks(): List<String> = defaultTracks

    override fun setVolumeToMax() {}

    override fun playTrack(trackName: String, onTrackCompleted: () -> Unit): Boolean = true

    override fun stop() {}

    override fun release() {}
}
