package com.voiceclaude.app

import android.content.Context
import android.media.AudioAttributes
import android.os.Handler
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/**
 * [Speaker] backed by Android [TextToSpeech]. All methods must be called on the main thread.
 *
 * @param rate supplies the current speech rate each time something is spoken.
 * @param useCommunicationRoute true while audio is routed over Bluetooth SCO, in which case the
 *   voice-communication usage must be used so the speech reaches the headset.
 * @param onSpeakingChanged called with true when speech is about to start and false when it has
 *   finished, so the microphone loop can pause while the phone talks.
 */
class TtsSpeaker(
    context: Context,
    private val handler: Handler,
    private val log: (String) -> Unit,
    private val rate: () -> Float,
    private val useCommunicationRoute: () -> Boolean,
    private val onSpeakingChanged: (Boolean) -> Unit,
) : Speaker {

    private var ready = false
    private var failed = false
    private var pendingText: String? = null
    private var utteranceCounter = 0
    private var currentUtterance: String? = null
    private val watchdog = Runnable {
        log("Text-to-speech did not report finishing; resuming the microphone.")
        tts.stop()
        finishSpeaking()
    }
    private val tts: TextToSpeech = TextToSpeech(context.applicationContext) { status ->
        handler.post { onInit(status) }
    }

    override fun speak(text: String) {
        if (failed) return
        if (!ready) {
            pendingText = text
            return
        }
        speakNow(text)
    }

    override fun stop() {
        pendingText = null
        handler.removeCallbacks(watchdog)
        currentUtterance = null
        if (ready) tts.stop()
    }

    fun shutdown() {
        ready = false
        pendingText = null
        handler.removeCallbacks(watchdog)
        tts.stop()
        tts.shutdown()
    }

    private fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) {
            failed = true
            log("Text-to-speech is unavailable on this device.")
            return
        }
        val result = tts.setLanguage(Locale.getDefault())
        if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
            tts.setLanguage(Locale.US)
        }
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit

            override fun onDone(utteranceId: String?) {
                handler.post { if (utteranceId == currentUtterance) finishSpeaking() }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                handler.post { if (utteranceId == currentUtterance) finishSpeaking() }
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                handler.post { if (utteranceId == currentUtterance) finishSpeaking() }
            }
        })
        ready = true
        pendingText?.let {
            pendingText = null
            speakNow(it)
        }
    }

    private fun speakNow(text: String) {
        val usage = if (useCommunicationRoute()) {
            AudioAttributes.USAGE_VOICE_COMMUNICATION
        } else {
            AudioAttributes.USAGE_ASSISTANT
        }
        tts.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(usage)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build(),
        )
        tts.setSpeechRate(rate())
        onSpeakingChanged(true)
        val id = "chunk-${utteranceCounter++}"
        currentUtterance = id
        handler.removeCallbacks(watchdog)
        // Safety net: never leave the microphone paused if the engine fails to report completion.
        val limitMs = WATCHDOG_BASE_MS + (text.length * WATCHDOG_MS_PER_CHAR / rate().coerceAtLeast(0.5f)).toLong()
        handler.postDelayed(watchdog, limitMs)
        if (tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, id) != TextToSpeech.SUCCESS) {
            log("Text-to-speech refused the request.")
            finishSpeaking()
        }
    }

    private fun finishSpeaking() {
        handler.removeCallbacks(watchdog)
        currentUtterance = null
        onSpeakingChanged(false)
    }

    private companion object {
        const val WATCHDOG_BASE_MS = 8_000L
        const val WATCHDOG_MS_PER_CHAR = 120f
    }
}
