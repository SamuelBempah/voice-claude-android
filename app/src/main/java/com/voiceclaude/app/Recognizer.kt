package com.voiceclaude.app

/** Receives text from a [Recognizer]. All callbacks arrive on the main thread. */
interface RecognizerListener {
    /** Live status or partial text, shown in the UI only. */
    fun onPartial(text: String)

    /** A finished utterance. */
    fun onFinal(text: String)

    /** Unrecoverable failure; the service should stop. */
    fun onFatal(message: String)

    /** A recoverable problem worth telling the user about aloud. */
    fun onProblem(message: String) = Unit
}

/** Something that listens to the microphone and reports what was said. Main thread only. */
interface Recognizer {
    fun start()
    fun stop()

    /** Ignore the microphone (used while the phone is speaking so it does not hear itself). */
    fun pause()
    fun resume()

    /** Re-open the microphone, e.g. after the audio route changed. */
    fun restart()
}
