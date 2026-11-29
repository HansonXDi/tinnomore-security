package com.tinnomore.ml

import android.content.Context
import com.tinnomore.data.api.TinnitusApiResult
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Port exacto a Kotlin de `predict_tinnitus()` (celda 31 de
 * `tinnitus_full_pipeline.ipynb`), 100% offline. Combina:
 *
 *  1. Heurística de notch (`estimate_central_frequency_heuristic` / `compute_notch_scores`)
 *     — aritmética pura, sin ML: encuentra la frecuencia con mayor caída
 *     relativa a sus vecinas, calcula la profundidad del notch, el patrón
 *     clínico y el PTA (pure-tone average) bajo/alto.
 *  2. Decisión N/T: `tinnitus_score = clamp((notch_depth-3)/20, 0, 1)`,
 *     `tinnitus = score >= 0.5` — igual que el notebook, ni una coma distinta.
 *  3. Banda de frecuencia central (solo si hay tinnitus): [TinnitusBandClassifier],
 *     el GradientBoostingClassifier portado.
 *
 * Devuelve [TinnitusApiResult] — el mismo tipo que ya usa `AudiometryViewModel`
 * al llamar al servidor — para poder usarse como reemplazo directo sin tocar
 * el resto de la UI.
 *
 * Lo que esta clase NO cubre (sigue siendo servidor): el clasificador de
 * imagen InceptionV3 (`tinnitus_classifier.h5`, 145MB) usado en
 * `/analyze-image` cuando el paciente sube una FOTO del audiograma en papel.
 * Esta clase solo reemplaza `/analyze` (valores numéricos ya digitados).
 */
object TinnitusOfflinePredictor {

    private val FREQUENCIES = listOf(250, 500, 1000, 2000, 3000, 4000, 6000, 8000)
    private const val TINNITUS_THRESHOLD = 0.5

    private data class Heuristic(
        val centralFreq: Int?,
        val notchDepth: Float,
        val confidence: String,   // "high" | "medium" | "low"
        val pattern: String,
        val ptaLow: Float,
        val ptaHigh: Float
    )

    /** Resultado de la clasificación de banda, ya sea del modelo real o del respaldo heurístico. */
    private data class BandOutcome(
        val band: String,
        val probabilities: Map<String, Float>?
    )

    /**
     * Respaldo sin ML para cuando [TinnitusBandClassifier] no puede cargar su
     * asset (ver [predict]): una regla fija por rango de frecuencia, en vez
     * del GradientBoostingClassifier entrenado. Los cortes (1 kHz / 4 kHz)
     * son una aproximación clínica razonable, no el resultado del modelo.
     */
    private fun fallbackBand(centralFreq: Int?): String = when {
        centralFreq == null    -> "medium"
        centralFreq <= 1000    -> "low"
        centralFreq <= 4000    -> "medium"
        else                    -> "high"
    }

    /** compute_notch_scores(): score por frecuencia = valor − promedio de sus vecinos válidos. */
    private fun computeNotchScores(db: Map<Int, Float>): Map<Int, Float> {
        val scores = LinkedHashMap<Int, Float>()
        for (i in FREQUENCIES.indices) {
            val freq = FREQUENCIES[i]
            val v = db[freq]
            if (v == null) {
                scores[freq] = 0f
                continue
            }
            val neighbors = mutableListOf<Float>()
            if (i > 0) db[FREQUENCIES[i - 1]]?.let { neighbors.add(it) }
            if (i < FREQUENCIES.size - 1) db[FREQUENCIES[i + 1]]?.let { neighbors.add(it) }
            scores[freq] = if (neighbors.isNotEmpty()) v - neighbors.average().toFloat() else 0f
        }
        return scores
    }

    /** estimate_central_frequency_heuristic() */
    private fun estimateHeuristic(db: Map<Int, Float>, minNotchDepth: Float = 5f): Heuristic {
        val scores = computeNotchScores(db)
        val sorted = scores.entries.sortedByDescending { it.value }
        var bestFreq: Int? = sorted.firstOrNull()?.key
        val bestScore = sorted.firstOrNull()?.value ?: 0f

        val confidence: String
        if (bestScore >= 15f) {
            confidence = "high"
        } else if (bestScore >= minNotchDepth) {
            confidence = "medium"
        } else {
            confidence = "low"
            bestFreq = null
        }

        fun avg(freqs: List<Int>): Float {
            val vals = freqs.mapNotNull { db[it] }
            return if (vals.isNotEmpty()) vals.average().toFloat() else Float.NaN
        }
        val ptaLow = avg(listOf(500, 1000, 2000))
        val ptaHigh = avg(listOf(2000, 4000, 8000))

        val pattern = when {
            !ptaHigh.isNaN() && !ptaLow.isNaN() && (ptaHigh - ptaLow) > 15f -> "Caída en agudos (pérdida high-freq)"
            bestFreq in listOf(4000, 6000) && confidence in listOf("high", "medium") -> "Notch 4-6kHz (tinnitus por ruido clásico)"
            bestFreq in listOf(2000, 3000) -> "Notch en frecuencias medias"
            bestFreq == 8000 -> "Notch en alta frecuencia"
            else -> "Perfil plano o sin patrón claro"
        }

        return Heuristic(
            centralFreq = bestFreq,
            notchDepth  = (bestScore * 10).roundToInt() / 10f, // round(x, 1)
            confidence  = confidence,
            pattern     = pattern,
            ptaLow      = ptaLow,
            ptaHigh     = ptaHigh
        )
    }

    /**
     * @param dbValues dB HL por frecuencia estándar (250..8000 Hz). Frecuencias
     *                 faltantes se toleran (igual que `db_values.get(f, np.nan)` en Python).
     */
    fun predict(context: Context, dbValues: Map<Int, Float>): TinnitusApiResult {
        val heuristic = estimateHeuristic(dbValues)

        // ── Paso 2: decisión N/T (idéntica al notebook) ──────────────────────────
        val tinnitusScore = min(1f, max(0f, (heuristic.notchDepth - 3f) / 20f))
        val isTinnitus = tinnitusScore >= TINNITUS_THRESHOLD

        if (!isTinnitus) {
            return TinnitusApiResult(
                tinnitus        = false,
                tinnitus_score  = round3(tinnitusScore),
                central_freq_hz = null,
                freq_band       = null,
                freq_band_proba = null,
                notch_depth_db  = heuristic.notchDepth,
                confidence      = "N/A",
                pattern         = heuristic.pattern,
                recommendations = listOf("Audiograma dentro de parámetros normales")
            )
        }

        // ── Paso 3: banda de frecuencia central (solo si hay tinnitus) ──────────
        val freq = heuristic.centralFreq
        val bandResult: BandOutcome = runCatching {
            val r = TinnitusBandClassifier.load(context).predictBand(dbValues)
            BandOutcome(r.band, r.probabilities)
        }.getOrElse {
            // El clasificador de banda (GradientBoostingClassifier portado) vive
            // en un asset (`tinnitus_band_model.json`) que puede faltar en este
            // build. En vez de tirar todo el análisis por la borda, degradamos a
            // una regla simple por rango de frecuencia — peor que el modelo real,
            // pero deja el resto del reporte (N/T, notch, patrón, PTA) funcionando.
            BandOutcome(fallbackBand(freq), probabilities = null)
        }
        val band = bandResult.band

        val recommendations = when (band) {
            "high" -> listOf(
                "Frecuencia central estimada: ${freq ?: "-"} Hz (banda alta)",
                "Patrón consistente con exposición a ruido intenso",
                "Considerar evaluación audiológica completa",
                "Evitar exposición adicional a ruido fuerte"
            )
            "medium" -> listOf(
                "Frecuencia central estimada: ${freq ?: "-"} Hz (banda media)",
                "Patrón en frecuencias medias, consultar audiólogo",
                "Descartar causas conductivas"
            )
            else -> listOf(
                "Frecuencia central estimada: ${freq ?: "-"} Hz (banda baja)",
                "Patrón en frecuencias bajas, evaluación especializada recomendada"
            )
        }

        return TinnitusApiResult(
            tinnitus        = true,
            tinnitus_score  = round3(tinnitusScore),
            central_freq_hz = freq,
            freq_band       = band,
            freq_band_proba = bandResult.probabilities?.mapValues { round3(it.value) },
            notch_depth_db  = heuristic.notchDepth,
            confidence      = heuristic.confidence,
            pattern         = heuristic.pattern,
            recommendations = recommendations
        )
    }

    private fun round3(v: Float): Float = (v * 1000).roundToInt() / 1000f
}
