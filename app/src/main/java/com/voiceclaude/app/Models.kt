package com.voiceclaude.app

const val DEFAULT_TRIGGER = "go ahead"
const val ADVANCE_WORD = "next"

enum class ClaudeModel(val id: String, val label: String) {
    HAIKU("claude-haiku-4-5-20251001", "Haiku 4.5"),
    SONNET("claude-sonnet-4-20250514", "Sonnet 4");

    companion object {
        fun fromName(name: String?): ClaudeModel = values().firstOrNull { it.name == name } ?: HAIKU
    }
}

data class AssistantSettings(
    val apiKey: String,
    val trigger: String,
    val model: ClaudeModel,
    val speechRate: Float,
    val codingMode: Boolean,
) {
    /** The trigger phrase actually used: the custom one, or the default when the field is blank. */
    val effectiveTrigger: String get() = trigger.trim().ifEmpty { DEFAULT_TRIGGER }
}

/** Failure whose message is safe and short enough to be spoken to the user. */
class AssistantException(message: String) : Exception(message)

/** Sends a transcript to a language model and returns the raw reply text. */
interface ChatBackend {
    suspend fun ask(transcript: String, settings: AssistantSettings): String
}

/** Speaks text aloud (replacing anything currently being spoken). */
interface Speaker {
    fun speak(text: String)
}
