package com.voiceclaude.app

import kotlin.math.abs
import kotlin.math.roundToInt

/** Boosts quiet recordings (whispers) so the transcription model gets a healthy signal. */
object AudioGain {
    private const val TARGET_PEAK = 0.85 * Short.MAX_VALUE
    private const val MAX_GAIN = 30.0

    /** Returns a copy scaled so the loudest sample sits near full scale; never makes audio quieter. */
    fun normalize(samples: ShortArray): ShortArray {
        var peak = 0
        for (s in samples) peak = maxOf(peak, abs(s.toInt()))
        if (peak == 0) return samples.copyOf()
        val gain = (TARGET_PEAK / peak).coerceIn(1.0, MAX_GAIN)
        if (gain <= 1.0) return samples.copyOf()
        return ShortArray(samples.size) { i ->
            (samples[i] * gain).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
    }
}
