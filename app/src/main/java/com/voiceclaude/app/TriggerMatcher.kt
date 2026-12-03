package com.voiceclaude.app

/** Helpers for finding spoken command phrases inside recognised text. */
object TriggerMatcher {
    private const val LETTER_OR_DIGIT = "\\p{L}\\p{N}"
    private val WORD_SPLIT = Regex("[^$LETTER_OR_DIGIT']+")
    private val TOKEN = Regex("[$LETTER_OR_DIGIT']+")
    private val RESET_WORDS = setOf("clear", "reset")

    /** Longest utterance (in words) that is still treated as a "clear"/"reset" command. */
    private const val MAX_RESET_WORDS = 3

    /** Phrases whose letters total fewer than this are matched exactly, never fuzzily. */
    private const val MIN_FUZZY_LENGTH = 5

    /**
     * Case-insensitive, whole-word regex for [phrase]. Punctuation or spacing between the words
     * is ignored, so "go ahead" matches "Go-ahead" and "go, ahead". Returns null for a blank phrase.
     */
    fun regexFor(phrase: String): Regex? = patternFor(phrase)?.let { Regex(it, RegexOption.IGNORE_CASE) }

    private fun patternFor(phrase: String): String? {
        val words = words(phrase)
        if (words.isEmpty()) return null
        val body = words.joinToString("[^$LETTER_OR_DIGIT]+") { Regex.escape(it) }
        return "(?<![$LETTER_OR_DIGIT])$body(?![$LETTER_OR_DIGIT])"
    }

    fun words(text: String): List<String> =
        text.lowercase().split(WORD_SPLIT).filter { it.isNotEmpty() }

    /**
     * Finds [phrase] in [text] and returns its character range. Tries an exact whole-word match
     * first, then tolerates typical recogniser slips such as "go a head", "goahead" or "go ahed".
     */
    fun find(text: String, phrase: String): IntRange? {
        regexFor(phrase)?.find(text)?.let { return it.range }
        val target = compact(phrase)
        if (target.length < MIN_FUZZY_LENGTH) return null
        val phraseWords = words(phrase).size
        val tokens = TOKEN.findAll(text).toList()
        val tolerance = if (target.length <= 9) 1 else 2
        var best: IntRange? = null
        var bestDistance = Int.MAX_VALUE
        for (start in tokens.indices) {
            for (count in maxOf(1, phraseWords - 1)..phraseWords + 1) {
                val end = start + count - 1
                if (end >= tokens.size) break
                val joined = (start..end).joinToString("") { compact(tokens[it].value) }
                val distance = editDistance(joined, target)
                if (distance <= tolerance && distance < bestDistance) {
                    best = tokens[start].range.first..tokens[end].range.last
                    bestDistance = distance
                }
            }
            if (bestDistance == 0) break
        }
        return best
    }

    /** True when [text] finishes with [phrase] (exact whole-word match, trailing punctuation allowed). */
    fun endsWith(text: String, phrase: String): Boolean {
        val pattern = patternFor(phrase) ?: return false
        return Regex("$pattern[^$LETTER_OR_DIGIT]*$", RegexOption.IGNORE_CASE).containsMatchIn(text)
    }

    /**
     * "clear" / "reset" count as a command only in a short utterance (3 words or fewer), so the
     * words are not triggered by ordinary sentences such as "that is not clear to me".
     */
    fun isReset(text: String): Boolean {
        val w = words(text)
        return w.isNotEmpty() && w.size <= MAX_RESET_WORDS && w.any { it in RESET_WORDS }
    }

    private fun compact(text: String): String = text.lowercase().filter { it.isLetterOrDigit() }

    private fun editDistance(a: String, b: String): Int {
        if (a == b) return 0
        var previous = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val current = IntArray(b.length + 1)
            current[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                current[j] = minOf(current[j - 1] + 1, previous[j] + 1, previous[j - 1] + cost)
            }
            previous = current
        }
        return previous[b.length]
    }
}
