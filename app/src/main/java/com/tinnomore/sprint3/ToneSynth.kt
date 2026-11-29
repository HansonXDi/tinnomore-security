package com.tinnomore.sprint3

import kotlin.math.*

/**
 * 0.5.10: tipos de sonido para comparar con el tinnitus. Se basan en los estímulos que se usan en
 * clínica para el "pitch matching": tono puro, tono pulsado, tono ondulante (warble) y ruido de
 * banda estrecha. Así cada persona elige el que más se parece a lo que escucha.
 */
enum class ToneKind(val label: String, val description: String) {
    PURE("Pitido", "Tono puro y continuo, como un pitido."),
    PULSED("Intermitente", "El mismo tono, encendiéndose y apagándose. Ayuda a distinguirlo de tu tinnitus."),
    WARBLE("Ondulante", "Tono que sube y baja levemente, como un zumbido que vibra."),
    NOISE("Siseo", "Ruido en una banda estrecha alrededor de la frecuencia, como un silbido o soplido.")
}

/** Genera muestras (aprox. -1..1, mismo volumen medio en todos los tipos). Sin dependencias de Android. */
class ToneSynth(private val rate: Int, seed: Long = 0x7153L) {
    private val random = java.util.Random(seed)
    private var phase = 0.0
    private var lfo = 0.0
    private var t = 0L
    // Filtro pasa banda (RBJ, 1/3 de octava) para el ruido.
    private var designedHz = -1.0
    private var b0 = 0.0; private var b2 = 0.0; private var a1 = 0.0; private var a2 = 0.0
    private var x1 = 0.0; private var x2 = 0.0; private var y1 = 0.0; private var y2 = 0.0
    private var noiseRms = 0.1

    fun next(kind: ToneKind, hz: Double): Double {
        val sample = when (kind) {
            ToneKind.PURE -> sine(hz)
            ToneKind.PULSED -> sine(hz) * pulse()
            ToneKind.WARBLE -> { lfo = (lfo + 2 * PI * WARBLE_RATE_HZ / rate) % (2 * PI); sine(hz * (1 + WARBLE_DEPTH * sin(lfo))) }
            ToneKind.NOISE -> narrowNoise(hz)
        }
        t++
        return sample
    }

    private fun sine(hz: Double): Double {
        phase = (phase + 2 * PI * hz / rate) % (2 * PI)
        return sin(phase)
    }

    /** 300 ms encendido, 200 ms apagado, con rampas de 15 ms para evitar clics. */
    internal fun pulse(): Double {
        val period = (PULSE_PERIOD_S * rate).toLong()
        val on = (PULSE_ON_S * rate).toLong()
        val ramp = (0.015 * rate).toLong().coerceAtLeast(1)
        val pos = t % period
        return when {
            pos >= on -> 0.0
            pos < ramp -> pos.toDouble() / ramp
            pos > on - ramp -> (on - pos).toDouble() / ramp
            else -> 1.0
        }
    }

    private fun narrowNoise(hz: Double): Double {
        if (designedHz < 0 || abs(hz - designedHz) / hz > 0.005) design(hz)
        val x = random.nextDouble() * 2 - 1
        val y = b0 * x + b2 * x2 - a1 * y1 - a2 * y2
        x2 = x1; x1 = x; y2 = y1; y1 = y
        // Control automático suave: el siseo suena tan fuerte como el pitido (RMS de una sinusoide).
        noiseRms = sqrt(noiseRms * noiseRms * 0.9995 + y * y * 0.0005).coerceAtLeast(1e-4)
        return y * (SINE_RMS / noiseRms)
    }

    private fun design(hz: Double) {
        val q = sqrt(2.0.pow(THIRD_OCTAVE)) / (2.0.pow(THIRD_OCTAVE) - 1)
        val w0 = 2 * PI * hz.coerceIn(20.0, rate / 2.2) / rate
        val alpha = sin(w0) / (2 * q)
        val a0 = 1 + alpha
        b0 = alpha / a0; b2 = -alpha / a0; a1 = -2 * cos(w0) / a0; a2 = (1 - alpha) / a0
        if (designedHz < 0) {
            // Estimación inicial para que no haya un golpe de volumen al empezar.
            val bandwidth = hz * (2.0.pow(THIRD_OCTAVE / 2) - 2.0.pow(-THIRD_OCTAVE / 2)) * PI / 2
            noiseRms = (0.577 * sqrt(bandwidth / (rate / 2.0))).coerceAtLeast(1e-3)
        }
        designedHz = hz
    }

    companion object {
        const val WARBLE_RATE_HZ = 6.0
        const val WARBLE_DEPTH = 0.05
        const val PULSE_PERIOD_S = 0.5
        const val PULSE_ON_S = 0.3
        private const val THIRD_OCTAVE = 1.0 / 3
        private val SINE_RMS = sqrt(0.5)
    }
}
