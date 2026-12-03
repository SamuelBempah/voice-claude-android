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
