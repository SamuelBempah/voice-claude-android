package com.voiceclaude.app

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.SystemClock
import android.view.KeyEvent

/**
 * Captures earbud taps through a [MediaSession] so a tap works as a silent trigger.
 *
 * Android only sends media buttons to a session that is active and "playing", so the session
 * reports a playing state and a looping silent track keeps it at the front of the queue.
 */
class MediaButtonController(
    context: Context,
    private val handler: Handler,
    private val debounceMs: Long = DEFAULT_DEBOUNCE_MS,
    private val onPress: () -> Unit,
) {
    private val session = MediaSession(context, "VoiceClaudeSession")
    private val keepAlive = SilentKeepAlive()
    private var lastPressAt = 0L

    fun start() {
        @Suppress("DEPRECATION")
        session.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS or MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS)
        session.setCallback(
            object : MediaSession.Callback() {
                override fun onMediaButtonEvent(mediaButtonIntent: Intent): Boolean {
                    val event = keyEvent(mediaButtonIntent) ?: return false
                    if (event.keyCode !in HANDLED_KEYS) return false
                    if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                        val now = SystemClock.uptimeMillis()
                        if (now - lastPressAt >= debounceMs) {
                            lastPressAt = now
                            onPress()
                        }
                    }
                    return true
                }
            },
            handler,
        )
        session.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, "Voice Claude")
                .putString(MediaMetadata.METADATA_KEY_ARTIST, "Tap to send or advance")
                .build(),
        )
        session.setPlaybackState(
            PlaybackState.Builder()
                .setActions(
                    PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
                        PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SKIP_TO_NEXT,
                )
                .setState(PlaybackState.STATE_PLAYING, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f)
                .build(),
        )
        session.isActive = true
        keepAlive.start()
    }

    fun stop() {
        keepAlive.stop()
        session.isActive = false
        session.setCallback(null)
        session.release()
    }

    private fun keyEvent(intent: Intent): KeyEvent? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT, KeyEvent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT)
        }

    private companion object {
        const val DEFAULT_DEBOUNCE_MS = 400L
        val HANDLED_KEYS = setOf(
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            KeyEvent.KEYCODE_HEADSETHOOK,
            KeyEvent.KEYCODE_MEDIA_PLAY,
            KeyEvent.KEYCODE_MEDIA_PAUSE,
            KeyEvent.KEYCODE_MEDIA_NEXT,
        )
    }
}

/** Loops one second of silence so the system treats the media session as actively playing. */
private class SilentKeepAlive {
    private var track: AudioTrack? = null

    fun start() {
        if (track != null) return
        track = try {
            val frames = SAMPLE_RATE
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build(),
                )
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(frames * 2)
                .build()
                .also {
                    it.write(ShortArray(frames), 0, frames)
                    it.setLoopPoints(0, frames, -1)
                    it.play()
                }
        } catch (e: Exception) {
            null
        }
    }

    fun stop() {
        track?.let {
            try {
                it.stop()
                it.release()
            } catch (_: Exception) {
                // Already released.
            }
        }
        track = null
    }

    private companion object {
        const val SAMPLE_RATE = 8_000
    }
}
