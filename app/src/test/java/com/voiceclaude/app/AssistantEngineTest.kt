package com.voiceclaude.app

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AssistantEngineTest {
    private class FakeBackend(var reply: String = "one|||two|||three") : ChatBackend {
        val requests = mutableListOf<String>()
        var failure: Exception? = null
        override suspend fun ask(transcript: String, settings: AssistantSettings): String {
            requests += transcript
            failure?.let { throw it }
            return reply
        }
    }

    private class FakeSpeaker : Speaker {
        val spoken = mutableListOf<String>()
        override fun speak(text: String) {
            spoken += text
        }
    }

    private val settings = AssistantSettings("key", DEFAULT_TRIGGER, DEFAULT_MODEL, 1f, false)
    private lateinit var backend: FakeBackend
    private lateinit var speaker: FakeSpeaker
    private lateinit var board: StatusBoard
    private lateinit var engine: AssistantEngine
    private var clock = 1_000L
    private var currentSettings = settings

    @Before
    fun setUp() {
        backend = FakeBackend()
        speaker = FakeSpeaker()
        board = StatusBoard()
        clock = 1_000L
        currentSettings = settings
        engine = AssistantEngine(
            scope = CoroutineScope(Job() + Dispatchers.Unconfined),
            backend = backend,
            speaker = speaker,
            settings = { currentSettings },
            board = board,
            now = { clock },
        )
    }

    @Test
    fun triggerSendsBufferedTextAndSpeaksFirstChunk() {
        engine.onFinalUtterance("what is a mutex")
        engine.onFinalUtterance("and how does it differ from a semaphore")
        engine.onFinalUtterance("go ahead")
        assertEquals(listOf("What is a mutex and how does it differ from a semaphore"), backend.requests)
        assertEquals(listOf("one"), speaker.spoken)
        assertEquals(listOf("two", "three"), board.state.value.queue)
        assertEquals("", board.state.value.buffer)
    }

    @Test
    fun textBeforeTriggerInSameUtteranceIsIncluded() {
        engine.onFinalUtterance("explain recursion Go Ahead")
        assertEquals(listOf("Explain recursion"), backend.requests)
    }

    @Test
    fun advancingWalksQueueThenReturnsToListening() {
        engine.onFinalUtterance("question")
        engine.onFinalUtterance("go ahead")
        engine.onFinalUtterance("next")
        engine.onFinalUtterance("go ahead")
        assertEquals(listOf("one", "two", "three"), speaker.spoken)
        assertTrue(board.state.value.queue.isEmpty())
        assertEquals("Listening", board.state.value.phase)
        // Back in state A: speech is buffered again and a trigger sends a new query.
        engine.onFinalUtterance("another question")
        engine.onFinalUtterance("go ahead")
        assertEquals(2, backend.requests.size)
    }

    @Test
    fun speechIsNotBufferedWhileQueueIsActive() {
        engine.onFinalUtterance("question")
        engine.onFinalUtterance("go ahead")
        engine.onFinalUtterance("some meeting chatter")
        assertEquals("", board.state.value.buffer)
        assertEquals(listOf("two", "three"), board.state.value.queue)
    }

    @Test
    fun nextDoesNotTriggerWhileListening() {
        engine.onFinalUtterance("what happens next")
        assertTrue(backend.requests.isEmpty())
        assertEquals("What happens next", board.state.value.buffer)
    }

    @Test
    fun resetClearsQueueAndBuffer() {
        engine.onFinalUtterance("question")
        engine.onFinalUtterance("go ahead")
        engine.onFinalUtterance("reset")
        assertTrue(board.state.value.queue.isEmpty())
        engine.onFinalUtterance("buffered")
        engine.onFinalUtterance("clear")
        assertEquals("", board.state.value.buffer)
    }

    @Test
    fun clearInsideLongSentenceIsNotACommand() {
        engine.onFinalUtterance("that explanation was not clear to me")
        assertEquals("That explanation was not clear to me", board.state.value.buffer)
    }

    @Test
    fun bufferKeepsOnlyLastThirtySeconds() {
        engine.onFinalUtterance("old words")
        clock += 31_000L
        engine.onFinalUtterance("fresh words")
        engine.onFinalUtterance("go ahead")
        assertEquals(listOf("Fresh words"), backend.requests)
    }

    @Test
    fun earbudButtonSubmitsThenAdvances() {
        engine.onFinalUtterance("question")
        engine.onButton()
        engine.onButton()
        assertEquals(listOf("one", "two"), speaker.spoken)
        assertEquals(1, backend.requests.size)
    }

    @Test
    fun emptyBufferDoesNotCallBackend() {
        engine.onFinalUtterance("go ahead")
        engine.onButton()
        assertTrue(backend.requests.isEmpty())
    }

    @Test
    fun failureIsSpokenAndLeavesNoQueue() {
        backend.failure = AssistantException("OpenRouter rejected the API key.")
        engine.onFinalUtterance("question")
        engine.onFinalUtterance("go ahead")
        assertEquals(listOf("OpenRouter rejected the API key."), speaker.spoken)
        assertTrue(board.state.value.queue.isEmpty())
    }

    @Test
    fun customTriggerIsHonoured() {
        currentSettings = settings.copy(trigger = "over to you")
        engine.onFinalUtterance("question")
        engine.onFinalUtterance("go ahead")
        assertTrue(backend.requests.isEmpty())
        engine.onFinalUtterance("Over to you.")
        assertEquals(1, backend.requests.size)
    }

    @Test
    fun everythingHeardIsLoggedAndCorrected() {
        engine.onFinalUtterance("um i think the the server is down")
        val log = board.state.value.log
        assertTrue(log.any { it.contains("Heard: \"um i think the the server is down\"  ->  \"I think the server is down\"") })
        assertEquals("I think the server is down", board.state.value.buffer)
    }

    @Test
    fun misheardTriggerStillFires() {
        for (variant in listOf("go a head", "goahead", "go ahed", "Go-ahead.")) {
            backend.requests.clear()
            engine.reset()
            engine.onFinalUtterance("what is a mutex")
            engine.onFinalUtterance(variant)
            assertEquals("variant '$variant'", listOf("What is a mutex"), backend.requests)
        }
    }

    @Test
    fun unrelatedWordsDoNotFireFuzzyTrigger() {
        engine.onFinalUtterance("the road ahead is long and we go home")
        assertTrue(backend.requests.isEmpty())
    }

    @Test
    fun partialResultEndingWithTriggerFiresImmediately() {
        engine.onFinalUtterance("explain a semaphore")
        assertTrue(!engine.onPartial("go"))
        assertTrue(engine.onPartial("go ahead"))
        assertEquals(listOf("Explain a semaphore"), backend.requests)
    }

    @Test
    fun partialResultWithTriggerMidSentenceIsLeftForTheFinalResult() {
        assertTrue(!engine.onPartial("go ahead and sit down"))
        assertTrue(backend.requests.isEmpty())
    }

    @Test
    fun emptyBufferTellsTheUser() {
        engine.onFinalUtterance("go ahead")
        assertEquals(listOf("Nothing heard yet."), speaker.spoken)
    }

    @Test
    fun splitChunksTrimsAndDropsEmpty() {
        assertEquals(listOf("a", "b"), AssistantEngine.splitChunks(" a ||| b |||  ||| "))
    }
}
