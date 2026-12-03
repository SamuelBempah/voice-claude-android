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
const val DEFAULT_TRANSCRIPTION_MODEL = "openai/whisper-large-v3"
const val DEFAULT_LANGUAGE = "en"

/** Where speech is turned into text. */
enum class SpeechEngine {
    /** Audio is captured here and transcribed by a speech model on OpenRouter (hears whispers). */
    CLOUD,

    /** Android's built-in recogniser: free, but it ignores quiet speech. */
    PHONE;

    companion object {
        fun fromName(name: String?): SpeechEngine = values().firstOrNull { it.name == name } ?: CLOUD
    }
}

data class AssistantSettings(
    val apiKey: String,
    val trigger: String,
    val model: String,
    val speechRate: Float,
    val codingMode: Boolean,
    val speechEngine: SpeechEngine = SpeechEngine.CLOUD,
    val transcriptionModel: String = DEFAULT_TRANSCRIPTION_MODEL,
    val language: String = DEFAULT_LANGUAGE,
) {
    /** The trigger phrase actually used: the custom one, or the default when the field is blank. */
    val effectiveTrigger: String get() = trigger.trim().ifEmpty { DEFAULT_TRIGGER }

    /** The OpenRouter model ID actually used: the typed one, or the default when blank. */
    val effectiveModel: String get() = model.trim().ifEmpty { DEFAULT_MODEL }

    /** The OpenRouter speech-to-text model actually used. */
    val effectiveTranscriptionModel: String
        get() = transcriptionModel.trim().ifEmpty { DEFAULT_TRANSCRIPTION_MODEL }
}

/** Failure whose message is safe and short enough to be spoken to the user. */
class AssistantException(message: String) : Exception(message)

/** Sends a transcript to a language model and returns the raw reply text. */
interface ChatBackend {
    suspend fun ask(transcript: String, settings: AssistantSettings): String
}

/** Turns a WAV recording into text. */
interface Transcriber {
    suspend fun transcribe(wav: ByteArray, settings: AssistantSettings): String
}

/** Speaks text aloud (replacing anything currently being spoken). */
interface Speaker {
    fun speak(text: String)

    /** Cuts off anything being spoken, silently (no completion callback). */
    fun stop() = Unit

    /** Hints that [text] will be spoken soon so it can be prepared in advance. */
    fun prefetch(text: String) = Unit
}

/** What a sentence is for, which decides how it is read. */
enum class SentenceKind {
    /** Ordinary text: repeated, then a typing pause. */
    TEXT,

    /** One line of code to type along with: repeated, then a typing pause. */
    CODE,

    /** Narration such as an announcement or an explanation: read once, no typing pause. */
    NOTE,
}

data class Sentence(val text: String, val kind: SentenceKind = SentenceKind.TEXT)

/** How text should be phrased for listening. */
data class PhraseOptions(
    /** Read ordinary punctuation and symbols aloud (code is always read symbol by symbol). */
    val spellSymbols: Boolean = false,
    /** Follow each code snippet with a plain-English explanation. */
    val explainCode: Boolean = true,
)

/** Rewrites text into short sentences that sound right when read aloud. */
interface Phraser {
    suspend fun phrase(text: String, settings: AssistantSettings, options: PhraseOptions): List<Sentence>
}

const val DEFAULT_VOICE_MODEL = "hexgrad/kokoro-82m"
const val DEFAULT_VOICE = "af_heart"

/** One-tap voice choices; any model and voice ID can be typed instead. */
val VOICE_PRESETS: List<Pair<String, VoiceConfig>> = listOf(
    "Heart (US woman)" to VoiceConfig("hexgrad/kokoro-82m", "af_heart"),
    "Bella (US woman)" to VoiceConfig("hexgrad/kokoro-82m", "af_bella"),
    "Michael (US man)" to VoiceConfig("hexgrad/kokoro-82m", "am_michael"),
    "Emma (UK woman)" to VoiceConfig("hexgrad/kokoro-82m", "bf_emma"),
)

/** Which voice reads the text aloud. */
enum class VoiceEngine {
    /** A natural neural voice generated through OpenRouter. */
    CLOUD,

    /** Android's built-in text-to-speech: free and offline, but robotic. */
    PHONE;

    companion object {
        fun fromName(name: String?): VoiceEngine = values().firstOrNull { it.name == name } ?: CLOUD
    }
}

/** A text-to-speech model and one of its voices. */
data class VoiceConfig(val model: String, val voice: String) {
    val effectiveModel: String get() = model.trim().ifEmpty { DEFAULT_VOICE_MODEL }
    val effectiveVoice: String get() = voice.trim().ifEmpty { DEFAULT_VOICE }
}

/** Turns text into spoken audio (MP3 bytes). */
interface SpeechSynthesizer {
    suspend fun synthesize(text: String, config: VoiceConfig, apiKey: String): ByteArray
}

/** Settings for the read-aloud feature. */
data class ReaderSettings(
    val repeats: Int = 3,
    val rate: Float = 0.75f,
    val pauseSeconds: Int = 2,
    val aiPhrasing: Boolean = true,
    val explainCode: Boolean = true,
    val voiceEngine: VoiceEngine = VoiceEngine.CLOUD,
    val voiceModel: String = DEFAULT_VOICE_MODEL,
    val voice: String = DEFAULT_VOICE,
) {
    val voiceConfig: VoiceConfig get() = VoiceConfig(voiceModel, voice)

    companion object {
        const val MAX_REPEATS = 3
        const val MIN_RATE = 0.5f
        const val MAX_RATE = 1.2f
        const val MAX_PAUSE_SECONDS = 8
    }
}
