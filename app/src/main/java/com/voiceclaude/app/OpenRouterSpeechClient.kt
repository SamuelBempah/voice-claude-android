package com.voiceclaude.app

import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import org.json.JSONException
import org.json.JSONObject

/** Text-to-speech through OpenRouter's `/audio/speech` endpoint, which answers with raw MP3 bytes. */
class OpenRouterSpeechClient(
    private val transport: OpenRouterTransport = OpenRouterTransport(
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build(),
    ),
    private val endpoint: String = ENDPOINT,
) : SpeechSynthesizer {

    override suspend fun synthesize(text: String, config: VoiceConfig, apiKey: String): ByteArray {
        val payload = JSONObject()
            .put("model", config.effectiveModel)
            .put("input", text)
            .put("voice", config.effectiveVoice)
            .put("response_format", "mp3")
        val raw = transport.postForBody(endpoint, apiKey, payload)
        val looksLikeJson = raw.contentType?.contains("json", ignoreCase = true) == true ||
            raw.bytes.firstOrNull() == '{'.code.toByte()
        if (looksLikeJson) {
            val detail = try {
                JSONObject(String(raw.bytes, Charsets.UTF_8)).optJSONObject("error")?.optString("message").orEmpty()
            } catch (e: JSONException) {
                ""
            }
            throw AssistantException(
                if (detail.isNotBlank()) "OpenRouter error: ${detail.take(120)}" else "The voice service did not return audio.",
            )
        }
        if (raw.bytes.isEmpty()) throw AssistantException("The voice service returned no audio.")
        return raw.bytes
    }

    companion object {
        const val ENDPOINT = "https://openrouter.ai/api/v1/audio/speech"
    }
}
