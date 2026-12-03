package com.voiceclaude.app

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/** Settings persisted in [EncryptedSharedPreferences] (the API key never touches disk in clear text). */
class SettingsStore private constructor(context: Context) {
    private val prefs: SharedPreferences = open(context)

    fun load(): AssistantSettings = AssistantSettings(
        apiKey = prefs.getString(KEY_API, "").orEmpty(),
        trigger = prefs.getString(KEY_TRIGGER, DEFAULT_TRIGGER).orEmpty(),
        model = prefs.getString(KEY_MODEL, DEFAULT_MODEL).orEmpty(),
        speechRate = prefs.getFloat(KEY_RATE, 1.0f).coerceIn(MIN_RATE, MAX_RATE),
        codingMode = prefs.getBoolean(KEY_CODING, false),
        speechEngine = SpeechEngine.fromName(prefs.getString(KEY_ENGINE, null)),
        transcriptionModel = prefs.getString(KEY_STT_MODEL, DEFAULT_TRANSCRIPTION_MODEL).orEmpty(),
        language = prefs.getString(KEY_LANGUAGE, DEFAULT_LANGUAGE).orEmpty(),
    )

    fun saveApiKey(value: String) = prefs.edit().putString(KEY_API, value.trim()).apply()
    fun saveTrigger(value: String) = prefs.edit().putString(KEY_TRIGGER, value).apply()
    fun saveModel(value: String) = prefs.edit().putString(KEY_MODEL, value).apply()
    fun saveSpeechRate(value: Float) = prefs.edit().putFloat(KEY_RATE, value.coerceIn(MIN_RATE, MAX_RATE)).apply()
    fun saveCodingMode(value: Boolean) = prefs.edit().putBoolean(KEY_CODING, value).apply()
    fun loadReader(): ReaderSettings = ReaderSettings(
        repeats = prefs.getInt(KEY_READER_REPEATS, 3).coerceIn(1, ReaderSettings.MAX_REPEATS),
        rate = prefs.getFloat(KEY_READER_RATE, 0.75f).coerceIn(ReaderSettings.MIN_RATE, ReaderSettings.MAX_RATE),
        pauseSeconds = prefs.getInt(KEY_READER_PAUSE, 2).coerceIn(0, ReaderSettings.MAX_PAUSE_SECONDS),
        aiPhrasing = prefs.getBoolean(KEY_READER_AI, true),
        explainCode = prefs.getBoolean(KEY_READER_EXPLAIN, true),
        voiceEngine = VoiceEngine.fromName(prefs.getString(KEY_VOICE_ENGINE, null)),
        voiceModel = prefs.getString(KEY_VOICE_MODEL, DEFAULT_VOICE_MODEL).orEmpty(),
        voice = prefs.getString(KEY_VOICE, DEFAULT_VOICE).orEmpty(),
    )

    fun saveReaderRepeats(value: Int) = prefs.edit().putInt(KEY_READER_REPEATS, value).apply()
    fun saveReaderRate(value: Float) = prefs.edit().putFloat(KEY_READER_RATE, value).apply()
    fun saveReaderPause(value: Int) = prefs.edit().putInt(KEY_READER_PAUSE, value).apply()
    fun saveReaderAi(value: Boolean) = prefs.edit().putBoolean(KEY_READER_AI, value).apply()
    fun saveReaderExplainCode(value: Boolean) = prefs.edit().putBoolean(KEY_READER_EXPLAIN, value).apply()
    fun saveVoiceEngine(value: VoiceEngine) = prefs.edit().putString(KEY_VOICE_ENGINE, value.name).apply()
    fun saveVoiceModel(value: String) = prefs.edit().putString(KEY_VOICE_MODEL, value).apply()
    fun saveVoice(value: String) = prefs.edit().putString(KEY_VOICE, value).apply()

    fun saveSpeechEngine(value: SpeechEngine) = prefs.edit().putString(KEY_ENGINE, value.name).apply()
    fun saveTranscriptionModel(value: String) = prefs.edit().putString(KEY_STT_MODEL, value).apply()
    fun saveLanguage(value: String) = prefs.edit().putString(KEY_LANGUAGE, value).apply()

    companion object {
        const val MIN_RATE = 0.7f
        const val MAX_RATE = 1.5f

        private const val FILE = "voice_claude_secure_settings"
        private const val KEY_API = "openrouter_api_key"
        private const val KEY_TRIGGER = "trigger"
        private const val KEY_MODEL = "openrouter_model"
        private const val KEY_RATE = "speech_rate"
        private const val KEY_CODING = "coding_mode"
        private const val KEY_ENGINE = "speech_engine"
        private const val KEY_STT_MODEL = "transcription_model"
        private const val KEY_LANGUAGE = "language"
        private const val KEY_READER_REPEATS = "reader_repeats"
        private const val KEY_READER_RATE = "reader_rate"
        private const val KEY_READER_PAUSE = "reader_pause_seconds"
        private const val KEY_READER_AI = "reader_ai_phrasing"
        private const val KEY_READER_EXPLAIN = "reader_explain_code"
        private const val KEY_VOICE_ENGINE = "reader_voice_engine"
        private const val KEY_VOICE_MODEL = "reader_voice_model"
        private const val KEY_VOICE = "reader_voice"

        @Volatile
        private var instance: SettingsStore? = null

        fun get(context: Context): SettingsStore =
            instance ?: synchronized(this) {
                instance ?: SettingsStore(context.applicationContext).also { instance = it }
            }

        private fun open(context: Context): SharedPreferences = try {
            create(context)
        } catch (e: Exception) {
            // The Keystore key or the file is unreadable (e.g. restored from a device transfer).
            // Start fresh rather than crash; the user just re-enters the API key.
            context.deleteSharedPreferences(FILE)
            create(context)
        }

        private fun create(context: Context): SharedPreferences {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            return EncryptedSharedPreferences.create(
                context,
                FILE,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            )
        }
    }
}
