package com.voiceclaude.app

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioPipelineTest {
    @Test
    fun wavHasCorrectHeaderAndData() {
        val samples = shortArrayOf(1, -2, 300)
        val wav = WavEncoder.encode(samples, 16_000)
        val buf = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(44 + 6, wav.size)
        assertEquals("RIFF", String(wav, 0, 4))
        assertEquals(36 + 6, buf.getInt(4))
        assertEquals("WAVE", String(wav, 8, 4))
        assertEquals("fmt ", String(wav, 12, 4))
        assertEquals(1, buf.getShort(20).toInt())
        assertEquals(1, buf.getShort(22).toInt())
        assertEquals(16_000, buf.getInt(24))
        assertEquals(32_000, buf.getInt(28))
        assertEquals(16, buf.getShort(34).toInt())
        assertEquals("data", String(wav, 36, 4))
        assertEquals(6, buf.getInt(40))
        assertEquals(300, buf.getShort(48).toInt())
    }

    @Test
    fun quietAudioIsBoostedButCapped() {
        val boosted = AudioGain.normalize(shortArrayOf(100, -200, 50))
        // Peak 200 would need 139x gain; the cap is 30x.
        assertEquals(6_000, boosted.maxOf { abs(it.toInt()) })
    }

    @Test
    fun loudAudioIsLeftAlone() {
        val loud = shortArrayOf(30_000, -31_000, 0)
        assertArrayEquals(loud, AudioGain.normalize(loud))
    }

    @Test
    fun silenceStaysSilent() {
        assertArrayEquals(shortArrayOf(0, 0), AudioGain.normalize(shortArrayOf(0, 0)))
    }

    @Test
    fun filterDropsHallucinationsAndMarkers() {
        assertEquals("", TranscriptFilter.clean("Thank you."))
        assertEquals("", TranscriptFilter.clean("[BLANK_AUDIO]"))
        assertEquals("", TranscriptFilter.clean(" (music) "))
        assertEquals("", TranscriptFilter.clean("   "))
        assertEquals("What is a mutex?", TranscriptFilter.clean("What is a mutex?"))
        assertEquals("go ahead", TranscriptFilter.clean("[noise] go ahead"))
    }
}
