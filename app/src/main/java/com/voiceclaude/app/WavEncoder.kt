package com.voiceclaude.app

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Wraps 16-bit mono PCM samples in a standard WAV container. */
object WavEncoder {
    private const val HEADER_SIZE = 44
    private const val BYTES_PER_SAMPLE = 2

    fun encode(samples: ShortArray, sampleRate: Int): ByteArray {
        val dataSize = samples.size * BYTES_PER_SAMPLE
        val out = ByteBuffer.allocate(HEADER_SIZE + dataSize).order(ByteOrder.LITTLE_ENDIAN)
        out.put("RIFF".toByteArray(Charsets.US_ASCII))
        out.putInt(36 + dataSize)
        out.put("WAVE".toByteArray(Charsets.US_ASCII))
        out.put("fmt ".toByteArray(Charsets.US_ASCII))
        out.putInt(16)
        out.putShort(1) // PCM
        out.putShort(1) // mono
        out.putInt(sampleRate)
        out.putInt(sampleRate * BYTES_PER_SAMPLE)
        out.putShort(BYTES_PER_SAMPLE.toShort())
        out.putShort(16)
        out.put("data".toByteArray(Charsets.US_ASCII))
        out.putInt(dataSize)
        for (s in samples) out.putShort(s)
        return out.array()
    }
}
