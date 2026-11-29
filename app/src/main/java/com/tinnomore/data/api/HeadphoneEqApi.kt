package com.tinnomore.data.api

import com.tinnomore.util.ParametricEqParser
import com.tinnomore.util.ParametricEqProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/** Resultado de buscar el perfil de ecualización de un modelo de auricular. */
sealed class HeadphoneEqResult {
    data class Found(val profile: ParametricEqProfile) : HeadphoneEqResult()
    object NotFound : HeadphoneEqResult()
    data class Error(val message: String) : HeadphoneEqResult()
}

/** Resultado de pedir el listado completo de auriculares soportados. */
sealed class HeadphoneListResult {
    data class Success(val models: List<String>) : HeadphoneListResult()
    data class Error(val message: String) : HeadphoneListResult()
}

/**
 * Cliente para la API de ecualización de TinNoMore
 * (https://api.tinnomore.xyz/eq/{modelo}), que devuelve un preset de
 * Equalizer APO en texto plano (ver [ParametricEqParser]) con las bandas
 * necesarias para compensar la respuesta en frecuencia de un modelo de
 * auricular concreto — usado sólo durante la calibración de la audiometría
 * guiada, nunca fuera de ese flujo.
 *
 * La API es un servicio externo propio, todavía en desarrollo, que en la
 * práctica se ha visto devolver respuestas 200 con datos genéricos incluso
 * para consultas que no son un modelo real de auricular. Por eso, además de
 * confiar en el código de estado HTTP, [MIN_PLAUSIBLE_BANDS] exige que la
 * respuesta traiga una cantidad de filtros realista (un preset de
 * AutoEq/Equalizer APO real casi nunca tiene menos de unas pocas bandas) en
 * vez de aceptar cualquier texto que technically parsee.
 */
object HeadphoneEqApi {

    private const val EQ_BASE_URL = "https://api.tinnomore.xyz/eq/"
    private const val LIST_URL = "https://api.tinnomore.xyz/auriculares"

    /** Un preset real (AutoEq/Equalizer APO) casi nunca trae menos bandas que esto. */
    private const val MIN_PLAUSIBLE_BANDS = 3

    private val client = OkHttpClient.Builder()
        .dns(com.tinnomore.data.remote.ResilientDns)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    suspend fun lookup(modelName: String): HeadphoneEqResult = withContext(Dispatchers.IO) {
        val trimmed = modelName.trim()
        if (trimmed.isEmpty()) return@withContext HeadphoneEqResult.NotFound

        val encoded = URLEncoder.encode(trimmed, "UTF-8").replace("+", "%20")
        val request = Request.Builder().url("$EQ_BASE_URL$encoded").get().build()

        try {
            client.newCall(request).execute().use { response ->
                when {
                    response.code == 404 -> HeadphoneEqResult.NotFound
                    !response.isSuccessful -> HeadphoneEqResult.Error(
                        "El servidor respondió con un error (${response.code})."
                    )
                    else -> {
                        val body = response.body?.string().orEmpty()

                        // Filtro rápido antes de parsear: una respuesta válida
                        // siempre trae al menos una línea "Filter N: ...".
                        if (!body.contains("Filter", ignoreCase = true)) {
                            return@use HeadphoneEqResult.NotFound
                        }

                        val profile = ParametricEqParser.parse(body, label = trimmed)
                        if (profile == null || profile.bands.size < MIN_PLAUSIBLE_BANDS) {
                            HeadphoneEqResult.NotFound
                        } else {
                            HeadphoneEqResult.Found(profile)
                        }
                    }
                }
            }
        } catch (e: SocketTimeoutException) {
            HeadphoneEqResult.Error("El servidor tardó demasiado en responder. Intenta de nuevo.")
        } catch (e: IOException) {
            HeadphoneEqResult.Error("No se pudo conectar con el servidor. Revisa tu conexión e intenta de nuevo.")
        } catch (e: Exception) {
            HeadphoneEqResult.Error(e.message ?: "Ocurrió un error inesperado. Intenta de nuevo.")
        }
    }

    /**
     * Pide el listado completo de modelos de auricular soportados
     * (https://api.tinnomore.xyz/auriculares), para que la búsqueda manual
     * pueda filtrar en el propio dispositivo mientras el usuario escribe, en
     * vez de golpear la API con una consulta por cada letra tipeada.
     *
     * La forma exacta de la respuesta puede variar (objeto con una clave
     * "auriculares"/"headphones" que contiene un array, un array plano de
     * strings, un array de objetos con un campo de nombre, o incluso texto
     * plano con un modelo por línea), así que [parseModelList] es tolerante
     * a varios formatos razonables.
     */
    suspend fun listAll(): HeadphoneListResult = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(LIST_URL).get().build()
        try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@use HeadphoneListResult.Error("El servidor respondió con un error (${response.code}).")
                }
                val body = response.body?.string().orEmpty()
                val models = parseModelList(body)
                if (models.isEmpty()) {
                    HeadphoneListResult.Error("La lista de auriculares llegó vacía.")
                } else {
                    HeadphoneListResult.Success(models)
                }
            }
        } catch (e: SocketTimeoutException) {
            HeadphoneListResult.Error("El servidor tardó demasiado en responder. Intenta de nuevo.")
        } catch (e: IOException) {
            HeadphoneListResult.Error("No se pudo conectar con el servidor. Revisa tu conexión e intenta de nuevo.")
        } catch (e: Exception) {
            HeadphoneListResult.Error(e.message ?: "Ocurrió un error inesperado. Intenta de nuevo.")
        }
    }

    private fun parseModelList(body: String): List<String> {
        val trimmed = body.trim()
        if (trimmed.isEmpty()) return emptyList()

        // Formato esperado: {"auriculares": ["Modelo 1", "Modelo 2", ...]}
        // (u otra clave razonable que contenga el array).
        runCatching {
            val obj = JSONObject(trimmed)
            val key = sequenceOf("auriculares", "headphones", "models", "data", "results")
                .firstOrNull { obj.opt(it) is JSONArray }
            if (key != null) {
                val arr = obj.getJSONArray(key)
                return namesFromJsonArray(arr)
            }
        }

        // Alternativa: la respuesta es directamente un array JSON.
        runCatching {
            return namesFromJsonArray(JSONArray(trimmed))
        }

        // Última alternativa: texto plano, un modelo por línea.
        return trimmed.lines().map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    }

    private fun namesFromJsonArray(arr: JSONArray): List<String> {
        val names = (0 until arr.length()).mapNotNull { i -> extractName(arr.opt(i)) }
        return names.filter { it.isNotBlank() }.distinct()
    }

    private fun extractName(el: Any?): String? = when (el) {
        is String -> el
        is JSONObject -> sequenceOf("name", "nombre", "model", "fullName", "id")
            .map { el.optString(it, "") }
            .firstOrNull { it.isNotBlank() }
        else -> null
    }
}

/**
 * Preajustes de respaldo para cuando el usuario no encuentra su modelo
 * exacto (o no sabe cuál es): un perfil representativo por cada forma
 * general de auricular. Los valores vienen de mediciones reales publicadas
 * en el proyecto AutoEq (https://github.com/jaakkopasanen/AutoEq):
 *   - Intraaural (in-ear):    Sony MDR-EX15LP     (oratory1990)
 *   - Supraaural (on-ear):    Sennheiser HD 25-1  (Innerfidelity)
 *   - Circumaural (over-ear): Sony MDR-7506       (oratory1990)
 * No pretenden ser un ajuste perfecto para cada auricular de su categoría,
 * sino una corrección genérica razonable, mejor que no ecualizar nada.
 */
enum class HeadphonePreset(val displayName: String) {
    IN_EAR("Intraauriculares (in-ear)"),
    ON_EAR("Supraaurales (on-ear)"),
    OVER_EAR("Circumaurales (over-ear)");

    fun toProfile(): ParametricEqProfile = when (this) {
        IN_EAR   -> ParametricEqParser.parse(IN_EAR_TXT, label = "Preajuste: $displayName")!!
        ON_EAR   -> ParametricEqParser.parse(ON_EAR_TXT, label = "Preajuste: $displayName")!!
        OVER_EAR -> ParametricEqParser.parse(OVER_EAR_TXT, label = "Preajuste: $displayName")!!
    }

    companion object {
        // Sony MDR-EX15LP (oratory1990)
        private const val IN_EAR_TXT = """
Preamp: -4.2 dB
Filter 1: ON LSC Fc 105 Hz Gain -1.7 dB Q 0.70
Filter 2: ON PK Fc 214 Hz Gain -3.3 dB Q 0.70
Filter 3: ON PK Fc 9261 Hz Gain 4.4 dB Q 1.08
Filter 4: ON PK Fc 696 Hz Gain 3.0 dB Q 0.85
Filter 5: ON PK Fc 119 Hz Gain -1.4 dB Q 1.73
Filter 6: ON HSC Fc 10000 Hz Gain -0.4 dB Q 0.70
Filter 7: ON PK Fc 3346 Hz Gain -1.1 dB Q 2.02
Filter 8: ON PK Fc 2190 Hz Gain 1.1 dB Q 2.86
Filter 9: ON PK Fc 6044 Hz Gain 1.3 dB Q 5.44
Filter 10: ON PK Fc 1228 Hz Gain -0.4 dB Q 3.91
"""

        // Sennheiser HD 25-1 (Innerfidelity)
        private const val ON_EAR_TXT = """
Preamp: -7.0 dB
Filter 1: ON LSC Fc 105 Hz Gain 3.8 dB Q 0.70
Filter 2: ON PK Fc 116 Hz Gain -4.9 dB Q 0.96
Filter 3: ON PK Fc 5210 Hz Gain 7.1 dB Q 2.20
Filter 4: ON PK Fc 1577 Hz Gain -2.7 dB Q 1.09
Filter 5: ON PK Fc 411 Hz Gain 2.6 dB Q 1.24
Filter 6: ON HSC Fc 10000 Hz Gain 1.8 dB Q 0.70
Filter 7: ON PK Fc 8930 Hz Gain -3.5 dB Q 2.19
Filter 8: ON PK Fc 6424 Hz Gain 2.2 dB Q 4.45
Filter 9: ON PK Fc 37 Hz Gain -0.4 dB Q 2.14
Filter 10: ON PK Fc 3429 Hz Gain -1.3 dB Q 5.97
"""

        // Sony MDR-7506 (oratory1990)
        private const val OVER_EAR_TXT = """
Preamp: -5.8 dB
Filter 1: ON LSC Fc 105 Hz Gain 10.3 dB Q 0.70
Filter 2: ON PK Fc 5435 Hz Gain -3.8 dB Q 0.90
Filter 3: ON PK Fc 847 Hz Gain 1.9 dB Q 0.70
Filter 4: ON PK Fc 230 Hz Gain 3.7 dB Q 2.08
Filter 5: ON PK Fc 48 Hz Gain -9.5 dB Q 0.52
Filter 6: ON HSC Fc 10000 Hz Gain 3.8 dB Q 0.70
Filter 7: ON PK Fc 7530 Hz Gain -1.4 dB Q 3.26
Filter 8: ON PK Fc 2916 Hz Gain -1.9 dB Q 5.57
Filter 9: ON PK Fc 3748 Hz Gain 2.6 dB Q 5.91
Filter 10: ON PK Fc 4456 Hz Gain -1.6 dB Q 6.00
"""
    }
}
