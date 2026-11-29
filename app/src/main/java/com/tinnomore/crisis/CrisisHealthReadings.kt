package com.tinnomore.crisis

import org.json.JSONObject
import java.time.Instant

/** Input bounds mirror the existing API, not clinical thresholds or a diagnosis. */
internal object CrisisHealthReadings {
    const val MAX_AGE_SECONDS=300L
    data class Pulse(val time: Instant,val bpm: Double,val measured: Boolean)
    data class Pressure(val time: Instant,val systolic: Double,val diastolic: Double,val measured: Boolean)

    fun metrics(now: Instant,pulses: List<Pulse>,pressures: List<Pressure>): JSONObject {
        val cutoff=now.minusSeconds(MAX_AGE_SECONDS)
        fun recent(time: Instant)=!time.isBefore(cutoff) && !time.isAfter(now)
        return JSONObject().apply {
            pulses.asSequence().filter { it.measured && recent(it.time) && it.bpm in 20.0..250.0 }
                .maxByOrNull { it.time }?.let { put("heart_rate_bpm",it.bpm) }
            pressures.asSequence().filter { it.measured && recent(it.time) &&
                it.systolic in 40.0..300.0 && it.diastolic in 20.0..200.0 && it.systolic>it.diastolic }
                .maxByOrNull { it.time }?.let {
                    // Always keep the pair from one measurement; never mix different records.
                    put("systolic_mmhg",it.systolic); put("diastolic_mmhg",it.diastolic)
                }
        }
    }
}
