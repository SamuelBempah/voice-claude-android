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

/** Minimal client for the OpenRouter chat completions API (OpenAI-compatible). */
class OpenRouterClient(
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build(),
    private val endpoint: String = ENDPOINT,
) : ChatBackend {

    override suspend fun ask(transcript: String, settings: AssistantSettings): String {
        if (settings.apiKey.isBlank()) {
            throw AssistantException("No API key is set. Open the app and enter your OpenRouter key.")
        }
        val payload = JSONObject()
            .put("model", settings.effectiveModel)
            .put("max_tokens", MAX_TOKENS)
            .put(
                "messages",
                JSONArray()
                    .put(JSONObject().put("role", "system").put("content", systemPrompt(settings.codingMode)))
                    .put(JSONObject().put("role", "user").put("content", transcript)),
            )
        val request = Request.Builder()
            .url(endpoint)
            .header("Authorization", "Bearer ${settings.apiKey}")
            .header("X-Title", "Voice Claude")
            .header("content-type", "application/json")
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        return suspendCancellableCoroutine { cont ->
            val call = http.newCall(request)
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) {
                        cont.resumeWithException(AssistantException("Could not reach OpenRouter. Check your connection."))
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
            return Result.failure(AssistantException("Connection to OpenRouter was interrupted."))
        }
        if (!response.isSuccessful) {
            return Result.failure(AssistantException(describeHttpError(response.code, raw)))
        }
        return try {
            val root = JSONObject(raw)
            val choices = root.optJSONArray("choices")
            if (choices == null || choices.length() == 0) {
                // OpenRouter can report upstream failures with HTTP 200 and an "error" object.
                val detail = root.optJSONObject("error")?.optString("message").orEmpty()
                val message = if (detail.isNotBlank()) "OpenRouter error: ${detail.take(120)}" else "The model returned no answer."
                return Result.failure(AssistantException(message))
            }
            val content = choices.getJSONObject(0).optJSONObject("message")?.opt("content")
            Result.success(if (content is String) content else "")
        } catch (e: JSONException) {
            Result.failure(AssistantException("OpenRouter sent a reply I could not read."))
        }
    }

    private fun describeHttpError(code: Int, body: String): String {
        val detail = try {
            JSONObject(body).optJSONObject("error")?.optString("message").orEmpty()
        } catch (e: JSONException) {
            ""
        }
        return when (code) {
            401 -> "OpenRouter rejected the API key."
            402 -> "Your OpenRouter credits have run out."
            403 -> "That request was blocked by OpenRouter moderation or key limits."
            404 -> "That model was not found on OpenRouter. Check the model name."
            408 -> "OpenRouter timed out. Try again."
            429 -> "OpenRouter is rate limiting requests. Try again shortly."
            502, 503 -> "The model provider is unavailable right now. Try again."
            else -> if (detail.isNotBlank()) "OpenRouter error $code: ${detail.take(120)}" else "OpenRouter error $code."
        }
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
