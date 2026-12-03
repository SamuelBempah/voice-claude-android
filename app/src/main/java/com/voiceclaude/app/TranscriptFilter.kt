package com.voiceclaude.app

/**
 * Removes the non-speech output speech models produce for silence and noise, such as
 * "[BLANK_AUDIO]", "(music)" or the well-known "Thank you." hallucination.
 */
object TranscriptFilter {
    private val BRACKETED = Regex("\\[[^\\]]*]|\\([^)]*\\)|\\*[^*]*\\*")
    private val NOISE_PHRASES = setOf(
        "you", "thank you", "thanks", "thank you very much", "thanks for watching",
        "thank you for watching", "bye", "bye bye", "the end", "uh", "um", "hmm", "mm", "so",
    )

    /** Returns the cleaned transcript, or an empty string when it holds no real speech. */
    fun clean(raw: String): String {
        val withoutMarkers = BRACKETED.replace(raw, " ").trim()
        val normalised = TriggerMatcher.words(withoutMarkers).joinToString(" ")
        if (normalised.isEmpty() || normalised in NOISE_PHRASES) return ""
        return withoutMarkers.replace(Regex("\\s+"), " ")
    }
}
