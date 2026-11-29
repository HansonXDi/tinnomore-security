package com.tinnomore.sprint3

import kotlin.math.roundToInt

/** Unity gain conversion. Only saturate values outside the PCM16 representable range. */
object Pcm16 {
    fun encode(sample: Double): Short {
        require(sample.isFinite())
        return (sample.coerceIn(-1.0, 1.0) * 32768).roundToInt().coerceIn(-32768, 32767).toShort()
    }
}
