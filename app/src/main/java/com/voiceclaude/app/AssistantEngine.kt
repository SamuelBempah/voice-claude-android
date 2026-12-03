package com.voiceclaude.app

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * The trigger-word state machine. Not thread-safe: call every method from one thread (the
 * service's main thread).
 *
 *  - State A (listening): final utterances are appended to a rolling 30-second buffer.
 *  - State B (trigger heard, no queue): the buffer is sent to the model, the reply is split on `|||`
 *    into a FIFO queue and the first chunk is spoken.
 *  - State C (queue active): buffering is paused; the trigger or "next" speaks the next chunk.
 *    When the queue empties the engine is back in state A.
 *  - "clear"/"reset" (short utterance) wipes buffer and queue in any state.
 */
class AssistantEngine(
    private val scope: CoroutineScope,
    private val backend: ChatBackend,
    private val speaker: Speaker,
    private val settings: () -> AssistantSettings,
    private val board: StatusBoard,
    private val now: () -> Long = { System.currentTimeMillis() },
) {
    private class Segment(val at: Long, val text: String)

    private val segments = ArrayDeque<Segment>()
    private val queue = ArrayDeque<String>()
    private var busy = false
    private var requestId = 0
    private var job: Job? = null
    private val nextRegex = TriggerMatcher.regexFor(ADVANCE_WORD)

    fun start() {
        board.update { it.copy(running = true) }
        publish()
        board.log("Listening. Say \"${settings().effectiveTrigger}\" or tap your earbud to send.")
    }

    fun stop() {
        requestId++
        job?.cancel()
        job = null
        busy = false
    }

    /** Live (non-final) recognition text, shown in the UI only. */
    fun onPartial(text: String) {
        board.update { it.copy(partial = text) }
    }

    /** Called once per finished recognition result. */
    fun onFinalUtterance(raw: String) {
        board.update { it.copy(partial = "") }
        val text = raw.trim()
        if (text.isEmpty()) return
        prune()

        if (TriggerMatcher.isReset(text)) {
            reset()
            return
        }
        if (busy) {
            board.log("Ignored while waiting for the answer: \"$text\"")
            return
        }
        if (queue.isNotEmpty()) {
            val advance = TriggerMatcher.regexFor(settings().effectiveTrigger)?.containsMatchIn(text) == true ||
                nextRegex?.containsMatchIn(text) == true
            if (advance) advance()
            return
        }

        val match = TriggerMatcher.regexFor(settings().effectiveTrigger)?.find(text)
        if (match == null) {
            segments.addLast(Segment(now(), text))
            publish()
            return
        }
        val before = text.substring(0, match.range.first).trim()
        if (before.isNotEmpty()) segments.addLast(Segment(now(), before))
        submit()
    }

    /** Earbud button: speak the next chunk when a queue exists, otherwise submit the buffer. */
    fun onButton() {
        if (busy) return
        if (queue.isNotEmpty()) advance() else submit()
    }

    /** Drops expired buffer text; call about once a second so the UI stays current. */
    fun tick() {
        if (prune()) publish()
    }

    fun reset() {
        requestId++
        job?.cancel()
        job = null
        busy = false
        queue.clear()
        segments.clear()
        board.log("Reset: buffer and queue cleared.")
        publish()
    }

    private fun submit() {
        prune()
        val transcript = bufferText()
        if (transcript.isBlank()) {
            board.log("Nothing in the buffer to send.")
            publish()
            return
        }
        segments.clear()
        busy = true
        val id = ++requestId
        board.log("Sending: $transcript")
        publish()

        job = scope.launch {
            val result = try {
                Result.success(backend.ask(transcript, settings()))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
            if (id != requestId) return@launch
            busy = false
            result.onSuccess { reply ->
                val chunks = splitChunks(reply)
                if (chunks.isEmpty()) {
                    board.log("The model returned an empty answer.")
                    speaker.speak("The model returned an empty answer.")
                } else {
                    queue.clear()
                    queue.addAll(chunks)
                    board.log("Answer received: ${chunks.size} chunk(s).")
                    advance()
                }
            }.onFailure { error ->
                val message = (error as? AssistantException)?.message ?: "The request failed."
                board.log("Error: $message")
                speaker.speak(message)
            }
            publish()
        }
    }

    private fun advance() {
        if (queue.isEmpty()) return
        val chunk = queue.removeFirst()
        board.log("Chunk (${queue.size} left): $chunk")
        speaker.speak(chunk)
        publish()
    }

    /** Removes buffer entries older than the window. Returns true if anything was removed. */
    private fun prune(): Boolean {
        var removed = false
        val cutoff = now() - WINDOW_MS
        while (segments.isNotEmpty() && segments.first().at < cutoff) {
            segments.removeFirst()
            removed = true
        }
        return removed
    }

    private fun bufferText(): String = segments.joinToString(" ") { it.text }

    private fun publish() {
        val phase = when {
            busy -> "Asking the model…"
            queue.isNotEmpty() -> "Reading answer, ${queue.size} chunk(s) left"
            else -> "Listening"
        }
        val buffer = bufferText()
        val remaining = queue.toList()
        board.update { it.copy(phase = phase, buffer = buffer, queue = remaining) }
    }

    companion object {
        const val WINDOW_MS = 30_000L
        private const val DELIMITER = "|||"

        fun splitChunks(reply: String): List<String> =
            reply.split(DELIMITER).map { it.trim() }.filter { it.isNotEmpty() }
    }
}
