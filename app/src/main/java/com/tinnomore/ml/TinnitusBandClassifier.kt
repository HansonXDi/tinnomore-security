package com.tinnomore.ml

import android.content.Context
import org.json.JSONObject
import kotlin.math.exp
import kotlin.math.ln

/**
 * Port a Kotlin, 100% offline, del clasificador de banda de frecuencia
 * central entrenado en `tinnitus_full_pipeline.ipynb` (GradientBoostingClassifier
 * de scikit-learn, 150 stages × 3 clases = 450 árboles, sobre 23 features).
 *
 * Reemplaza la llamada a `TinnitusApi` para esta predicción específica: no
 * requiere red ni servidor, corre en milisegundos. Se validó numéricamente
 * contra el modelo original en Python (`predict_proba`) con 200 casos
 * aleatorios + los casos de ejemplo del notebook: diferencia máxima ~1e-15
 * (error de punto flotante, o sea reconstrucción exacta).
 *
 * IMPORTANTE — qué SÍ y qué NO reemplaza:
 *  - SÍ reemplaza: la clasificación de banda (low/medium/high) de la
 *    frecuencia central, a partir de los 8 valores de dB del audiograma.
 *  - NO reemplaza: el clasificador de imagen InceptionV3 (tinnitus_classifier.h5,
 *    145 MB) que detecta N/T a partir de una FOTO de audiograma — ese sigue
 *    siendo responsabilidad del servidor (ver conversación sobre por qué no
 *    conviene empaquetarlo en el APK).
 *  - El paso de detección N/T "numérico" del notebook (heurística de notch,
 *    celda `estimate_central_frequency_heuristic`) es simple aritmética; se
 *    portó junto al pipeline completo en [TinnitusOfflinePredictor], que usa
 *    esta clase solo para la parte de clasificación de banda (ML).
 */
class TinnitusBandClassifier private constructor(
    private val meta: Meta,
    private val imputerMedian: DoubleArray,
    private val scalerMean: DoubleArray,
    private val scalerScale: DoubleArray,
    private val stages: List<List<Tree>>   // 150 stages x 3 árboles (uno por clase, mismo orden que meta.classes)
) {

    data class Meta(
        val frequencies: List<Int>,
        val classes: List<String>,          // orden alfabético real del entrenamiento: [high, low, medium]
        val learningRate: Double,
        val logClassPrior: DoubleArray,      // log(prior) por clase, mismo orden que `classes`
        val nFeatures: Int
    )

    /** Árbol de regresión (una hoja = un valor float) tal cual lo exporta sklearn `tree_`. */
    data class Tree(
        val feature: IntArray,     // -2 en nodos hoja
        val threshold: DoubleArray,
        val left: IntArray,
        val right: IntArray,
        val value: DoubleArray
    ) {
        /** Recorre el árbol desde la raíz (nodo 0) hasta una hoja y devuelve su valor. */
        fun predict(x: DoubleArray): Double {
            var node = 0
            while (feature[node] != -2) {
                node = if (x[feature[node]] <= threshold[node]) left[node] else right[node]
            }
            return value[node]
        }
    }

    data class BandResult(
        val band: String,                 // "low" | "medium" | "high"
        val probabilities: Map<String, Float>
    )

    /**
     * @param dbValues dB HL por frecuencia estándar del audiograma
     *                 (250, 500, 1000, 2000, 3000, 4000, 6000, 8000 Hz).
     *                 Frecuencias faltantes se imputan con la mediana del set de entrenamiento.
     */
    fun predictBand(dbValues: Map<Int, Float>): BandResult {
        val freqs = meta.frequencies
        val raw = DoubleArray(freqs.size) { i -> dbValues[freqs[i]]?.toDouble() ?: Double.NaN }

        // ── Mismas 23 features que build_features() en el notebook ──────────────
        // [8 dB crudos] + [7 gradientes consecutivos] + [8 notch scores]
        val gradients = DoubleArray(freqs.size - 1) { i -> raw[i + 1] - raw[i] }
        val notchScores = DoubleArray(freqs.size)
        for (i in 1 until freqs.size - 1) {
            notchScores[i] = raw[i] - (raw[i - 1] + raw[i + 1]) / 2.0
        }
        val features = raw + gradients + notchScores

        // ── Imputación (mediana de entrenamiento) + escalado (StandardScaler) ───
        for (i in features.indices) {
            if (features[i].isNaN()) features[i] = imputerMedian[i]
        }
        val scaled = DoubleArray(features.size) { i -> (features[i] - scalerMean[i]) / scalerScale[i] }

        // ── Gradient Boosting: raw_k = log(prior_k) + lr * Σ árbol_stage_k(x) ────
        val rawScore = meta.logClassPrior.copyOf()
        for (stage in stages) {
            for (k in stage.indices) {
                rawScore[k] += meta.learningRate * stage[k].predict(scaled)
            }
        }

        // ── Softmax ───────────────────────────────────────────────────────────
        val maxRaw = rawScore.max()
        val expScores = rawScore.map { exp(it - maxRaw) }
        val sumExp = expScores.sum()
        val proba = expScores.map { (it / sumExp).toFloat() }

        val bestIdx = proba.indices.maxByOrNull { proba[it] }!!
        val band = meta.classes[bestIdx]
        val probaMap = meta.classes.indices.associate { meta.classes[it] to proba[it] }

        return BandResult(band, probaMap)
    }

    companion object {
        private const val ASSET_NAME = "tinnitus_band_model.json"

        @Volatile private var cached: TinnitusBandClassifier? = null

        /** Carga (una sola vez, cachea en memoria) el modelo desde assets/. */
        fun load(context: Context): TinnitusBandClassifier {
            cached?.let { return it }
            synchronized(this) {
                cached?.let { return it }
                val json = context.assets.open(ASSET_NAME).bufferedReader().use { it.readText() }
                val root = JSONObject(json)

                val metaJson = root.getJSONObject("meta")
                val freqs = metaJson.getJSONArray("frequencies").let { arr -> List(arr.length()) { arr.getInt(it) } }
                val classes = metaJson.getJSONArray("classes").let { arr -> List(arr.length()) { arr.getString(it) } }
                val logPrior = metaJson.getJSONArray("log_class_prior").let { arr -> DoubleArray(arr.length()) { arr.getDouble(it) } }
                val meta = Meta(
                    frequencies = freqs,
                    classes = classes,
                    learningRate = metaJson.getDouble("learning_rate"),
                    logClassPrior = logPrior,
                    nFeatures = metaJson.getInt("n_features")
                )

                fun jsonArrToDoubleArray(key: String, obj: JSONObject) =
                    obj.getJSONArray(key).let { arr -> DoubleArray(arr.length()) { arr.getDouble(it) } }

                val imputerMedian = jsonArrToDoubleArray("imputer_median", root)
                val scalerMean = jsonArrToDoubleArray("scaler_mean", root)
                val scalerScale = jsonArrToDoubleArray("scaler_scale", root)

                val stagesJson = root.getJSONArray("stages")
                val stages = List(stagesJson.length()) { s ->
                    val treesJson = stagesJson.getJSONArray(s)
                    List(treesJson.length()) { k -> parseTree(treesJson.getJSONObject(k)) }
                }

                val instance = TinnitusBandClassifier(meta, imputerMedian, scalerMean, scalerScale, stages)
                cached = instance
                return instance
            }
        }

        private fun parseTree(obj: JSONObject): Tree {
            fun intArr(key: String) = obj.getJSONArray(key).let { arr -> IntArray(arr.length()) { arr.getInt(it) } }
            fun dblArr(key: String) = obj.getJSONArray(key).let { arr -> DoubleArray(arr.length()) { arr.getDouble(it) } }
            return Tree(
                feature = intArr("feature"),
                threshold = dblArr("threshold"),
                left = intArr("left"),
                right = intArr("right"),
                value = dblArr("value")
            )
        }
    }
}
