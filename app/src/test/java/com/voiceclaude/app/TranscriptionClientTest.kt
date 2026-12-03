package com.voiceclaude.app

import java.util.Base64
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class TranscriptionClientTest {
    private lateinit var server: MockWebServer
    private lateinit var client: TranscriptionClient
    private val settings = AssistantSettings("sk-or-test", DEFAULT_TRIGGER, DEFAULT_MODEL, 1f, false)

    @Before
    fun setUp() {
        server = MockWebServer().also { it.start() }
        client = TranscriptionClient(endpoint = server.url("/api/v1/audio/transcriptions").toString())
    }

    @After
    fun tearDown() = server.shutdown()

    @Test
    fun sendsBase64WavAndReturnsText() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"text":"go ahead","usage":{"seconds":2}}"""))
        val wav = byteArrayOf(1, 2, 3, 4)
        assertEquals("go ahead", client.transcribe(wav, settings))

        val request = server.takeRequest()
        assertEquals("Bearer sk-or-test", request.getHeader("Authorization"))
        val body = JSONObject(request.body.readUtf8())
        assertEquals(DEFAULT_TRANSCRIPTION_MODEL, body.getString("model"))
        assertEquals("en", body.getString("language"))
        val audio = body.getJSONObject("input_audio")
        assertEquals("wav", audio.getString("format"))
        assertEquals(wav.toList(), Base64.getDecoder().decode(audio.getString("data")).toList())
    }

    @Test
    fun blankLanguageIsOmittedSoTheModelAutoDetects() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"text":"hola"}"""))
        client.transcribe(byteArrayOf(0), settings.copy(language = " ", transcriptionModel = "custom/stt"))
        val body = JSONObject(server.takeRequest().body.readUtf8())
        assertFalse(body.has("language"))
        assertEquals("custom/stt", body.getString("model"))
    }

    @Test
    fun creditsExhaustedIsReported() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(402).setBody("""{"error":{"message":"no credits"}}"""))
        try {
            client.transcribe(byteArrayOf(0), settings)
            fail("expected failure")
        } catch (e: AssistantException) {
            assertEquals("Your OpenRouter credits have run out.", e.message)
        }
    }

    @Test
    fun errorBodyWithSuccessStatusIsReported() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"error":{"message":"model does not support audio"}}"""))
        try {
            client.transcribe(byteArrayOf(0), settings)
            fail("expected failure")
        } catch (e: AssistantException) {
            assertEquals("OpenRouter error: model does not support audio", e.message)
        }
    }
}
