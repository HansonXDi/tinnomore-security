package com.tinnomore.crisis

import org.json.JSONObject

/** Optional measured/reported values, never placeholders for unavailable sensors. */
data class CrisisEnteredMetrics(val heartRate: Double?=null,val systolic: Double?=null,
    val diastolic: Double?=null,val stress: Int?=null,val ambientNoise: Double?=null) {
    fun toJson(): JSONObject {
        fun valid(value: Double?,min: Double,max: Double)=value==null || (value.isFinite() && value in min..max)
        require(valid(heartRate,20.0,250.0)) { "Revisa el pulso: ingresa un valor entre 20 y 250 lpm." }
        require(valid(systolic,40.0,300.0) && valid(diastolic,20.0,200.0)) { "Revisa los valores de presión arterial." }
        require((systolic==null)==(diastolic==null)) { "Ingresa ambos valores de presión o deja los dos vacíos." }
        require(systolic==null || systolic>diastolic!!) { "La presión sistólica debe ser mayor que la diastólica." }
        require(stress==null || stress in 0..10) { "El estrés debe ser un número entero entre 0 y 10." }
        require(valid(ambientNoise,0.0,140.0)) { "Revisa el ruido: ingresa una lectura entre 0 y 140 dB." }
        return JSONObject().apply {
            heartRate?.let { put("heart_rate_bpm",it) }
            systolic?.let { put("systolic_mmhg",it) }
            diastolic?.let { put("diastolic_mmhg",it) }
            stress?.let { put("stress_0_10",it) }
            ambientNoise?.let { put("ambient_noise_db_spl",it) }
        }
    }
    companion object {
        /** The quick form asks only for perceived stress; other measurements come from devices. */
        fun fromStress(text: String)=fromText("","","",text,"")
        fun fromText(heart: String,sys: String,dia: String,stress: String,noise: String): CrisisEnteredMetrics {
            fun number(text: String,label: String): Double? {
                if(text.isBlank()) return null
                return text.trim().replace(',','.').toDoubleOrNull()?.takeIf { it.isFinite() }
                    ?:throw IllegalArgumentException("Ingresa un número válido para $label, o deja el campo vacío.")
            }
            val level=if(stress.isBlank()) null else stress.trim().toIntOrNull()
                ?:throw IllegalArgumentException("El estrés debe ser un número entero entre 0 y 10.")
            return CrisisEnteredMetrics(number(heart,"el pulso"),number(sys,"la presión sistólica"),
                number(dia,"la presión diastólica"),level,number(noise,"el ruido ambiental")).also { it.toJson() }
        }
    }
}
