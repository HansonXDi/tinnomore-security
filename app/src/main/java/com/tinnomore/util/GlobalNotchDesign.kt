package com.tinnomore.util

import kotlin.math.*

data class GlobalNotchBand(val cutoffHz: Float, val gainDb: Float)
data class GlobalNotchPlan(val sampleRate: Int, val blockSize: Int, val lowerHz: Double,
    val upperHz: Double, val bands: List<GlobalNotchBand>) {
    // Avoid float rounding into the next power of two inside Android.
    val frameDurationMs: Float get() = (blockSize - 0.5f) * 1000f / sampleRate
}

/** Finite-depth EQ: nominal width is between -3 dB edges. EqBand uses UPPER
 * boundaries. Bands follow the notch instead of a coarse fixed frequency grid.
 */
object GlobalNotchDesign {
    const val BAND_COUNT = 20
    const val MAX_BLOCK_SIZE = 16384 // Maximum FFT in AOSP DPFrequency.

    private fun shapeScale(depthDb: Float) = if (depthDb == 0f) 1.3 else 1.4 - 0.8 * 3.0 / -depthDb

    fun attenuation(frequencyHz: Double, centerHz: Int, widthOctaves: Float, depthDb: Float = -24f): Double {
        val distance = abs(log2(frequencyHz / centerHz)) / (widthOctaves / 2.0) * shapeScale(depthDb)
        return ((1.4 - distance) / 0.8).coerceIn(0.0, 1.0)
    }

    fun create(centerHz: Int, depthDb: Float, widthOctaves: Float, sampleRate: Int): GlobalNotchPlan {
        require(centerHz in 250..12000) { "La frecuencia debe estar entre 250 y 12000 Hz." }
        require(widthOctaves.isFinite() && widthOctaves in 0.1f..3f) { "El ancho debe estar entre 0,1 y 3 octavas." }
        require(depthDb.isFinite() && (depthDb in -60f..-6f || depthDb == 0f)) {
            "La atenuación debe estar entre −60 y −6 dB, o en 0 dB para omitirla."
        }
        require(sampleRate in 8000..192000) { "No se pudo determinar la frecuencia de muestreo de la salida de audio." }
        val half = widthOctaves / 2.0
        val lower = centerHz * 2.0.pow(-half)
        val upper = centerHz * 2.0.pow(half)
        val bandwidthHz = upper - lower
        val shapeHalf = half / shapeScale(depthDb)
        require(centerHz * 2.0.pow(1.4 * shapeHalf) < sampleRate / 2.0) {
            "Esta combinación de frecuencia y ancho supera el rango de la salida de audio. Reduce el ancho o la frecuencia central."
        }
        require(bandwidthHz >= 5.5 * sampleRate / MAX_BLOCK_SIZE) {
            "La banda es demasiado estrecha para esta salida de audio. Aumenta el ancho para aplicar el filtro con precisión."
        }
        var block = 2048
        while (block < MAX_BLOCK_SIZE && block < sampleRate * 32.0 / bandwidthHz) block *= 2
        val binHz = sampleRate.toDouble() / block
        // Neutral + 8 lower transition + 2 core + 8 upper transition + neutral.
        val logEdges = (0..8).map { -1.4 * shapeHalf + it * 0.1 * shapeHalf } +
            listOf(0.0) + (0..8).map { 0.6 * shapeHalf + it * 0.1 * shapeHalf }
        val result = logEdges.mapIndexed { index, edge ->
            val gain = if (index == 0) 0.0 else {
                val midpointHz = centerHz * 2.0.pow((logEdges[index - 1] + edge) / 2.0)
                depthDb * attenuation(midpointHz, centerHz, widthOctaves, depthDb)
            }
            // AOSP round(cutoff/binHz) is inclusive; compensate half a bin.
            GlobalNotchBand((centerHz * 2.0.pow(edge) - binHz / 2).toFloat(), gain.toFloat())
        } + GlobalNotchBand(sampleRate / 2f, 0f)
        return GlobalNotchPlan(sampleRate, block, lower, upper, result)
    }
}
