package com.voiceclaude.app

import org.json.JSONArray
import org.json.JSONObject

/** Chat client for OpenRouter's OpenAI-compatible chat completions API. */
class OpenRouterClient(
    private val transport: OpenRouterTransport = OpenRouterTransport(),
    private val endpoint: String = ENDPOINT,
) : ChatBackend {

    override suspend fun ask(transcript: String, settings: AssistantSettings): String {
        val payload = JSONObject()
            .put("model", settings.effectiveModel)
            .put("max_tokens", MAX_TOKENS)
            .put(
                "messages",
                JSONArray()
                    .put(JSONObject().put("role", "system").put("content", systemPrompt(settings.codingMode)))
                    .put(JSONObject().put("role", "user").put("content", transcript)),
            )
        val root = transport.postJson(endpoint, settings.apiKey, payload)
        val choices = root.optJSONArray("choices")
        if (choices == null || choices.length() == 0) {
            // OpenRouter can report upstream failures with HTTP 200 and an "error" object.
            val detail = root.optJSONObject("error")?.optString("message").orEmpty()
            throw AssistantException(
                if (detail.isNotBlank()) "OpenRouter error: ${detail.take(120)}" else "The model returned no answer.",
            )
        }
        val content = choices.getJSONObject(0).optJSONObject("message")?.opt("content")
        return if (content is String) content else ""
    }

    companion object {
        const val ENDPOINT = "https://openrouter.ai/api/v1/chat/completions"
        private const val MAX_TOKENS = 1024

        private const val BASE_PROMPT =
            "Respond concisely for spoken earbud playback. Break your answer or code into short, " +
                "self-contained chunks (maximum 2 short sentences or 1–2 lines of code per chunk) " +
                "separated by `|||`. Output only the chunks and the separators, with no preamble, " +
                "markdown or numbering. The input is a raw speech transcript, so tolerate " +
                "recognition errors and answer the most likely question."

        private const val CODING_ON =
            " Coding Mode is active: convert code symbols into clear spoken words (e.g. `{` -> " +
                "'open curly brace', `_` -> 'underscore', `;` -> 'semicolon') so the listener can " +
                "type it easily while listening."

        private const val CODING_OFF = " Coding Mode is off: speak naturally and avoid reading out punctuation."

        fun systemPrompt(codingMode: Boolean): String = BASE_PROMPT + if (codingMode) CODING_ON else CODING_OFF
    }
}
