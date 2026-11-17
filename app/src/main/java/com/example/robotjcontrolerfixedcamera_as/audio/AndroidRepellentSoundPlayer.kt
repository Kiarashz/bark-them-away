package com.example.robotjcontrolerfixedcamera_as.audio

import android.content.Context
import android.content.res.AssetFileDescriptor
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.util.Log

/**
 * Android [MediaPlayer]-backed implementation of [RepellentSoundPlayer] that:
 * 1. Dynamically discovers all `.mp3` files packaged inside `assets/repellent_sounds/` via
 *    `AssetManager.list("repellent_sounds")` so any future `.mp3` files added to that folder
 *    are automatically eligible for random selection (`FR-001`, `FR-002`).
 * 2. Unmutes and forces the device `AudioManager.STREAM_MUSIC` volume to 100% maximum (`maxVol`),
 *    requests transient audio focus, and configures [MediaPlayer] with `1.0f` (100%) left/right
 *    gain on every cat detection and track start (`007 FR-001`, `SC-001`).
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
    private var activeFocusRequest: AudioFocusRequest? = null

    private val playbackAudioAttributes: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .build()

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
    override fun setVolumeToMax() {
        ensureMaxMediaStreamVolume()
        try {
            mediaPlayer?.setVolume(MAX_PLAYER_VOLUME, MAX_PLAYER_VOLUME)
        } catch (_: Throwable) {}
    }

    @Synchronized
    override fun playTrack(trackName: String, onTrackCompleted: () -> Unit): Boolean {
        stopInternal(abandonFocus = false)
        setVolumeToMax()
        requestTransientAudioFocus()

        var afd: AssetFileDescriptor? = null
        val player = MediaPlayer()
        return try {
            afd = appContext.assets.openFd("$REPELLENT_SOUNDS_ASSET_DIR/$trackName")
            player.setAudioAttributes(playbackAudioAttributes)
            player.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
            player.isLooping = false
            player.setVolume(MAX_PLAYER_VOLUME, MAX_PLAYER_VOLUME)
            player.setOnCompletionListener {
                onTrackCompleted()
            }
            player.setOnErrorListener { _, what, extra ->
                Log.e(TAG, "MediaPlayer error (what=$what, extra=$extra) on track=$trackName")
                stopInternal(abandonFocus = true)
                true
            }
            player.prepare()
            // Re-enforce 100% volume right before starting playback
            ensureMaxMediaStreamVolume()
            player.setVolume(MAX_PLAYER_VOLUME, MAX_PLAYER_VOLUME)
            player.start()
            mediaPlayer = player
            true
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to play repellent sound track: $trackName", t)
            try {
                player.release()
            } catch (_: Throwable) {}
            abandonTransientAudioFocus()
            false
        } finally {
            try {
                afd?.close()
            } catch (_: Throwable) {}
        }
    }

    @Synchronized
    override fun stop() {
        stopInternal(abandonFocus = true)
    }

    @Synchronized
    override fun release() {
        stopInternal(abandonFocus = true)
    }

    private fun stopInternal(abandonFocus: Boolean) {
        val current = mediaPlayer
        mediaPlayer = null
        if (current != null) {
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
        if (abandonFocus) {
            abandonTransientAudioFocus()
        }
    }

    private fun ensureMaxMediaStreamVolume() {
        try {
            val mgr = audioManager ?: return
            mgr.adjustStreamVolume(
                AudioManager.STREAM_MUSIC,
                AudioManager.ADJUST_UNMUTE,
                0
            )
            val maxVol = mgr.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            if (maxVol > 0) {
                mgr.setStreamVolume(AudioManager.STREAM_MUSIC, maxVol, 0)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Could not set media stream volume to 100%", t)
        }
    }

    private fun requestTransientAudioFocus() {
        try {
            val mgr = audioManager ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val focusReq = activeFocusRequest ?: AudioFocusRequest.Builder(
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
                )
                    .setAudioAttributes(playbackAudioAttributes)
                    .setAcceptsDelayedFocusGain(false)
                    .setOnAudioFocusChangeListener { /* Keep repellent sound at 100% */ }
                    .build()
                    .also { activeFocusRequest = it }
                mgr.requestAudioFocus(focusReq)
            } else {
                @Suppress("DEPRECATION")
                mgr.requestAudioFocus(
                    null,
                    AudioManager.STREAM_MUSIC,
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
                )
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Could not request audio focus", t)
        }
    }

    private fun abandonTransientAudioFocus() {
        try {
            val mgr = audioManager ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                activeFocusRequest?.let { mgr.abandonAudioFocusRequest(it) }
            } else {
                @Suppress("DEPRECATION")
                mgr.abandonAudioFocus(null)
            }
        } catch (_: Throwable) {}
    }

    companion object {
        private const val TAG = "AndroidRepellentPlayer"
        const val REPELLENT_SOUNDS_ASSET_DIR = "repellent_sounds"
        private const val REPELLENT_SOUNDS_SOUNDS_LOG = "repellent_sounds"
        const val MAX_PLAYER_VOLUME = 1.0f
        private val FALLBACK_TRACKS = listOf(
            "fireworks-close-1.mp3",
            "vacuum-cleaner-1.mp3",
            "vacuum-cleaner-2.mp3"
        )
    }
}
