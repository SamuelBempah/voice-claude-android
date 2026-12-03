package com.voiceclaude.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Virtual clock: actions run only when [advance] moves time past their due time. */
class FakeScheduler : Scheduler {
    private class Task(val at: Long, val action: () -> Unit) {
        var cancelled = false
    }

    private val tasks = mutableListOf<Task>()
    var now = 0L
        private set

    override fun schedule(delayMs: Long, action: () -> Unit): Cancelable {
        val task = Task(now + delayMs, action)
        tasks += task
        return Cancelable { task.cancelled = true }
    }

    fun advance(ms: Long) {
        val target = now + ms
        while (true) {
            val due = tasks.filter { !it.cancelled && it.at <= target }.minByOrNull { it.at } ?: break
            tasks.remove(due)
            now = due.at
            due.action()
        }
        now = target
    }
}

class ReaderEngineTest {
    private class FakeSpeaker : Speaker {
        val spoken = mutableListOf<String>()
        val prefetched = mutableListOf<String>()
        var stops = 0
        override fun prefetch(text: String) {
            prefetched += text
        }

        override fun speak(text: String) {
            spoken += text
        }

        override fun stop() {
            stops++
        }
    }

    private lateinit var speaker: FakeSpeaker
    private lateinit var scheduler: FakeScheduler
    private lateinit var board: ReaderBoard
    private lateinit var engine: ReaderEngine
    private var config = ReaderSettings(repeats = 3, pauseSeconds = 2)
    private var finished = 0

    @Before
    fun setUp() {
        speaker = FakeSpeaker()
        scheduler = FakeScheduler()
        board = ReaderBoard()
        config = ReaderSettings(repeats = 3, pauseSeconds = 2)
        finished = 0
        engine = ReaderEngine(speaker, scheduler, board, { config }, { finished++ })
    }

    /** Finishes the current utterance and lets the following gap elapse. */
    private fun finishUtteranceAndWait(ms: Long) {
        engine.onSpeechDone()
        scheduler.advance(ms)
    }

    private fun sentences(vararg t: String) = t.map { Sentence(it) }

    @Test
    fun notesAreReadOnceWithoutATypingPause() {
        engine.start(listOf(Sentence("Note.", SentenceKind.NOTE), Sentence("Next.")), moreComing = false)
        assertEquals(listOf("Note."), speaker.spoken)
        finishUtteranceAndWait(1_000)
        assertEquals(listOf("Note.", "Next."), speaker.spoken)
    }

    @Test
    fun eachSentenceIsReadThreeTimesThenTheNextOne() {
        engine.start(sentences("One.", "Two."), moreComing = false)
        assertEquals(listOf("One."), speaker.spoken)
        finishUtteranceAndWait(ReaderEngine.REPEAT_GAP_MS)
        finishUtteranceAndWait(ReaderEngine.REPEAT_GAP_MS)
        assertEquals(listOf("One.", "One.", "One."), speaker.spoken)
        // After the third repeat: sentence gap plus the 2 s typing pause.
        finishUtteranceAndWait(ReaderEngine.SENTENCE_GAP_MS + 2_000)
        assertEquals("Two.", speaker.spoken.last())
        assertEquals(1, board.state.value.index)
        assertEquals(1, board.state.value.repeat)
    }

    @Test
    fun nextSentenceIsPrefetchedWhileTheCurrentOneIsSpoken() {
        engine.start(sentences("One.", "Two.", "Three."), moreComing = false)
        assertEquals(listOf("Two."), speaker.prefetched)
        engine.next()
        assertEquals("Three.", speaker.prefetched.last())
        engine.next()
        assertEquals(2, speaker.prefetched.size) // nothing after the last sentence
    }

    @Test
    fun nothingIsSpokenBeforeTheGapHasElapsed() {
        engine.start(sentences("One."), moreComing = false)
        engine.onSpeechDone()
        scheduler.advance(ReaderEngine.REPEAT_GAP_MS - 1)
        assertEquals(1, speaker.spoken.size)
        scheduler.advance(1)
        assertEquals(2, speaker.spoken.size)
    }

    @Test
    fun repeatCountSettingIsHonoured() {
        config = config.copy(repeats = 1, pauseSeconds = 0)
        engine.start(sentences("One.", "Two."), moreComing = false)
        finishUtteranceAndWait(ReaderEngine.SENTENCE_GAP_MS)
        assertEquals(listOf("One.", "Two."), speaker.spoken)
    }

    @Test
    fun finishesAfterTheLastSentenceAndReportsOnce() {
        config = config.copy(repeats = 1, pauseSeconds = 0)
        engine.start(sentences("Only."), moreComing = false)
        finishUtteranceAndWait(ReaderEngine.SENTENCE_GAP_MS)
        assertEquals(ReaderPhase.FINISHED, board.state.value.phase)
        assertEquals(1, finished)
        engine.next()
        assertEquals(1, finished)
    }

    @Test
    fun pauseSilencesAndResumeRestartsTheCurrentRepetition() {
        engine.start(sentences("One.", "Two."), moreComing = false)
        engine.toggle()
        assertEquals(ReaderPhase.PAUSED, board.state.value.phase)
        assertEquals(1, speaker.stops)
        engine.onSpeechDone() // stale callback from the silenced utterance
        scheduler.advance(60_000)
        assertEquals(1, speaker.spoken.size)
        engine.toggle()
        assertEquals(listOf("One.", "One."), speaker.spoken)
        assertEquals(ReaderPhase.READING, board.state.value.phase)
    }

    @Test
    fun pauseDuringAGapCancelsTheScheduledRepeat() {
        engine.start(sentences("One."), moreComing = false)
        engine.onSpeechDone()
        engine.pause()
        scheduler.advance(60_000)
        assertEquals(1, speaker.spoken.size)
    }

    @Test
    fun nextSkipsRemainingRepeatsAndPreviousGoesBack() {
        engine.start(sentences("A.", "B.", "C."), moreComing = false)
        engine.next()
        assertEquals("B.", speaker.spoken.last())
        engine.next()
        assertEquals("C.", speaker.spoken.last())
        engine.previous()
        assertEquals("B.", speaker.spoken.last())
        assertEquals(1, board.state.value.index)
        engine.previous()
        engine.previous()
        assertEquals("A.", speaker.spoken.last())
        assertEquals(0, board.state.value.index)
    }

    @Test
    fun movingWhilePausedDoesNotSpeakUntilResumed() {
        engine.start(sentences("A.", "B."), moreComing = false)
        engine.pause()
        val before = speaker.spoken.size
        engine.next()
        assertEquals(before, speaker.spoken.size)
        assertEquals(1, board.state.value.index)
        engine.play()
        assertEquals("B.", speaker.spoken.last())
    }

    @Test
    fun repeatNowRestartsTheSentence() {
        engine.start(sentences("A."), moreComing = false)
        engine.onSpeechDone()
        scheduler.advance(ReaderEngine.REPEAT_GAP_MS)
        assertEquals(2, board.state.value.repeat)
        engine.repeatNow()
        assertEquals(1, board.state.value.repeat)
        assertEquals(3, speaker.spoken.size)
    }

    @Test
    fun waitsForMoreTextThenContinuesWhenItArrives() {
        config = config.copy(repeats = 1, pauseSeconds = 0)
        engine.start(sentences("A."), moreComing = true)
        finishUtteranceAndWait(ReaderEngine.SENTENCE_GAP_MS)
        assertEquals(ReaderPhase.WAITING, board.state.value.phase)
        assertEquals(0, finished)
        engine.append(sentences("B.", "C."))
        assertEquals("B.", speaker.spoken.last())
        assertEquals(ReaderPhase.READING, board.state.value.phase)
        assertEquals(listOf("A.", "B.", "C."), board.state.value.sentences.map { it.text })
    }

    @Test
    fun finishLoadingWhileWaitingFinishes() {
        config = config.copy(repeats = 1, pauseSeconds = 0)
        engine.start(sentences("A."), moreComing = true)
        finishUtteranceAndWait(ReaderEngine.SENTENCE_GAP_MS)
        engine.finishLoading()
        assertEquals(ReaderPhase.FINISHED, board.state.value.phase)
        assertEquals(1, finished)
    }

    @Test
    fun playAfterFinishedReadsFromTheTop() {
        config = config.copy(repeats = 1, pauseSeconds = 0)
        engine.start(sentences("A.", "B."), moreComing = false)
        finishUtteranceAndWait(ReaderEngine.SENTENCE_GAP_MS)
        finishUtteranceAndWait(ReaderEngine.SENTENCE_GAP_MS)
        assertEquals(ReaderPhase.FINISHED, board.state.value.phase)
        engine.toggle()
        assertEquals("A.", speaker.spoken.last())
        assertEquals(0, board.state.value.index)
    }

    @Test
    fun stopKeepsSentencesForReplay() {
        engine.start(sentences("A.", "B."), moreComing = false)
        engine.stop()
        assertEquals(ReaderPhase.IDLE, board.state.value.phase)
        assertEquals(listOf("A.", "B."), board.state.value.sentences.map { it.text })
        scheduler.advance(60_000)
        assertEquals(1, speaker.spoken.size)
    }

    @Test
    fun emptyTextFinishesImmediately() {
        engine.start(emptyList(), moreComing = false)
        assertEquals(ReaderPhase.FINISHED, board.state.value.phase)
        assertTrue(speaker.spoken.isEmpty())
    }
}
