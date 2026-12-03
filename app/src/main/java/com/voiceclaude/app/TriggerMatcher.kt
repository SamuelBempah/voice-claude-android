package com.voiceclaude.app

/** Helpers for finding spoken command phrases inside recognised text. */
object TriggerMatcher {
    private const val LETTER_OR_DIGIT = "\\p{L}\\p{N}"
    private val WORD_SPLIT = Regex("[^$LETTER_OR_DIGIT']+")
    private val RESET_WORDS = setOf("clear", "reset")

    /** Longest utterance (in words) that is still treated as a "clear"/"reset" command. */
    private const val MAX_RESET_WORDS = 3

    /**
     * Case-insensitive, whole-word regex for [phrase]. Punctuation or spacing between the words
     * is ignored, so "go ahead" matches "Go-ahead" and "go, ahead". Returns null for a blank phrase.
     */
    fun regexFor(phrase: String): Regex? {
        val words = words(phrase)
        if (words.isEmpty()) return null
        val body = words.joinToString("[^$LETTER_OR_DIGIT]+") { Regex.escape(it) }
        return Regex("(?<![$LETTER_OR_DIGIT])$body(?![$LETTER_OR_DIGIT])", RegexOption.IGNORE_CASE)
    }

    fun words(text: String): List<String> =
        text.lowercase().split(WORD_SPLIT).filter { it.isNotEmpty() }

    /**
     * "clear" / "reset" count as a command only in a short utterance (3 words or fewer), so the
     * words are not triggered by ordinary sentences such as "that is not clear to me".
     */
    fun isReset(text: String): Boolean {
        val w = words(text)
        return w.isNotEmpty() && w.size <= MAX_RESET_WORDS && w.any { it in RESET_WORDS }
    }
}
