package com.voiceclaude.app

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class OpenRouterClientTest {
    private lateinit var server: MockWebServer
    private lateinit var client: OpenRouterClient
    private val settings = AssistantSettings("sk-or-test", DEFAULT_TRIGGER, "  ", 1f, true)

    @Before
    fun setUp() {
        server = MockWebServer().also { it.start() }
        client = OpenRouterClient(endpoint = server.url("/api/v1/chat/completions").toString())
    }

    @After
    fun tearDown() = server.shutdown()

    @Test
    fun sendsOpenAiStyleRequestAndReturnsReplyText() = runBlocking {
        server.enqueue(
            MockResponse().setBody("""{"choices":[{"message":{"role":"assistant","content":"hi|||there"}}]}"""),
        )
        val reply = client.ask("what is a mutex", settings)
        assertEquals("hi|||there", reply)

        val request = server.takeRequest()
        assertEquals("Bearer sk-or-test", request.getHeader("Authorization"))
        val body = JSONObject(request.body.readUtf8())
        assertEquals(DEFAULT_MODEL, body.getString("model"))
        val messages = body.getJSONArray("messages")
        assertEquals("system", messages.getJSONObject(0).getString("role"))
        assertTrue(messages.getJSONObject(0).getString("content").contains("open curly brace"))
        assertEquals("what is a mutex", messages.getJSONObject(1).getString("content"))
    }

    @Test
    fun customModelIdIsSent() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"ok"}}]}"""))
        client.ask("q", settings.copy(model = "google/gemini-2.0-flash-001"))
        assertEquals("google/gemini-2.0-flash-001", JSONObject(server.takeRequest().body.readUtf8()).getString("model"))
    }

    @Test
    fun outOfCreditsGivesSpokenMessage() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(402).setBody("""{"error":{"message":"Insufficient credits"}}"""))
        try {
            client.ask("q", settings)
            fail("expected failure")
        } catch (e: AssistantException) {
            assertEquals("Your OpenRouter credits have run out.", e.message)
        }
    }

    @Test
    fun errorObjectInsideSuccessResponseIsReported() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"error":{"message":"Provider returned error"}}"""))
        try {
            client.ask("q", settings)
            fail("expected failure")
        } catch (e: AssistantException) {
            assertTrue(e.message!!.contains("Provider returned error"))
        }
    }

    @Test
    fun blankKeyFailsBeforeAnyRequest() = runBlocking {
        try {
            client.ask("q", settings.copy(apiKey = ""))
            fail("expected failure")
        } catch (e: AssistantException) {
            assertEquals(0, server.requestCount)
        }
    }
}
