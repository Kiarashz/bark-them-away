package com.example.robotjcontrolerfixedcamera_as.audio

import android.content.Context
import android.content.res.AssetFileDescriptor
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.util.Log

/**
 * Android [MediaPlayer]-backed implementation of [RepellentSoundPlayer] that:
 * 1. Dynamically discovers all `.mp3` files packaged inside `assets/repellent_sounds/` via
 *    `AssetManager.list("repellent_sounds")` so any future `.mp3` files added to that folder
 *    are automatically eligible for random selection (`FR-001`, `FR-002`).
 * 2. Boosts the device `AudioManager.STREAM_MUSIC` volume to maximum and configures [MediaPlayer]
 *    with `1.0f` left/right gain so repellent sounds play loudly (`FR-004`).
 * 3. Deterministically closes [AssetFileDescriptor] instances inside `try-finally` blocks and
 *    releases [MediaPlayer] instances cleanly on stop/reset (`Constitution Principle I`).
 */
class AndroidRepellentSoundPlayer(
    context: Context
) : RepellentSoundPlayer {

    private val appContext: Context = context.applicationContext
    private val audioManager: AudioManager? =
        appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private var mediaPlayer: MediaPlayer? = null

    @Synchronized
    override fun availableTracks(): List<String> {
        return try {
            val entries = appContext.assets.list(REPELLENT_SOUNDS_ASSET_DIR).orEmpty()
            val mp3Files = entries
                .filter { it.endsWith(".mp3", ignoreCase = true) }
                .sorted()
            if (mp3Files.isNotEmpty()) {
                mp3Files
            } else {
                FALLBACK_TRACKS
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to list assets/$REPELLENT_SOUNDS_SOUNDS_LOG", t)
            FALLBACK_TRACKS
        }
    }

    @Synchronized
    override fun playTrack(trackName: String, onTrackCompleted: () -> Unit): Boolean {
        stopInternal()
        ensureLoudMediaVolume()

        var afd: AssetFileDescriptor? = null
        val player = MediaPlayer()
        return try {
            afd = appContext.assets.openFd("$REPELLENT_SOUNDS_ASSET_DIR/$trackName")
            player.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            player.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
            player.isLooping = false
            player.setVolume(1.0f, 1.0f)
            player.setOnCompletionListener {
                onTrackCompleted()
            }
            player.setOnErrorListener { _, what, extra ->
                Log.e(TAG, "MediaPlayer error (what=$what, extra=$extra) on track=$trackName")
                stopInternal()
                true
            }
            player.prepare()
            player.start()
            mediaPlayer = player
            true
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to play repellent sound track: $trackName", t)
            try {
                player.release()
            } catch (_: Throwable) {}
            false
        } finally {
            try {
                afd?.close()
            } catch (_: Throwable) {}
        }
    }

    @Synchronized
    override fun stop() {
        stopInternal()
    }

    @Synchronized
    override fun release() {
        stopInternal()
    }

    private fun stopInternal() {
        val current = mediaPlayer ?: return
        mediaPlayer = null
        try {
            current.setOnCompletionListener(null)
            current.setOnErrorListener(null)
            if (current.isPlaying) {
                current.stop()
            }
        } catch (_: Throwable) {
        } finally {
            try {
                current.release()
            } catch (_: Throwable) {}
        }
    }

    private fun ensureLoudMediaVolume() {
        try {
            val mgr = audioManager ?: return
            val maxVol = mgr.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            val currentVol = mgr.getStreamVolume(AudioManager.STREAM_MUSIC)
            if (maxVol > 0 && currentVol < maxVol) {
                mgr.setStreamVolume(AudioManager.STREAM_MUSIC, maxVol, 0)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Could not adjust media stream volume", t)
        }
    }

    companion object {
        private const val TAG = "AndroidRepellentPlayer"
        const val REPELLENT_SOUNDS_ASSET_DIR = "repellent_sounds"
        private const val REPELLENT_SOUNDS_SOUNDS_LOG = "repellent_sounds"
        private val FALLBACK_TRACKS = listOf(
            "fireworks-close-1.mp3",
            "vacuum-cleaner-1.mp3",
            "vacuum-cleaner-2.mp3"
        )
    }
}
