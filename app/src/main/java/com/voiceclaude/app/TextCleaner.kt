package com.voiceclaude.app

/** Light clean-up of raw speech-recognition text before it is buffered and sent to the model. */
object TextCleaner {
    private val FILLERS = setOf("um", "umm", "uh", "uhh", "er", "erm", "hmm", "mm")
    private val CONTRACTIONS = setOf("i'm", "i'll", "i've", "i'd")
    private const val MAX_STUTTER_LENGTH = 4

    fun clean(raw: String, capitalize: Boolean = true): String {
        val words = raw.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        val result = ArrayList<String>(words.size)
        for (word in words) {
            val bare = word.lowercase().trim(',', '.', '!', '?', ';', ':')
            if (bare in FILLERS) continue
            val previous = result.lastOrNull()?.lowercase()?.trim(',', '.', '!', '?', ';', ':')
            if (previous == bare && bare.length <= MAX_STUTTER_LENGTH) continue
            result += when {
                bare == "i" -> "I" + word.substring(1)
                bare in CONTRACTIONS -> "I" + word.substring(1)
                else -> word
            }
        }
        if (result.isEmpty()) return ""
        if (capitalize) result[0] = result[0].replaceFirstChar { it.uppercase() }
        return result.joinToString(" ")
    }
}
