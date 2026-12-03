package com.voiceclaude.app

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/**
 * Keeps a [SpeechRecognizer] listening forever by restarting it after every result or error.
 * Must be used from the main thread ([handler] must be a main-looper handler).
 *
 * "No match" and "speech timeout" are normal during silence and are restarted without a trace.
 * Other errors back off exponentially (0.5 s up to 5 s) and are logged.
 */
class SpeechLoop(
    private val context: Context,
    private val handler: Handler,
    private val board: StatusBoard,
    private val listener: Listener,
) {
    interface Listener {
        fun onPartial(text: String)
        fun onFinal(text: String)
        fun onFatal(message: String)
    }

    private var recognizer: SpeechRecognizer? = null
    private var running = false
    private var paused = false
    private var consecutiveErrors = 0
    private var silentCycles = 0
    private var announcedReady = false
    private var generation = 0

    private val startRunnable = Runnable { startListening() }

    private val recognizerIntent: Intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L)
        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L)
    }

    /** Listener bound to one recognizer; callbacks from a destroyed recognizer are ignored. */
    private fun listenerFor(owner: Int) = object : RecognitionListener {
        private fun stale() = owner != generation || !running || paused

        override fun onReadyForSpeech(params: Bundle?) {
            if (owner != generation || announcedReady) return
            announcedReady = true
            board.log("Microphone is open and listening.")
        }

        override fun onBeginningOfSpeech() = Unit
        override fun onRmsChanged(rmsdB: Float) = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() = Unit
        override fun onEvent(eventType: Int, params: Bundle?) = Unit

        override fun onPartialResults(partialResults: Bundle?) {
            if (stale()) return
            silentCycles = 0
            firstResult(partialResults)?.let { listener.onPartial(it) }
        }

        override fun onResults(results: Bundle?) {
            if (stale()) return
            consecutiveErrors = 0
            silentCycles = 0
            firstResult(results)?.let { listener.onFinal(it) }
            scheduleStart(RESTART_DELAY_MS)
        }

        override fun onError(error: Int) {
            if (stale()) return
            when (error) {
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {
                    silentCycles++
                    if (silentCycles == SILENT_CYCLES_BEFORE_NOTE) {
                        board.log("No speech picked up for a while. Still listening; check the mic or Bluetooth route if this is unexpected.")
                    }
                    scheduleStart(RESTART_DELAY_MS)
                }
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                    running = false
                    listener.onFatal("Microphone permission was revoked.")
                }
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
                SpeechRecognizer.ERROR_CLIENT,
                ERROR_SERVER_DISCONNECTED -> {
                    destroyRecognizer()
                    scheduleStart(backoff())
                }
                else -> {
                    board.log("Speech recognizer: ${describe(error)}; retrying.")
                    scheduleStart(backoff())
                }
            }
        }
    }

    fun start() {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            listener.onFatal("No speech recognition service is installed. Install or enable the Google app.")
            return
        }
        running = true
        paused = false
        consecutiveErrors = 0
        silentCycles = 0
        announcedReady = false
        scheduleStart(0)
    }

    fun stop() {
        running = false
        handler.removeCallbacks(startRunnable)
        destroyRecognizer()
    }

    /** Stops listening (used while text-to-speech is playing so it does not hear itself). */
    fun pause() {
        paused = true
        handler.removeCallbacks(startRunnable)
        recognizer?.cancel()
    }

    fun resume() {
        if (!running) return
        paused = false
        scheduleStart(RESUME_DELAY_MS)
    }

    /** Re-creates the recognizer, e.g. after the audio route changed. */
    fun restart() {
        if (!running) return
        handler.removeCallbacks(startRunnable)
        destroyRecognizer()
        if (!paused) scheduleStart(RESTART_DELAY_MS)
    }

    private fun startListening() {
        if (!running || paused) return
        val active = recognizer ?: createRecognizer() ?: return
        try {
            active.startListening(recognizerIntent)
        } catch (e: Exception) {
            board.log("Speech recognizer failed to start: ${e.message}")
            destroyRecognizer()
            scheduleStart(backoff())
        }
    }

    private fun createRecognizer(): SpeechRecognizer? = try {
        SpeechRecognizer.createSpeechRecognizer(context).also {
            it.setRecognitionListener(listenerFor(generation))
            recognizer = it
        }
    } catch (e: Exception) {
        board.log("Could not create speech recognizer: ${e.message}")
        scheduleStart(backoff())
        null
    }

    private fun destroyRecognizer() {
        generation++
        recognizer?.let {
            try {
                it.cancel()
                it.destroy()
            } catch (_: Exception) {
                // Already torn down by the system.
            }
        }
        recognizer = null
    }

    private fun scheduleStart(delayMs: Long) {
        handler.removeCallbacks(startRunnable)
        handler.postDelayed(startRunnable, delayMs)
    }

    private fun backoff(): Long {
        val shift = consecutiveErrors.coerceAtMost(4)
        consecutiveErrors++
        return (BASE_BACKOFF_MS shl shift).coerceAtMost(MAX_BACKOFF_MS)
    }

    private fun firstResult(bundle: Bundle?): String? =
        bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            ?.firstOrNull()
            ?.takeIf { it.isNotBlank() }

    private fun describe(error: Int): String = when (error) {
        SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "network timeout"
        SpeechRecognizer.ERROR_NETWORK -> "network error"
        SpeechRecognizer.ERROR_AUDIO -> "audio error"
        SpeechRecognizer.ERROR_SERVER -> "server error"
        else -> "error $error"
    }

    private companion object {
        const val RESTART_DELAY_MS = 120L
        const val RESUME_DELAY_MS = 350L
        const val BASE_BACKOFF_MS = 500L
        const val MAX_BACKOFF_MS = 5_000L
        const val ERROR_SERVER_DISCONNECTED = 11
        const val SILENT_CYCLES_BEFORE_NOTE = 12
    }
}
