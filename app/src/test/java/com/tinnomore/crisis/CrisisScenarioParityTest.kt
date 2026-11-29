package com.tinnomore.crisis

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class CrisisScenarioParityTest {
    @Test fun actualServerModelAgreesWithAndroidForAllSyntheticScenarios() {
        val fixture=JSONObject(javaClass.getResource("/crisis_scenarios_043.json")!!.readText())
        val scenarios=fixture.getJSONArray("vectors")
        for(i in 0 until scenarios.length()) {
            val row=scenarios.getJSONObject(i)
            val metrics=row.getJSONObject("metrics")
            val score=CrisisMath.score(fixture.getJSONObject("baseline"),metrics)
            if(row.isNull("score")) assertNull(score) else assertEquals(row.getDouble("score"),score!!,1e-12)
            val actual=CrisisMath.features(metrics,row.getInt("minute"))
            val expected=row.getJSONArray("features")
            actual.indices.forEach { assertEquals(expected.getDouble(it),actual[it],1e-12) }
            assertEquals(row.getDouble("prediction"),CrisisMath.predict(fixture.getJSONObject("model"),metrics,row.getInt("minute"))!!,1e-12)
        }
    }
}
