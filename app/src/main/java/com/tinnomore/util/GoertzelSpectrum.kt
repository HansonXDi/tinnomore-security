package com.tinnomore.util

import kotlin.math.cos
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * HU-20: cálculo de magnitud espectral por banda usando el algoritmo de
 * Goertzel, evaluado en frecuencias log-espaciadas (igual filosofía que
 * GlobalNotchEffect). Se usa en vez de una FFT completa porque solo
 * necesitamos ~28 bandas puntuales para dibujar el espectrograma, no el
 * espectro completo — es más simple y barato de correr en cada frame de UI.
 */
object GoertzelSpectrum {

    /**
     * @param samples  ventana de audio mono normalizada (-1f..1f)
     * @param sr       sample rate de [samples]
     * @param bandFreqs frecuencias centrales (Hz) a evaluar
     * @return magnitud normalizada 0f..1f por cada frecuencia de [bandFreqs]
     */
    fun magnitudes(samples: FloatArray, sr: Int, bandFreqs: FloatArray): FloatArray {
        val n = samples.size
        if (n == 0) return FloatArray(bandFreqs.size)

        // Ventana de Hann para reducir fugas espectrales
        val windowed = FloatArray(n)
        for (i in 0 until n) {
            val w = 0.5f * (1f - cos((2.0 * Math.PI * i / (n - 1))).toFloat())
            windowed[i] = samples[i] * w
        }

        val out = FloatArray(bandFreqs.size)
        for (b in bandFreqs.indices) {
            val freq = bandFreqs[b]
            val k = (0.5 + (n * freq) / sr).toInt()
            val w = 2.0 * Math.PI * k / n
            val cosine = cos(w)
            val coeff = 2.0 * cosine

            var q1 = 0.0
            var q2 = 0.0
            for (i in 0 until n) {
                val q0 = coeff * q1 - q2 + windowed[i]
                q2 = q1
                q1 = q0
            }
            val magnitude = sqrt(q1 * q1 + q2 * q2 - q1 * q2 * coeff)
            out[b] = (magnitude / n).toFloat()
        }

        // Normaliza contra el máximo del frame para que las barras usen todo el alto disponible
        val max = out.maxOrNull()?.takeIf { it > 1e-5f } ?: 1f
        for (i in out.indices) out[i] = (out[i] / max).coerceIn(0f, 1f)
        return out
    }

    /** Genera [count] frecuencias log-espaciadas entre [fMin] y [fMax]. */
    fun logBands(fMin: Float, fMax: Float, count: Int): FloatArray {
        val minLog = log2(fMin)
        val maxLog = log2(fMax)
        val step = (maxLog - minLog) / (count - 1)
        return FloatArray(count) { i -> 2f.pow(minLog + step * i) }
    }
}
