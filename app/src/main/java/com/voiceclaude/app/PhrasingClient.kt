package com.voiceclaude.app

import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject

/** Asks a chat model on OpenRouter to rewrite text as short, speakable sentences. */
class PhrasingClient(
    private val transport: OpenRouterTransport = OpenRouterTransport(
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build(),
    ),
    private val endpoint: String = OpenRouterClient.ENDPOINT,
) : Phraser {

    override suspend fun phrase(text: String, settings: AssistantSettings): List<String> {
        val payload = JSONObject()
            .put("model", settings.effectiveModel)
            .put("max_tokens", MAX_TOKENS)
            .put("temperature", 0.2)
            .put(
                "messages",
                JSONArray()
                    .put(JSONObject().put("role", "system").put("content", systemPrompt(settings.codingMode)))
                    .put(JSONObject().put("role", "user").put("content", text)),
            )
        val root = transport.postJson(endpoint, settings.apiKey, payload)
        val choices = root.optJSONArray("choices")
        val content = choices?.optJSONObject(0)?.optJSONObject("message")?.opt("content")
        if (content !is String || content.isBlank()) {
            val detail = root.optJSONObject("error")?.optString("message").orEmpty()
            throw AssistantException(
                if (detail.isNotBlank()) "OpenRouter error: ${detail.take(120)}" else "The model returned no text.",
            )
        }
        return parse(content)
    }

    companion object {
        private const val MAX_TOKENS = 4_000

        /** Splits the model's reply on `|||`, then wraps any sentence that is still too long. */
        fun parse(reply: String): List<String> = reply
            .split("|||")
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("```") }
            .flatMap { SentenceSplitter.softWrap(it) }

        private const val BASE =
            "You prepare text for a text-to-speech voice that reads it slowly, one sentence at a " +
                "time, to a listener who types along as they listen. Rewrite the user's text as a " +
                "sequence of short, self-contained, speakable sentences, in the original order.\n" +
                "Rules:\n" +
                "1. Never summarise, skip, reorder or add content, and add no commentary. Keep the " +
                "original wording exactly for ordinary prose; only split it into sentences.\n" +
                "2. Keep each sentence under about 20 words. Split long sentences at natural clause " +
                "boundaries so each piece can be understood on its own.\n" +
                "3. Tables: first say \"Table with N columns: A, B, C.\" then read each row as " +
                "\"Row 1: A is x, B is y, C is z.\" Never read pipes, dashes or grid lines.\n" +
                "4. Lists: say \"Item 1: ...\" for each item. Headings: say \"Heading: ...\".\n" +
                "5. Write numbers, dates, times, currency, units, percentages and abbreviations the " +
                "way they should be spoken.\n" +
                "6. URLs, email addresses and file paths: spell the punctuation as words (dot, slash, at).\n" +
                "7. Code, formulas and commands: read them line by line, naming every symbol.\n"

        private const val SYMBOLS_ON =
            "8. Read punctuation and symbols aloud as words (comma, period, open bracket, underscore) " +
                "everywhere, so the listener can type exactly what they hear.\n"

        private const val SYMBOLS_OFF = "8. Do not read ordinary punctuation aloud.\n"

        private const val FORMAT =
            "Output only the sentences, separated by `|||`, with no numbering, markdown, quotes or preamble."

        fun systemPrompt(spellSymbols: Boolean): String =
            BASE + (if (spellSymbols) SYMBOLS_ON else SYMBOLS_OFF) + FORMAT
    }
}
