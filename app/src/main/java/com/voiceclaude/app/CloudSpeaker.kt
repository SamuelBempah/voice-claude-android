package com.voiceclaude.app

import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.os.Handler
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Speaks with a natural neural voice generated through OpenRouter. Each sentence is synthesised
 * once and cached, so repeats cost nothing, and the next sentence is fetched while the current one
 * plays. Anything that goes wrong is handed to [fallback] (the phone's own voice) so reading never
 * stops. Main thread only; [scope] must run on the main thread.
 *
 * @param onDone called when an utterance spoken by this class has finished playing. The
 *   [fallback] must report its own completion through the same route.
 */
class CloudSpeaker(
    private val handler: Handler,
    private val scope: CoroutineScope,
    private val synthesizer: SpeechSynthesizer,
    private val cache: SpeechCache,
    private val config: () -> VoiceConfig,
    private val apiKey: () -> String,
    private val rate: () -> Float,
    private val log: (String) -> Unit,
    private val fallback: Speaker,
    private val onDone: () -> Unit,
) : Speaker {

    private var token = 0
    private var job: Job? = null
    private var player: MediaPlayer? = null
    private var failures = 0
    private var phoneOnly = false
    private val pending = HashMap<String, Deferred<File>>()

    override fun speak(text: String) {
        stop()
        val mine = token
        if (phoneOnly) {
            fallback.speak(text)
            return
        }
        job = scope.launch {
            val file = try {
                obtain(text).await()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                recordFailure(e)
                null
            }
            if (mine != token) return@launch
            if (file == null) {
                fallback.speak(text)
            } else {
                failures = 0
                play(file, mine, text)
            }
        }
    }

    override fun prefetch(text: String) {
        if (!phoneOnly) obtain(text)
    }

    /** Silences everything without a completion callback. */
    override fun stop() {
        token++
        job?.cancel()
        job = null
        releasePlayer()
        fallback.stop()
    }

    fun shutdown() {
        stop()
    }

    /** Returns the cached audio file for [text], fetching it (once, even if requested twice) if needed. */
    private fun obtain(text: String): Deferred<File> {
        val voice = config()
        val key = cache.key(voice.effectiveModel, voice.effectiveVoice, text)
        cache.get(key)?.let { return CompletableDeferred(it) }
        return pending.getOrPut(key) {
            scope.async {
                try {
                    val audio = synthesizer.synthesize(text, voice, apiKey())
                    withContext(Dispatchers.IO) { cache.put(key, audio) }
                } finally {
                    pending.remove(key)
                }
            }
        }
    }

    private fun play(file: File, mine: Int, text: String) {
        releasePlayer()
        val p = MediaPlayer()
        try {
            p.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            p.setDataSource(file.absolutePath)
            p.setOnCompletionListener {
                handler.post {
                    if (mine == token) {
                        releasePlayer()
                        onDone()
                    }
                }
            }
            p.setOnErrorListener { _, what, _ ->
                handler.post {
                    if (mine == token) {
                        releasePlayer()
                        log("Audio playback failed (code $what); using the phone voice for this sentence.")
                        cache.delete(file)
                        fallback.speak(text)
                    }
                }
                true
            }
            p.prepare()
            try {
                p.playbackParams = PlaybackParams().setSpeed(rate().coerceIn(MIN_SPEED, MAX_SPEED))
            } catch (e: IllegalArgumentException) {
                // This device cannot change playback speed; play at normal speed.
            }
            p.start()
            player = p
        } catch (e: Exception) {
            p.release()
            cache.delete(file)
            log("Could not play the voice audio; using the phone voice for this sentence.")
            fallback.speak(text)
        }
    }

    private fun releasePlayer() {
        player?.let {
            try {
                it.setOnCompletionListener(null)
                it.setOnErrorListener(null)
                it.stop()
            } catch (_: IllegalStateException) {
                // Not started.
            }
            it.release()
        }
        player = null
    }

    private fun recordFailure(error: Exception) {
        failures++
        val reason = (error as? AssistantException)?.message ?: "The voice request failed."
        if (failures >= MAX_FAILURES) {
            phoneOnly = true
            log("$reason The natural voice keeps failing, so the phone voice will be used from now on.")
        } else {
            log("$reason Using the phone voice for this sentence.")
        }
    }

    private companion object {
        const val MAX_FAILURES = 3
        const val MIN_SPEED = 0.5f
        const val MAX_SPEED = 2.0f
    }
}
