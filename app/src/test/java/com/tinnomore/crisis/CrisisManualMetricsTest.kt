package com.tinnomore.crisis

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class CrisisManualMetricsTest {
    @Test fun optionalInputsStayMissingAndZeroStressIsARealValue() {
        assertEquals(0,CrisisEnteredMetrics.fromText("","","","","").toJson().length())
        val m=CrisisEnteredMetrics.fromText("110","145","90","0","75,5").toJson()
        assertEquals(75.5,m.getDouble("ambient_noise_db_spl"),0.0)
        val missing=CrisisMath.features(JSONObject(),600,2)
        val zero=CrisisMath.features(m,600,2)
        assertEquals(18,zero.size)
        assertEquals(1.0,missing[16],0.0); assertEquals(0.0,zero[16],0.0)
        assertEquals(-1.0,zero[12],0.0)
        assertTrue(m.isNull("noise_dbfs")) // Sonómetro and relative microphone are different inputs.
    }
    @Test fun invalidPairsNumbersAndStressAreRejected() {
        val cases=listOf(listOf("","120","","",""),listOf("","80","120","",""),
            listOf("NaN","","","",""),listOf("","","","1.5",""),listOf("","","","11",""),
            listOf("","","","","-10"),listOf("999","","","",""))
        for(v in cases) assertTrue(runCatching { CrisisEnteredMetrics.fromText(v[0],v[1],v[2],v[3],v[4]) }.isFailure)
    }
    @Test fun pythonV2FeaturesAndPredictionMatchIncludingLegacyModelProjection() {
        val fixture=JSONObject(javaClass.getResource("/crisis_v2_golden.json")!!.readText())
        val metrics=fixture.getJSONObject("metrics"); val minute=fixture.getInt("minute")
        val x=CrisisMath.features(metrics,minute,2); val expected=fixture.getJSONArray("features")
        x.indices.forEach { assertEquals(expected.getDouble(it),x[it],1e-12) }
        assertEquals(fixture.getDouble("prediction"),CrisisMath.predict(fixture.getJSONObject("model"),metrics,minute)!!,1e-12)
        assertEquals(CrisisMath.predict(fixture.getJSONObject("legacy"),JSONObject(),minute)!!,
            CrisisMath.predict(fixture.getJSONObject("model"),JSONObject(),minute)!!,1e-12)
    }
    @Test fun onlyProtocolVersionErrorsAreTreatedAsAnOlderServer() {
        assertTrue(crisisSchemaUnsupported("""{"detail":[{"loc":["body","schema_version"],"type":"literal_error"}]}"""))
        assertFalse(crisisSchemaUnsupported("""{"detail":[{"loc":["body","events",0,"metrics","heart_rate_bpm"]}]}"""))
        assertFalse(crisisSchemaUnsupported("not json"))
    }
}
