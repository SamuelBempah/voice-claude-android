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

    override suspend fun phrase(text: String, settings: AssistantSettings, options: PhraseOptions): List<Sentence> {
        val payload = JSONObject()
            .put("model", settings.effectiveModel)
            .put("max_tokens", MAX_TOKENS)
            .put("temperature", 0.2)
            .put(
                "messages",
                JSONArray()
                    .put(JSONObject().put("role", "system").put("content", systemPrompt(options)))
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
        private val TAG = Regex("^\\s*\\[(code|note|explain|explanation)]\\s*", RegexOption.IGNORE_CASE)

        /**
         * Splits the model's reply on `|||` and reads the optional `[code]` / `[note]` tags. Long
         * prose sentences are wrapped; code lines are left exactly as spoken.
         */
        fun parse(reply: String): List<Sentence> = reply
            .split("|||")
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("```") }
            .flatMap { item ->
                val tag = TAG.find(item)
                val kind = when (tag?.groupValues?.get(1)?.lowercase()) {
                    "code" -> SentenceKind.CODE
                    "note", "explain", "explanation" -> SentenceKind.NOTE
                    else -> SentenceKind.TEXT
                }
                val body = if (tag != null) item.substring(tag.range.last + 1).trim() else item
                when {
                    body.isEmpty() -> emptyList()
                    kind == SentenceKind.CODE -> listOf(Sentence(body, kind))
                    else -> SentenceSplitter.softWrap(body).map { Sentence(it, kind) }
                }
            }

        private const val BASE =
            "You prepare text for a text-to-speech voice that reads it slowly, one sentence at a " +
                "time, to a listener who types along as they listen. Rewrite the user's text as a " +
                "sequence of short, self-contained, speakable sentences, in the original order.\n" +
                "Rules:\n" +
                "1. Never summarise, skip, reorder or add content (apart from the code announcements " +
                "and explanations described below), and add no other commentary. Keep the original " +
                "wording exactly for ordinary prose; only split it into sentences.\n" +
                "2. Keep each sentence under about 20 words. Split long sentences at natural clause " +
                "boundaries so each piece can be understood on its own.\n" +
                "3. Tables: first say \"Table with N columns: A, B, C.\" then read each row as " +
                "\"Row 1: A is x, B is y, C is z.\" Never read pipes, dashes or grid lines.\n" +
                "4. Lists: say \"Item 1: ...\" for each item. Headings: say \"Heading: ...\".\n" +
                "5. Write numbers, dates, times, currency, units, percentages and abbreviations the " +
                "way they should be spoken.\n" +
                "6. URLs, email addresses and file paths: spell the punctuation as words (dot, slash, at).\n" +
                "7. Code: the text may contain code, fenced with ``` or not. For each snippet, output " +
                "in this order, tagging every item with a bracketed tag at its start:\n" +
                "   a. [note]Code snippet in LANGUAGE.   (omit \"in LANGUAGE\" if unknown)\n" +
                "   b. One [code] item per source line, so the listener can type it exactly. Start an " +
                "indented line with \"indent N,\" where N is its nesting level, and say \"blank line\" " +
                "for an empty line. Name every symbol and punctuation mark (open parenthesis, close " +
                "bracket, colon, equals equals, underscore, quote, semicolon). Say digits as written. " +
                "Say identifiers with their capitalisation: \"camel case get user name\", \"pascal case " +
                "user service\", \"snake case max retries\", \"all caps max retries\", \"capital user\". " +
                "Keep text inside string literals exactly as written. Never say \"new line\" and " +
                "never skip a line.\n" +
                "   c. [note]End of snippet.\n"

        private const val EXPLAIN_ON =
            "   d. Then 2 to 5 short plain-English [note] sentences explaining what the snippet does " +
                "and why, the first beginning \"Explanation:\". Do not read the code again.\n"

        private const val EXPLAIN_OFF = "   d. Do not explain the code.\n"

        private const val SYMBOLS_ON =
            "8. Read ordinary punctuation and symbols in prose aloud as words (comma, period, open " +
                "bracket, underscore), so the listener can type exactly what they hear.\n"

        private const val SYMBOLS_OFF = "8. Do not read ordinary punctuation in prose aloud.\n"

        private const val FORMAT =
            "Everything that is not code or an announcement or explanation has no tag. Output only " +
                "the items, separated by `|||`, with no numbering, markdown, quotes or preamble."

        fun systemPrompt(options: PhraseOptions): String =
            BASE + (if (options.explainCode) EXPLAIN_ON else EXPLAIN_OFF) +
                (if (options.spellSymbols) SYMBOLS_ON else SYMBOLS_OFF) + FORMAT
    }
}
