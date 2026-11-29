package com.tinnomore.crisis

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class CrisisMathTest {
    @Test fun coldStartMissingAndAnomaly() {
        val b=CrisisMath.emptyBaseline()
        repeat(19) { CrisisMath.observe(b,JSONObject().put("noise_dbfs",-60)) }
        assertNull(CrisisMath.score(b,JSONObject().put("noise_dbfs",-10)))
        CrisisMath.observe(b,JSONObject().put("noise_dbfs",-60))
        assertNull(CrisisMath.score(b,JSONObject()))
        assertEquals(10.0,CrisisMath.score(b,JSONObject().put("noise_dbfs",-30))!!,1e-10)
    }
    @Test fun boundedRingAndMissingValues() {
        val b=CrisisMath.emptyBaseline()
        repeat(1000) { CrisisMath.observe(b,JSONObject().put("heart_rate_bpm",80)) }
        assertEquals(64,b.getJSONArray("rows").length())
        assertEquals(64,b.getJSONArray("count").getInt(1))
        assertEquals(0,b.getJSONArray("count").getInt(0))
        assertEquals(5120.0,b.getJSONArray("sums").getDouble(1),0.0)
    }
    @Test fun pythonGoldenParity() {
        val fixture=JSONObject(javaClass.getResource("/crisis_golden.json")!!.readText())
        val m=fixture.getJSONObject("metrics")
        val minute=fixture.getInt("minute")
        val x=CrisisMath.features(m,minute)
        val expected=fixture.getJSONArray("features")
        x.indices.forEach { assertEquals(expected.getDouble(it),x[it],1e-12) }
        assertEquals(fixture.getDouble("prediction"),CrisisMath.predict(fixture.getJSONObject("model"),m,minute)!!,1e-12)
        assertEquals(fixture.getDouble("score"),CrisisMath.score(fixture.getJSONObject("baseline"),m)!!,1e-12)
    }
}
