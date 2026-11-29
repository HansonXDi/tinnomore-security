package com.tinnomore.sprint3

import com.tinnomore.util.GlobalNotchDesign
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import kotlin.math.*

class GlobalNotchDesignTest {
    @Test fun reported8000HzThreeOctavesRequiresMoreThan48000OutputAtDefaultDepth() {
        for (rate in listOf(44100, 48000)) {
            val error = runCatching { GlobalNotchDesign.create(8000, -24f, 3f, rate) }.exceptionOrNull()
            assertTrue(error is IllegalArgumentException)
            assertTrue(error!!.message!!.contains("supera el rango"))
            assertNotNull(GlobalNotchDesign.create(8000, -24f, 2.5f, rate))
        }
        val plan = GlobalNotchDesign.create(8000, -24f, 3f, 96000)
        assertEquals(2828.43, plan.lowerHz, .01)
        assertEquals(22627.42, plan.upperHz, .01)
    }
    @Test fun edgesAbove12000AreAllowedWhenTransitionFitsOutputRange() {
        for(rate in listOf(44100,48000)) {
            val p=GlobalNotchDesign.create(8000,-24f,1.5f,rate)
            assertEquals(13454.34,p.upperHz,.1)
            assertTrue(p.upperHz>12000)
            assertTrue(p.bands.dropLast(1).last().cutoffHz<rate/2f)
            assertNotNull(GlobalNotchDesign.create(12000,-24f,1f,rate))
        }
    }
    @Test fun rejectionDependsOnOutputRateNotAnArbitrary12000Edge() {
        assertTrue(runCatching{GlobalNotchDesign.create(12000,-24f,3f,48000)}.isFailure)
        assertTrue(runCatching{GlobalNotchDesign.create(12000,-24f,3f,96000)}.isSuccess)
    }
    @Test fun nominalEdgesHaveSpecifiedGeometricCenterAndMinus3DbOctaveWidth() {
        for (fc in listOf(250,1000,4000,12000)) for (width in listOf(.1f,.5f,1f)) {
            val plan = GlobalNotchDesign.create(fc,-24f,width,48000)
            assertEquals(fc.toDouble(), sqrt(plan.lowerHz*plan.upperHz),.00001)
            assertEquals(width.toDouble(),log2(plan.upperHz/plan.lowerHz),.00001)
            for (depth in listOf(-6f,-12f,-24f,-48f,-60f)) {
                assertEquals(-3.0,depth*GlobalNotchDesign.attenuation(plan.lowerHz,fc,width,depth),.00001)
                assertEquals(-3.0,depth*GlobalNotchDesign.attenuation(plan.upperHz,fc,width,depth),.00001)
            }
        }
    }
    @Test fun narrow4000HzNotchHasAudibleAttenuationInsteadOfFallingBetweenFixedBands() {
        val plan = GlobalNotchDesign.create(4000,-24f,.1f,48000)
        val core = plan.bands.first { it.cutoffHz >= 4000 }
        assertEquals(-24f,core.gainDb,.001f)
        assertTrue(plan.blockSize>=8192)
        assertEquals(20,plan.bands.size)
        assertEquals(24000f,plan.bands.last().cutoffHz,0f)
        assertTrue(plan.bands.zipWithNext().all { it.first.cutoffHz<it.second.cutoffHz })
        assertTrue(plan.bands.all { it.gainDb in -24f..0f })
    }
    @Test fun frameDurationSurvivesAndroidFloatAndPowerOfTwoRounding() {
        for(rate in listOf(44100,48000,96000)) for(fc in listOf(500,1000,4000)) {
            val p=GlobalNotchDesign.create(fc,-24f,.25f,rate)
            val desired=(p.frameDurationMs*rate/1000f).toInt()
            var actual=8
            while(actual<desired) actual*=2
            assertEquals(p.blockSize,actual)
        }
    }
    @Test(expected=IllegalArgumentException::class)
    fun excessiveUpperEdgeIsRejectedInsteadOfSilentlyClipped() { GlobalNotchDesign.create(12000,-24f,3f,48000) }
    @Test(expected=IllegalArgumentException::class)
    fun unresolvableNarrowBandAtHighRateIsRejected() { GlobalNotchDesign.create(250,-24f,.1f,96000) }
    @Test(expected=IllegalArgumentException::class)
    fun invalidWidthIsRejected() { GlobalNotchDesign.create(4000,-24f,Float.NaN,48000) }

    @Test fun zeroDepthIsFlatAndShallowUndefinedBandIsRejected() {
        assertTrue(GlobalNotchDesign.create(4000,0f,1f,48000).bands.all { it.gainDb==0f })
        assertTrue(runCatching { GlobalNotchDesign.create(4000,-2f,1f,48000) }.isFailure)
    }

    @Test fun exportProductionPlansForIndependentAospBench() {
        val dir=File("build/notch-bench").apply { mkdirs() }
        val index=StringBuilder("name,rate,fc,width,depth,block\n")
        var accepted=0
        for(rate in listOf(44100,48000)) for(fc in listOf(250,500,1000,2000,4000,8000,12000))
            for(width in listOf(.1f,.25f,.5f,1f,2f,3f)) {
                val p=runCatching { GlobalNotchDesign.create(fc,-24f,width,rate) }.getOrNull() ?: continue
                val name="${rate}_${fc}_${width}_production"
                File(dir,"$name.txt").writeText("$rate ${p.blockSize} ${p.bands.size}\n"+
                    p.bands.joinToString("\n") { "${it.cutoffHz} ${it.gainDb}" })
                index.append("$name,$rate,$fc,$width,-24,${p.blockSize}\n")
                accepted++
            }
        File(dir,"index.csv").writeText(index.toString())
        assertTrue(accepted>=60)
    }
}
