package com.tinnomore.crisis

import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class CrisisHealthReadingsTest {
    private val now=Instant.parse("2026-10-07T15:00:00Z")
    @Test fun newestRecentMeasuredValuesAreSelectedWithPressurePairIntact() {
        val m=CrisisHealthReadings.metrics(now,listOf(
            CrisisHealthReadings.Pulse(now.minusSeconds(90),88.0,true),
            CrisisHealthReadings.Pulse(now.minusSeconds(10),101.0,true)),listOf(
            CrisisHealthReadings.Pressure(now.minusSeconds(50),130.0,80.0,true),
            CrisisHealthReadings.Pressure(now.minusSeconds(20),125.0,75.0,true)))
        assertEquals(101.0,m.getDouble("heart_rate_bpm"),0.0)
        assertEquals(125.0,m.getDouble("systolic_mmhg"),0.0)
        assertEquals(75.0,m.getDouble("diastolic_mmhg"),0.0)
        assertEquals(3,m.length())
    }
    @Test fun staleFutureManualAndInvalidDataStayMissing() {
        val invalid=listOf(
            CrisisHealthReadings.Pulse(now.minusSeconds(301),90.0,true),
            CrisisHealthReadings.Pulse(now.plusSeconds(1),90.0,true),
            CrisisHealthReadings.Pulse(now,90.0,false),
            CrisisHealthReadings.Pulse(now,Double.NaN,true),
            CrisisHealthReadings.Pulse(now,Double.POSITIVE_INFINITY,true),
            CrisisHealthReadings.Pulse(now,0.0,true))
        val pressure=listOf(
            CrisisHealthReadings.Pressure(now.minusSeconds(301),120.0,80.0,true),
            CrisisHealthReadings.Pressure(now.plusSeconds(1),120.0,80.0,true),
            CrisisHealthReadings.Pressure(now,120.0,80.0,false),
            CrisisHealthReadings.Pressure(now,80.0,120.0,true),
            CrisisHealthReadings.Pressure(now,120.0,Double.NaN,true))
        assertEquals(0,CrisisHealthReadings.metrics(now,invalid,pressure).length())
    }
    @Test fun fiveMinuteBoundaryIsAcceptedAndOneUnavailableTypeDoesNotInventTheOther() {
        val m=CrisisHealthReadings.metrics(now,listOf(CrisisHealthReadings.Pulse(now.minusSeconds(300),90.0,true)),emptyList())
        assertEquals(1,m.length()); assertFalse(m.has("systolic_mmhg"))
        assertFalse(m.has("noise_dbfs")); assertFalse(m.has("ambient_noise_db_spl"))
    }
    @Test fun stressOnlyInputPreservesMissingVersusZeroAndNeverAddsDeviceValues() {
        assertEquals(0,CrisisEnteredMetrics.fromStress(" ").toJson().length())
        val m=CrisisEnteredMetrics.fromStress("0").toJson()
        assertEquals(1,m.length()); assertEquals(0,m.getInt("stress_0_10"))
        assertTrue(runCatching { CrisisEnteredMetrics.fromStress("1.5") }.isFailure)
        assertTrue(runCatching { CrisisEnteredMetrics.fromStress("11") }.isFailure)
    }
}
