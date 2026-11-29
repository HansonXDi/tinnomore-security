package com.tinnomore.util

import android.media.audiofx.AudioEffect
import android.media.audiofx.DynamicsProcessing
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import kotlinx.coroutines.flow.MutableStateFlow

/** Global output effect; support of session zero depends on device/route.
 * Its DSP plan is independently measured against AOSP DPFrequency.
 */
@RequiresApi(Build.VERSION_CODES.P)
object GlobalNotchEffect {
    const val FAILURE = "El filtro notch no pudo ser aplicado. Por favor revisa si hay otro ecualizador o modificador de audio activo."
    val error = MutableStateFlow<String?>(null)
    private const val TAG = "GlobalNotchEffect"
    private var dp: DynamicsProcessing? = null
    private var activePlan: GlobalNotchPlan? = null
    private var outputRate = 48000
    val isSupported: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P

    internal fun configuration(plan: GlobalNotchPlan): DynamicsProcessing.Config =
        DynamicsProcessing.Config.Builder(
            DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
            2, false, 0, false, 0, true, GlobalNotchDesign.BAND_COUNT, true
        ).setPreferredFrameDuration(plan.frameDurationMs).build()

    internal fun applyPlan(effect: DynamicsProcessing, plan: GlobalNotchPlan) {
        val eq = DynamicsProcessing.Eq(true, true, GlobalNotchDesign.BAND_COUNT)
        plan.bands.forEachIndexed { index, band ->
            eq.setBand(index, DynamicsProcessing.EqBand(true, band.cutoffHz, band.gainDb))
        }
        effect.setPostEqAllChannelsTo(eq)
    }

    @Synchronized
    fun start(fcHz: Int, depthDb: Float = -24f, widthOctaves: Float = 1f, sampleRate: Int = 48000) {
        release()
        outputRate = sampleRate
        error.value = null
        try {
            val plan = GlobalNotchDesign.create(fcHz, depthDb, widthOctaves, sampleRate)
            val effect = DynamicsProcessing(100, 0, configuration(plan))
            dp = effect
            applyPlan(effect, plan)
            check(effect.setEnabled(true) == AudioEffect.SUCCESS && effect.enabled && effect.hasControl())
            activePlan = plan
            effect.setControlStatusListener { _, control ->
                synchronized(this) {
                    if (!control && dp === effect) { error.value = FAILURE; release() }
                }
            }
            effect.setEnableStatusListener { _, enabled ->
                synchronized(this) {
                    if (!enabled && dp === effect) { error.value = FAILURE; release() }
                }
            }
            Log.i(TAG, "Notch: fc=${fcHz}Hz width=${widthOctaves}oct fs=$sampleRate FFT=${plan.blockSize}")
        } catch (e: Exception) { fail(e) }
    }

    @Synchronized
    fun update(fcHz: Int, depthDb: Float = -24f, widthOctaves: Float = 1f, sampleRate: Int = outputRate) {
        try {
            val plan = GlobalNotchDesign.create(fcHz, depthDb, widthOctaves, sampleRate)
            val effect = dp
            if (effect == null || activePlan?.blockSize != plan.blockSize || outputRate != sampleRate) {
                start(fcHz, depthDb, widthOctaves, sampleRate)
                return
            }
            if (plan == activePlan) return
            applyPlan(effect, plan)
            check(effect.enabled && effect.hasControl())
            activePlan = plan
        } catch (e: Exception) { fail(e) }
    }

    private fun fail(e: Exception) {
        Log.e(TAG, "No se pudo configurar el filtro global", e)
        release()
        error.value = if (e is IllegalArgumentException) e.message ?: FAILURE else FAILURE
    }

    @Synchronized
    fun release() {
        val effect = dp
        dp = null
        activePlan = null
        runCatching { effect?.setControlStatusListener(null) }
        runCatching { effect?.setEnableStatusListener(null) }
        runCatching { effect?.enabled = false }
        runCatching { effect?.release() }
    }

    val isActive: Boolean @Synchronized get() =
        runCatching { dp?.let { it.enabled && it.hasControl() } == true }.getOrDefault(false)
}
