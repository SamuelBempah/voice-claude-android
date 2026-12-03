package com.voiceclaude.app

import java.util.Base64
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import org.json.JSONObject

/**
 * Speech-to-text through OpenRouter's `/audio/transcriptions` endpoint: a JSON body carrying
 * base64 audio in `input_audio`, answered with `{"text": ...}`.
 */
class TranscriptionClient(
    private val transport: OpenRouterTransport = OpenRouterTransport(
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(45, TimeUnit.SECONDS)
            .build(),
    ),
    private val endpoint: String = ENDPOINT,
) : Transcriber {

    override suspend fun transcribe(wav: ByteArray, settings: AssistantSettings): String {
        val audio = JSONObject()
            .put("data", Base64.getEncoder().encodeToString(wav))
            .put("format", "wav")
        val payload = JSONObject()
            .put("model", settings.effectiveTranscriptionModel)
            .put("input_audio", audio)
        settings.language.trim().takeIf { it.isNotEmpty() }?.let { payload.put("language", it) }

        val root = transport.postJson(endpoint, settings.apiKey, payload)
        root.optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() }?.let {
            throw AssistantException("OpenRouter error: ${it.take(120)}")
        }
        return root.optString("text", "")
    }

    companion object {
        const val ENDPOINT = "https://openrouter.ai/api/v1/audio/transcriptions"
    }
}
