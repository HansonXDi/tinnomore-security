package com.tinnomore.util

import android.content.Context
import kotlin.math.min
import kotlin.math.pow
import kotlin.random.Random

/**
 * AudiometryNoiseGenerator — prepara las señales de prueba para la
 * audiometría autoadministrada a partir de grabaciones ya preparadas, una
 * por cada frecuencia estándar de audiometría clínica (250, 500, 1000, 2000,
 * 4000 y 8000 Hz — ver [com.tinnomore.util.FrequencyPredictor.FREQUENCIES]),
 * en vez de sintetizar una banda de un tercio de octava de ruido blanco/rosa
 * en tiempo real como se hacía antes.
 *
 * Cada archivo (`res/raw/tone_<freq>hz.wav`) es un clip de 30 s del que se
 * toma una ventana aleatoria de [DURATION_MS] ms en cada ráfaga, igual que
 * antes con los clips de ruido — así la prueba no repite siempre exactamente
 * la misma porción de la señal.
 *
 * Lo que ISO 389-7 define y esta clase NO puede reproducir por sí sola es el
 * nivel de presión sonora (SPL) de referencia en dB: esos valores dependen
 * del transductor real (auriculares, altavoces, ganancia de hardware de cada
 * teléfono) y se miden con un sonómetro calibrado. Por eso el Paso 1 del
 * flujo de audiometría (calibración) se deja explícitamente sin implementar
 * por ahora: sin una medición física de referencia por dispositivo no es
 * posible traducir un nivel a dB HL real.
 *
 * Mientras tanto, [REFERENCE_OFFSET_DB] es el único parámetro que reserva
 * headroom digital para que la escala de niveles de la prueba (-5 a 80, ver
 * [com.tinnomore.viewmodel.AudiometryTestViewModel.LEVELS_DB]) sea monótona y
 * nunca sature la salida. Cuando se implemente la calibración real (Paso 1),
 * este es el punto de la app que debe reemplazarse por la curva de
 * corrección medida para cada dispositivo/auricular.
 */
object AudiometryNoiseGenerator {

    const val SAMPLE_RATE = 44100
    private const val CHANNELS = 2
    const val DURATION_MS = 3000L

    private val DURATION_FRAMES = (SAMPLE_RATE * DURATION_MS / 1000L).toInt()
    private const val FADE_MS = 15L
    private val FADE_FRAMES = (SAMPLE_RATE * FADE_MS / 1000L).toInt()

    // Ver nota de clase: placeholder sin calibración física por dispositivo.
    private const val REFERENCE_OFFSET_DB = -90f

    /** Nombre del recurso raw (`res/raw/<nombre>.wav`) por cada frecuencia soportada. */
    private val TONE_RAW_NAMES: Map<Int, String> = mapOf(
        250 to "tone_250hz",
        500 to "tone_500hz",
        1000 to "tone_1000hz",
        2000 to "tone_2000hz",
        4000 to "tone_4000hz",
        8000 to "tone_8000hz"
    )

    /**
     * Genera una ráfaga de [DURATION_MS] ms a partir de la grabación
     * correspondiente a [fcHz], a un nivel relativo [levelDb] (dB, escala de
     * la prueba, ver [REFERENCE_OFFSET_DB]).
     *
     * La compensación por auricular (si el usuario eligió/detectó un modelo
     * durante la calibración) no se aplica aquí: se activa como un efecto de
     * audio del sistema atado a la sesión de reproducción de la prueba (ver
     * HeadphoneEqEffect y AudiometryTestViewModel.startTesting).
     *
     * @return PCM-16 estéreo intercalado, listo para AudioTrack
     *         (CHANNEL_OUT_STEREO, ENCODING_PCM_16BIT, [SAMPLE_RATE] Hz).
     */
    fun generateBurst(context: Context, fcHz: Int, levelDb: Int): ShortArray {
        val rawName = TONE_RAW_NAMES[fcHz]
            ?: error("No hay grabación de audiometría para $fcHz Hz")
        val rawId = context.resources.getIdentifier(rawName, "raw", context.packageName)
        require(rawId != 0) { "Recurso raw no encontrado: $rawName" }

        val pcm = readWavPcm(context, rawId)
        val totalFrames = pcm.size / CHANNELS
        require(totalFrames > DURATION_FRAMES) { "Grabación demasiado corta: $rawName" }

        // Ventana aleatoria de DURATION_MS dentro del clip base de 30 s, para
        // no reproducir siempre exactamente la misma porción de la señal.
        val maxStart = totalFrames - DURATION_FRAMES
        val start = if (maxStart > 0) Random.nextInt(0, maxStart) else 0

        val left = FloatArray(DURATION_FRAMES)
        val right = FloatArray(DURATION_FRAMES)
        for (i in 0 until DURATION_FRAMES) {
            val srcIdx = (start + i) * 2
            left[i] = pcm[srcIdx] / 32768f
            right[i] = pcm[srcIdx + 1] / 32768f
        }

        // Fade in/out corto para evitar "clicks" al inicio/fin de la ráfaga.
        applyFade(left)
        applyFade(right)

        val gainDb = REFERENCE_OFFSET_DB + levelDb
        val linearGain = 10f.pow(gainDb / 20f)

        val out = ShortArray(DURATION_FRAMES * 2)
        for (i in 0 until DURATION_FRAMES) {
            out[i * 2] = (left[i] * linearGain).coerceIn(-1f, 1f).times(32767f).toInt().toShort()
            out[i * 2 + 1] = (right[i] * linearGain).coerceIn(-1f, 1f).times(32767f).toInt().toShort()
        }
        return out
    }

    private fun applyFade(buf: FloatArray) {
        val n = min(FADE_FRAMES, buf.size / 2)
        if (n <= 0) return
        for (i in 0 until n) {
            val g = i / n.toFloat()
            buf[i] *= g
            buf[buf.size - 1 - i] *= g
        }
    }

    // ─── Lector de WAV (cabecera estándar de 44 bytes) ────────────────────

    private fun readWavPcm(context: Context, rawId: Int): ShortArray {
        context.resources.openRawResource(rawId).use { stream ->
            val header = ByteArray(44)
            stream.read(header)
            val dataBytes =
                (header[40].toInt() and 0xFF) or
                ((header[41].toInt() and 0xFF) shl 8) or
                ((header[42].toInt() and 0xFF) shl 16) or
                ((header[43].toInt() and 0xFF) shl 24)
            val numSamples = dataBytes / 2
            val buf = ByteArray(dataBytes)
            var offset = 0
            while (offset < dataBytes) {
                val n = stream.read(buf, offset, dataBytes - offset)
                if (n < 0) break
                offset += n
            }
            val shorts = ShortArray(numSamples)
            for (i in 0 until numSamples) {
                shorts[i] = ((buf[i * 2].toInt() and 0xFF) or
                    (buf[i * 2 + 1].toInt() shl 8)).toShort()
            }
            return shorts
        }
    }
}
