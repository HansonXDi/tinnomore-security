package com.tinnomore.util

import android.media.audiofx.DynamicsProcessing
import android.os.Build
import androidx.annotation.RequiresApi

/**
 * Aplica un [ParametricEqProfile] como un efecto de audio real del sistema
 * (DynamicsProcessing, atado a una sesión de audio), en vez de procesarlo a
 * mano sobre cada buffer generado como se hacía antes.
 *
 * Ventajas sobre procesar cada buffer manualmente:
 *   1. Usa el procesamiento de audio nativo del dispositivo en vez de gastar
 *      CPU en Kotlin recalculando el filtro en cada ráfaga de la prueba.
 *   2. Al estar atado a un audioSessionId (no a un buffer puntual), el mismo
 *      mecanismo se puede reutilizar más adelante para ecualizar CUALQUIER
 *      reproducción de audio de la app — no sólo los tonos sintéticos de la
 *      audiometría — con sólo atarlo a la sesión que corresponda.
 *
 * Por ahora sólo se usa durante la audiometría guiada: se activa justo antes
 * de empezar la prueba (ver AudiometryTestViewModel.startTesting) y se
 * libera al terminarla, salir o reiniciar, para no dejar un efecto de
 * sistema encendido fuera de ese flujo.
 *
 * Nota de fidelidad: a diferencia de un ecualizador paramétrico "puro",
 * DynamicsProcessing.EqBand no admite un Q independiente por banda — cada
 * banda es un filtro cuya forma depende de su posición relativa a las
 * bandas vecinas. Aun así, usar las mismas frecuencias/ganancias del preset
 * de AutoEq/Equalizer APO da una corrección mucho más fiel que no ecualizar.
 */
object HeadphoneEqEffect {

    /** Por encima de esto, el HAL de algunos fabricantes falla al configurar el efecto. */
    private const val MAX_BANDS = 16
    private const val CHANNEL_COUNT = 2

    private var dynamicsProcessing: DynamicsProcessing? = null

    @RequiresApi(Build.VERSION_CODES.P)
    fun applyEq(profile: ParametricEqProfile, sessionId: Int) {
        release()
        if (sessionId <= 0) return

        val bands = profile.bands.take(MAX_BANDS)
        if (bands.isEmpty()) return

        try {
            val config = DynamicsProcessing.Config.Builder(
                DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                CHANNEL_COUNT,
                /* preEqInUse = */ true,
                /* preEqBandCount = */ bands.size,
                /* mbcInUse = */ false,
                /* mbcBandCount = */ 0,
                /* postEqInUse = */ false,
                /* postEqBandCount = */ 0,
                /* limiterInUse = */ false
            ).build()

            val dp = DynamicsProcessing(0, sessionId, config)
            dp.setInputGainAllChannelsTo(profile.preampDb.toFloat())

            for (channel in 0 until CHANNEL_COUNT) {
                val eq = dp.getPreEqByChannelIndex(channel)
                bands.forEachIndexed { i, band ->
                    eq.setBand(i, DynamicsProcessing.EqBand(true, band.fcHz.toFloat(), band.gainDb.toFloat()))
                }
                dp.setPreEqByChannelIndex(channel, eq)
            }

            dp.enabled = true
            dynamicsProcessing = dp
        } catch (_: Exception) {
            // Si el HAL del dispositivo rechaza esta configuración, seguimos
            // sin ecualizar en vez de romper el resto de la prueba.
            release()
        }
    }

    fun release() {
        try {
            dynamicsProcessing?.enabled = false
            dynamicsProcessing?.release()
        } catch (_: Exception) {
        }
        dynamicsProcessing = null
    }
}
