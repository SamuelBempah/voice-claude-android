package com.voiceclaude.app

const val DEFAULT_TRIGGER = "go ahead"
const val ADVANCE_WORD = "next"

/** Inexpensive OpenRouter models offered as one-tap presets; any model ID can be typed instead. */
val MODEL_PRESETS: List<Pair<String, String>> = listOf(
    "GPT-4o mini" to "openai/gpt-4o-mini",
    "Gemini 2.0 Flash" to "google/gemini-2.0-flash-001",
    "Claude 3.5 Haiku" to "anthropic/claude-3.5-haiku",
    "Llama 3.3 70B" to "meta-llama/llama-3.3-70b-instruct",
)

const val DEFAULT_MODEL = "openai/gpt-4o-mini"

data class AssistantSettings(
    val apiKey: String,
    val trigger: String,
    val model: String,
    val speechRate: Float,
    val codingMode: Boolean,
) {
    /** The trigger phrase actually used: the custom one, or the default when the field is blank. */
    val effectiveTrigger: String get() = trigger.trim().ifEmpty { DEFAULT_TRIGGER }

    /** The OpenRouter model ID actually used: the typed one, or the default when blank. */
    val effectiveModel: String get() = model.trim().ifEmpty { DEFAULT_MODEL }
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
