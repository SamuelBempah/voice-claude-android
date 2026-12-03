package com.voiceclaude.app

import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UtteranceSegmenterTest {
    private val rate = 16_000
    private val frameSize = 320 // 20 ms
    private val random = Random(7)
    private var phase = 0

    private val utterances = mutableListOf<ShortArray>()
    private var starts = 0
    private val segmenter = UtteranceSegmenter(rate, onSpeechStart = { starts++ }, onUtterance = { utterances += it })

    /** Voice-like tone of the given RMS level plus a little room noise. */
    private fun speech(ms: Int, rms: Double, noiseRms: Double = 15.0) = feed(ms) { i ->
        val tone = rms * Math.sqrt(2.0) * sin(2 * PI * 220 * (phase + i) / rate)
        tone + random.nextDouble(-1.0, 1.0) * noiseRms * Math.sqrt(3.0)
    }

    private fun silence(ms: Int, noiseRms: Double = 15.0) = feed(ms) {
        random.nextDouble(-1.0, 1.0) * noiseRms * Math.sqrt(3.0)
    }

    private fun feed(ms: Int, sample: (Int) -> Double) {
        val frames = ms / 20
        repeat(frames) {
            val frame = ShortArray(frameSize) { i -> sample(i).toInt().coerceIn(-32768, 32767).toShort() }
            phase += frameSize
            segmenter.accept(frame)
        }
    }

    @Test
    fun normalSpeechIsCapturedAsOneUtterance() {
        silence(1000)
        speech(1500, rms = 1500.0)
        silence(1000)
        assertEquals(1, utterances.size)
        assertEquals(1, starts)
        val seconds = utterances[0].size.toDouble() / rate
        assertTrue("captured $seconds s", seconds in 1.5..3.0)
    }

    @Test
    fun whisperQuietlyAboveTheRoomIsCaptured() {
        silence(2000, noiseRms = 15.0)
        speech(1200, rms = 90.0, noiseRms = 15.0)
        silence(1000, noiseRms = 15.0)
        assertEquals(1, utterances.size)
    }

    @Test
    fun roomNoiseAloneProducesNothing() {
        silence(10_000, noiseRms = 20.0)
        assertTrue(utterances.isEmpty())
    }

    @Test
    fun veryShortClickIsIgnored() {
        silence(1000)
        speech(100, rms = 2000.0)
        silence(1500)
        assertTrue(utterances.isEmpty())
    }

    @Test
    fun shortPauseDoesNotSplitASentenceButALongOneDoes() {
        silence(1000)
        speech(800, rms = 1000.0)
        silence(400)
        speech(800, rms = 1000.0)
        silence(1000)
        assertEquals(1, utterances.size)
        speech(800, rms = 1000.0)
        silence(1200)
        assertEquals(2, utterances.size)
    }

    @Test
    fun startOfWordIsNotClippedBecauseOfLeadIn() {
        silence(1000)
        speech(1000, rms = 1000.0)
        silence(1000)
        val pcm = utterances.single()
        // 300 ms lead-in + 1000 ms speech + 700 ms hangover, give or take a frame.
        val seconds = pcm.size.toDouble() / rate
        assertTrue("captured $seconds s", seconds in 1.8..2.2)
    }

    @Test
    fun steadyLoudNoiseIsDiscardedInsteadOfUploaded() {
        silence(1000)
        speech(20_000, rms = 600.0, noiseRms = 0.0)
        assertTrue(utterances.isEmpty())
    }

    @Test
    fun resetDropsPartialUtterance() {
        silence(1000)
        speech(600, rms = 1000.0)
        segmenter.reset()
        silence(1500)
        assertTrue(utterances.isEmpty())
    }
}
