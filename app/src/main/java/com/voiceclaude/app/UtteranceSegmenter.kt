package com.voiceclaude.app

import kotlin.math.max
import kotlin.math.sqrt

/**
 * Cuts a continuous 16-bit mono microphone stream into utterances.
 *
 * Speech is detected relative to a learned background-noise level, with a low absolute floor, so
 * whispers (which are far quieter than normal speech but still louder than the room) are caught.
 * Each utterance includes a short lead-in and ends after a pause. Not thread-safe: feed it from a
 * single thread.
 */
class UtteranceSegmenter(
    private val sampleRate: Int,
    private val onSpeechStart: () -> Unit = {},
    private val onUtterance: (ShortArray) -> Unit,
) {
    private var noiseFloor = INITIAL_NOISE
    private val preRoll = ArrayDeque<ShortArray>()
    private var preRollMs = 0.0
    private var buffer = ShortArray(sampleRate * 4)
    private var length = 0
    private var inSpeech = false
    private var loudRunMs = 0.0
    private var utteranceMs = 0.0
    private var speechMs = 0.0
    private var silenceMs = 0.0
    private var sawQuiet = false

    /** Drops any partial utterance (the learned noise level is kept). */
    fun reset() {
        preRoll.clear()
        preRollMs = 0.0
        length = 0
        inSpeech = false
        loudRunMs = 0.0
        utteranceMs = 0.0
        speechMs = 0.0
        silenceMs = 0.0
        sawQuiet = false
    }

    fun accept(frame: ShortArray) {
        if (frame.isEmpty()) return
        val ms = frame.size * 1000.0 / sampleRate
        val level = rms(frame)
        val loud = level > max(MIN_SPEECH_LEVEL, noiseFloor * SPEECH_RATIO)

        if (!inSpeech) {
            if (!loud) {
                noiseFloor = if (level < noiseFloor) {
                    noiseFloor * 0.9 + level * 0.1
                } else {
                    noiseFloor * 0.995 + level * 0.005
                }
                noiseFloor = noiseFloor.coerceAtLeast(MIN_NOISE)
            }
            preRoll.addLast(frame.copyOf())
            preRollMs += ms
            while (preRollMs > PRE_ROLL_MS && preRoll.size > 1) {
                preRollMs -= preRoll.removeFirst().size * 1000.0 / sampleRate
            }
            if (loud) {
                loudRunMs += ms
                if (loudRunMs >= START_MS) begin()
            } else {
                loudRunMs = 0.0
            }
            return
        }

        append(frame)
        utteranceMs += ms
        if (loud) {
            speechMs += ms
            silenceMs = 0.0
        } else {
            silenceMs += ms
            sawQuiet = true
        }
        if (silenceMs >= HANGOVER_MS) {
            finish()
        } else if (utteranceMs >= MAX_UTTERANCE_MS) {
            if (!sawQuiet) {
                // Never a single quiet frame: steady noise (a fan, traffic), not speech.
                noiseFloor = (level / SPEECH_RATIO).coerceAtLeast(noiseFloor)
                reset()
            } else {
                finish()
            }
        }
    }

    private fun begin() {
        inSpeech = true
        length = 0
        for (f in preRoll) append(f)
        utteranceMs = preRollMs
        speechMs = loudRunMs
        silenceMs = 0.0
        sawQuiet = false
        preRoll.clear()
        preRollMs = 0.0
        onSpeechStart()
    }

    private fun finish() {
        val keep = speechMs >= MIN_SPEECH_MS
        val pcm = if (keep) buffer.copyOf(length) else null
        reset()
        if (pcm != null) onUtterance(pcm)
    }

    private fun append(frame: ShortArray) {
        if (length + frame.size > buffer.size) buffer = buffer.copyOf(max(buffer.size * 2, length + frame.size))
        System.arraycopy(frame, 0, buffer, length, frame.size)
        length += frame.size
    }

    private fun rms(frame: ShortArray): Double {
        var sum = 0.0
        for (s in frame) sum += s.toDouble() * s
        return sqrt(sum / frame.size)
    }

    companion object {
        /** Quietest level (RMS of 16-bit samples) that can count as speech: a close whisper. */
        const val MIN_SPEECH_LEVEL = 45.0
        const val SPEECH_RATIO = 3.0
        private const val INITIAL_NOISE = 25.0
        private const val MIN_NOISE = 3.0
        private const val PRE_ROLL_MS = 300.0
        private const val START_MS = 80.0
        const val HANGOVER_MS = 700.0
        const val MIN_SPEECH_MS = 250.0
        const val MAX_UTTERANCE_MS = 15_000.0
    }
}
