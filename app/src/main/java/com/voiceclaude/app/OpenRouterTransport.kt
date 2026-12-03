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
import org.json.JSONException
import org.json.JSONObject

/** Posts JSON to OpenRouter and turns every failure into a short, speakable [AssistantException]. */
class OpenRouterTransport(
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build(),
) {
    /** A successful response body together with its Content-Type header. */
    class RawResponse(val bytes: ByteArray, val contentType: String?)

    suspend fun postJson(url: String, apiKey: String, payload: JSONObject): JSONObject {
        val raw = postForBody(url, apiKey, payload)
        return try {
            JSONObject(String(raw.bytes, Charsets.UTF_8))
        } catch (e: JSONException) {
            throw AssistantException("OpenRouter sent a reply I could not read.")
        }
    }

    /** Posts [payload] as JSON and returns the raw body of a 2xx response; other statuses throw. */
    suspend fun postForBody(url: String, apiKey: String, payload: JSONObject): RawResponse {
        if (apiKey.isBlank()) {
            throw AssistantException("No API key is set. Open the app and enter your OpenRouter key.")
        }
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $apiKey")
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
                    val outcome = response.use { read(it) }
                    if (!cont.isActive) return
                    outcome.fold(
                        onSuccess = { cont.resume(it) },
                        onFailure = { cont.resumeWithException(it) },
                    )
                }
            })
        }
    }

    private fun read(response: Response): Result<RawResponse> {
        val bytes = try {
            response.body?.bytes() ?: ByteArray(0)
        } catch (e: IOException) {
            return Result.failure(AssistantException("Connection to OpenRouter was interrupted."))
        }
        if (!response.isSuccessful) {
            return Result.failure(AssistantException(describeHttpError(response.code, String(bytes, Charsets.UTF_8))))
        }
        return Result.success(RawResponse(bytes, response.header("Content-Type")))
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
            413 -> "That recording was too large to send."
            429 -> "OpenRouter is rate limiting requests. Try again shortly."
            502, 503 -> "The model provider is unavailable right now. Try again."
            else -> if (detail.isNotBlank()) "OpenRouter error $code: ${detail.take(120)}" else "OpenRouter error $code."
        }
    }
}
