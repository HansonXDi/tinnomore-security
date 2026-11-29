package com.tinnomore.crisis

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class CrisisReviewMathTest {
    @Test fun exampleReallyCrossesInitialDetectorAndReferenceIsIndependent() {
        val baseline=CrisisReviewMath.reference()
        val score=CrisisMath.score(baseline,CrisisReviewMath.exampleMetrics())
        assertEquals(10.0,score!!,1e-9)
        assertTrue(CrisisMath.hasPattern(score,null))
        assertEquals(20,baseline.getJSONArray("rows").length())
        assertNull(CrisisMath.score(CrisisMath.emptyBaseline(),CrisisReviewMath.exampleMetrics()))
        assertTrue(CrisisReviewMath.exampleMetrics().isNull("hrv_rmssd_ms"))
        assertTrue(CrisisReviewMath.exampleMetrics().isNull("steps_5min"))
    }
    @Test fun normalReadyModelStillHasPriorityAndThresholdIsUnchanged() {
        assertFalse(CrisisMath.hasPattern(10.0,0.5))
        assertFalse(CrisisMath.hasPattern(10.0,0.1))
        assertTrue(CrisisMath.hasPattern(null,0.5001))
        assertFalse(CrisisMath.hasPattern(2.999,null))
        assertTrue(CrisisMath.hasPattern(3.0,null))
        assertFalse(CrisisMath.hasPattern(null,null))
    }
    @Test fun diagnosticScoreDoesNotBypassProductionReadiness() {
        val before=JSONObject().put("schema_version",1).put("ready",false)
            .put("coef",JSONArray(List(10) { 0.0 })).put("intercept",0.0)
        val after=JSONObject(before.toString()).put("intercept",0.2)
        val metrics=CrisisReviewMath.exampleMetrics()
        assertNull(CrisisMath.predict(after,metrics,600))
        assertEquals(0.5,CrisisReviewMath.rawScore(before,metrics,600),1e-9)
        assertEquals(0.549833997312478,CrisisReviewMath.rawScore(after,metrics,600),1e-9)
        assertEquals(0.2,CrisisReviewMath.weightChange(before,after),1e-9)
    }
}
