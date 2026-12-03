package com.voiceclaude.app

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Minimal client for the Anthropic Messages API. */
class ClaudeClient(
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build(),
    private val endpoint: String = ENDPOINT,
) : ChatBackend {

    override suspend fun ask(transcript: String, settings: AssistantSettings): String {
        if (settings.apiKey.isBlank()) {
            throw AssistantException("No API key is set. Open the app and enter your Anthropic key.")
        }
        val payload = JSONObject()
            .put("model", settings.model.id)
            .put("max_tokens", MAX_TOKENS)
            .put("system", systemPrompt(settings.codingMode))
            .put(
                "messages",
                JSONArray().put(JSONObject().put("role", "user").put("content", transcript)),
            )
        val request = Request.Builder()
            .url(endpoint)
            .header("x-api-key", settings.apiKey)
            .header("anthropic-version", API_VERSION)
            .header("content-type", "application/json")
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        return suspendCancellableCoroutine { cont ->
            val call = http.newCall(request)
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) {
                        cont.resumeWithException(AssistantException("Could not reach Claude. Check your connection."))
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    val outcome = response.use { parse(it) }
                    if (!cont.isActive) return
                    outcome.fold(
                        onSuccess = { cont.resume(it) },
                        onFailure = { cont.resumeWithException(it) },
                    )
                }
            })
        }
    }

    private fun parse(response: Response): Result<String> {
        val raw = try {
            response.body?.string().orEmpty()
        } catch (e: IOException) {
            return Result.failure(AssistantException("Connection to Claude was interrupted."))
        }
        if (!response.isSuccessful) {
            return Result.failure(AssistantException(describeHttpError(response.code, raw)))
        }
        return try {
            val content = JSONObject(raw).getJSONArray("content")
            val text = buildString {
                for (i in 0 until content.length()) {
                    val block = content.getJSONObject(i)
                    if (block.optString("type") == "text") append(block.optString("text"))
                }
            }
            Result.success(text)
        } catch (e: JSONException) {
            Result.failure(AssistantException("Claude sent a reply I could not read."))
        }
    }

    private fun describeHttpError(code: Int, body: String): String {
        val detail = try {
            JSONObject(body).optJSONObject("error")?.optString("message").orEmpty()
        } catch (e: JSONException) {
            ""
        }
        return when (code) {
            401, 403 -> "Claude rejected the API key."
            404 -> "Claude model not found. Pick another model."
            429 -> "Claude is rate limiting requests. Try again shortly."
            500, 502, 503, 504, 529 -> "Claude is overloaded right now. Try again."
            else -> if (detail.isNotBlank()) "Claude error $code: ${detail.take(120)}" else "Claude error $code."
        }
    }

    companion object {
        const val ENDPOINT = "https://api.anthropic.com/v1/messages"
        const val API_VERSION = "2023-06-01"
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
