package com.tinnomore.util

/** Tipo de filtro paramétrico, tal como los define Equalizer APO / AutoEq. */
enum class EqBandType { PEAKING, LOW_SHELF, HIGH_SHELF }

data class EqBand(
    val type: EqBandType,
    val fcHz: Double,
    val gainDb: Double,
    val q: Double
)

/**
 * Perfil de ecualización paramétrica de un auricular: una ganancia de preamp
 * (para dejar headroom antes de sumar las bandas) más una cascada de filtros.
 * [label] es sólo para mostrarlo en la UI (nombre del modelo o del preset).
 */
data class ParametricEqProfile(
    val label: String,
    val preampDb: Double,
    val bands: List<EqBand>
)

/**
 * Parsea el formato de texto plano usado por la API de ecualización de
 * TinNoMore (y por los archivos ParametricEQ.txt de AutoEq / Equalizer APO):
 *
 *   Preamp: -4.2 dB
 *   Filter 1: ON LSC Fc 105 Hz Gain -1.7 dB Q 0.70
 *   Filter 2: ON PK  Fc 214 Hz Gain -3.3 dB Q 0.70
 *   ...
 *
 * Los filtros marcados "OFF" o de un tipo no reconocido se ignoran. Devuelve
 * null si el texto no contiene ni un preamp ni ningún filtro válido (p. ej.
 * una respuesta de error en HTML/JSON en vez de texto plano).
 */
object ParametricEqParser {

    private val preampRegex = Regex("""Preamp:\s*(-?[\d.]+)\s*dB""", RegexOption.IGNORE_CASE)
    private val filterRegex = Regex(
        """Filter\s+\d+:\s*(ON|OFF)\s+(\w+)\s+Fc\s+([\d.]+)\s*Hz\s+Gain\s+(-?[\d.]+)\s*dB\s+Q\s+([\d.]+)""",
        RegexOption.IGNORE_CASE
    )

    fun parse(text: String, label: String): ParametricEqProfile? {
        val preampDb = preampRegex.find(text)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0

        val bands = filterRegex.findAll(text).mapNotNull { m ->
            val (state, typeStr, fc, gain, q) = m.destructured
            if (!state.equals("ON", ignoreCase = true)) return@mapNotNull null
            val type = when (typeStr.uppercase()) {
                "PK"  -> EqBandType.PEAKING
                "LSC" -> EqBandType.LOW_SHELF
                "HSC" -> EqBandType.HIGH_SHELF
                else  -> return@mapNotNull null // tipo no soportado (p. ej. "NO" = notch, poco común en AutoEq)
            }
            EqBand(
                type = type,
                fcHz = fc.toDoubleOrNull() ?: return@mapNotNull null,
                gainDb = gain.toDoubleOrNull() ?: return@mapNotNull null,
                q = q.toDoubleOrNull() ?: 0.7
            )
        }.toList()

        if (bands.isEmpty() && preampRegex.find(text) == null) return null
        return ParametricEqProfile(label = label, preampDb = preampDb, bands = bands)
    }
}
