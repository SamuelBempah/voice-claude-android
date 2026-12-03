package com.voiceclaude.app

/**
 * Plays prepared sentences one at a time: each is spoken up to `repeats` times with short gaps,
 * then a typing pause, then the next sentence. Text can keep arriving while it plays ([append]).
 * Not thread-safe: call every method from the main thread.
 *
 * The owner must call [onSpeechDone] whenever the speaker finishes an utterance.
 */
class ReaderEngine(
    private val speaker: Speaker,
    private val scheduler: Scheduler,
    private val board: ReaderBoard,
    private val settings: () -> ReaderSettings,
    private val onFinished: () -> Unit = {},
) {
    private val sentences = ArrayList<Sentence>()
    private var index = 0
    private var repeat = 1
    private var phase = ReaderPhase.IDLE
    private var moreComing = false
    private var gap: Cancelable? = null
    private var speaking = false

    /** Starts reading [first]; set [moreComing] when [append] and [finishLoading] will follow. */
    fun start(first: List<Sentence>, moreComing: Boolean) {
        halt()
        sentences.clear()
        sentences.addAll(first)
        index = 0
        repeat = 1
        this.moreComing = moreComing
        phase = ReaderPhase.IDLE
        publishSentences()
        if (sentences.isNotEmpty()) {
            phase = ReaderPhase.READING
            speakCurrent()
        } else {
            finishOrWait()
        }
        publish()
    }

    fun append(more: List<Sentence>) {
        if (more.isEmpty()) return
        val wasWaiting = phase == ReaderPhase.WAITING
        sentences.addAll(more)
        publishSentences()
        if (wasWaiting && index < sentences.size) {
            phase = ReaderPhase.READING
            repeat = 1
            speakCurrent()
        }
        publish()
    }

    /** No more text is coming. */
    fun finishLoading() {
        moreComing = false
        if (phase == ReaderPhase.WAITING) finishOrWait()
        publish()
    }

    fun toggle() {
        when (phase) {
            ReaderPhase.READING, ReaderPhase.WAITING -> pause()
            ReaderPhase.PAUSED, ReaderPhase.FINISHED -> play()
            else -> Unit
        }
    }

    fun pause() {
        if (phase != ReaderPhase.READING && phase != ReaderPhase.WAITING) return
        halt()
        phase = ReaderPhase.PAUSED
        publish()
    }

    /** Resumes from the start of the current repetition, or restarts from the top when finished. */
    fun play() {
        when (phase) {
            ReaderPhase.PAUSED -> {
                if (index >= sentences.size) {
                    phase = ReaderPhase.IDLE
                    finishOrWait()
                } else {
                    phase = ReaderPhase.READING
                    speakCurrent()
                }
            }
            ReaderPhase.FINISHED -> {
                if (sentences.isEmpty()) return
                index = 0
                repeat = 1
                phase = ReaderPhase.READING
                speakCurrent()
            }
            else -> Unit
        }
        publish()
    }

    fun next() {
        if (phase == ReaderPhase.FINISHED) return
        jump(index + 1)
    }

    fun previous() = jump(index - 1)

    /** Starts the current sentence again from its first repetition. */
    fun repeatNow() {
        if (sentences.isEmpty() || index >= sentences.size || phase == ReaderPhase.IDLE) return
        gap?.cancel()
        gap = null
        repeat = 1
        phase = ReaderPhase.READING
        speakCurrent()
        publish()
    }

    /** Stops reading; the prepared sentences stay available for a later replay. */
    fun stop() {
        halt()
        phase = ReaderPhase.IDLE
        publish()
    }

    /** Silences everything without touching the visible state (used when the service is torn down). */
    fun release() = halt()

    fun onSpeechDone() {
        if (phase != ReaderPhase.READING || !speaking) return
        speaking = false
        val config = settings()
        val current = sentences[index]
        // Narration is listen-only: read once, and no time to type before the next sentence.
        val repeatsHere = if (current.kind == SentenceKind.NOTE) 1 else config.repeats
        val typingPauseMs = if (current.kind == SentenceKind.NOTE) 0L else config.pauseSeconds * 1000L
        gap = if (repeat < repeatsHere) {
            scheduler.schedule(REPEAT_GAP_MS) {
                gap = null
                repeat++
                speakCurrent()
                publish()
            }
        } else {
            scheduler.schedule(SENTENCE_GAP_MS + typingPauseMs) {
                gap = null
                moveForward()
            }
        }
    }

    private fun moveForward() {
        index++
        repeat = 1
        if (index < sentences.size) speakCurrent() else finishOrWait()
        publish()
    }

    private fun jump(target: Int) {
        if (sentences.isEmpty() || phase == ReaderPhase.IDLE) return
        gap?.cancel()
        gap = null
        if (target >= sentences.size) {
            if (speaking) {
                speaking = false
                speaker.stop()
            }
            index = sentences.size
            repeat = 1
            finishOrWait()
            publish()
            return
        }
        index = target.coerceAtLeast(0)
        repeat = 1
        if (phase != ReaderPhase.PAUSED) {
            phase = ReaderPhase.READING
            speakCurrent()
        }
        publish()
    }

    private fun finishOrWait() {
        if (moreComing) {
            phase = ReaderPhase.WAITING
        } else if (phase != ReaderPhase.FINISHED) {
            phase = ReaderPhase.FINISHED
            onFinished()
        }
    }

    private fun speakCurrent() {
        speaking = true
        speaker.speak(sentences[index].text)
        sentences.getOrNull(index + 1)?.let { speaker.prefetch(it.text) }
    }

    private fun halt() {
        gap?.cancel()
        gap = null
        if (speaking) {
            speaking = false
            speaker.stop()
        }
    }

    private fun publishSentences() {
        val snapshot = sentences.toList()
        board.update { it.copy(sentences = snapshot) }
    }

    private fun publish() {
        val shown = index.coerceAtMost(sentences.size)
        val total = if (sentences.getOrNull(shown)?.kind == SentenceKind.NOTE) 1 else settings().repeats
        board.update { it.copy(phase = phase, index = shown, repeat = repeat, repeats = total) }
    }

    companion object {
        const val REPEAT_GAP_MS = 1_200L
        const val SENTENCE_GAP_MS = 800L
    }
}
