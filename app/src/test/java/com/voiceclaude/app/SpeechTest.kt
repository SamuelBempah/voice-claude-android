package com.voiceclaude.app

import java.io.File
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class SpeechCacheTest {
    private lateinit var dir: File

    @Before
    fun setUp() {
        dir = createTempDir("speech-cache")
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    @Test
    fun keyDependsOnModelVoiceAndText() {
        val cache = SpeechCache(dir)
        val base = cache.key("m", "v", "hello")
        assertEquals(base, cache.key("m", "v", "hello"))
        assertNotEquals(base, cache.key("m2", "v", "hello"))
        assertNotEquals(base, cache.key("m", "v2", "hello"))
        assertNotEquals(base, cache.key("m", "v", "hello!"))
        assertNotEquals(cache.key("ab", "c", "t"), cache.key("a", "bc", "t"))
    }

    @Test
    fun storedAudioIsReturnedAndMissingIsNull() {
        val cache = SpeechCache(dir)
        val key = cache.key("m", "v", "hello")
        assertNull(cache.get(key))
        cache.put(key, byteArrayOf(1, 2, 3))
        assertArrayEquals(byteArrayOf(1, 2, 3), cache.get(key)!!.readBytes())
    }

    @Test
    fun oldestFilesAreDeletedWhenOverTheLimit() {
        val cache = SpeechCache(dir, maxBytes = 25)
        val a = cache.put("a", ByteArray(10))
        a.setLastModified(1_000)
        val b = cache.put("b", ByteArray(10))
        b.setLastModified(2_000)
        cache.put("c", ByteArray(10)) // total 30 > 25: the oldest goes
        assertNull(cache.get("a"))
        assertNotNull(cache.get("b"))
        assertNotNull(cache.get("c"))
    }
}

class OpenRouterSpeechClientTest {
    private lateinit var server: MockWebServer
    private lateinit var client: OpenRouterSpeechClient

    @Before
    fun setUp() {
        server = MockWebServer().also { it.start() }
        client = OpenRouterSpeechClient(endpoint = server.url("/api/v1/audio/speech").toString())
    }

    @After
    fun tearDown() = server.shutdown()

    @Test
    fun sendsTheDocumentedRequestAndReturnsAudioBytes() = runBlocking {
        val mp3 = byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0x00, 1, 2, 3)
        server.enqueue(MockResponse().setHeader("Content-Type", "audio/mpeg").setBody(Buffer().write(mp3)))
        val out = client.synthesize("Hello there.", VoiceConfig("", " "), "sk-or-test")
        assertArrayEquals(mp3, out)

        val request = server.takeRequest()
        assertEquals("Bearer sk-or-test", request.getHeader("Authorization"))
        val body = JSONObject(request.body.readUtf8())
        assertEquals(DEFAULT_VOICE_MODEL, body.getString("model"))
        assertEquals(DEFAULT_VOICE, body.getString("voice"))
        assertEquals("Hello there.", body.getString("input"))
        assertEquals("mp3", body.getString("response_format"))
    }

    @Test
    fun customModelAndVoiceAreSent() = runBlocking {
        server.enqueue(MockResponse().setHeader("Content-Type", "audio/mpeg").setBody(Buffer().write(byteArrayOf(1))))
        client.synthesize("x", VoiceConfig("some/model", "voice-1"), "k")
        val body = JSONObject(server.takeRequest().body.readUtf8())
        assertEquals("some/model", body.getString("model"))
        assertEquals("voice-1", body.getString("voice"))
    }

    @Test
    fun jsonErrorInsideASuccessResponseIsReported() = runBlocking {
        server.enqueue(
            MockResponse().setHeader("Content-Type", "application/json")
                .setBody("""{"error":{"message":"voice not found"}}"""),
        )
        try {
            client.synthesize("x", VoiceConfig("m", "bad"), "k")
            fail("expected failure")
        } catch (e: AssistantException) {
            assertEquals("OpenRouter error: voice not found", e.message)
        }
    }

    @Test
    fun httpErrorsGetSpokenMessages() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(402).setBody("""{"error":{"message":"credits"}}"""))
        try {
            client.synthesize("x", VoiceConfig("m", "v"), "k")
            fail("expected failure")
        } catch (e: AssistantException) {
            assertEquals("Your OpenRouter credits have run out.", e.message)
        }
    }

    @Test
    fun emptyAudioIsAnError() = runBlocking {
        server.enqueue(MockResponse().setHeader("Content-Type", "audio/mpeg"))
        try {
            client.synthesize("x", VoiceConfig("m", "v"), "k")
            fail("expected failure")
        } catch (e: AssistantException) {
            assertTrue(e.message!!.contains("no audio"))
        }
    }
}
