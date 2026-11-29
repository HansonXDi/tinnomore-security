package com.tinnomore.sprint3

import org.junit.Test
import org.junit.Assert.*
import kotlin.math.*

class Usability052Test {
    @Test fun cropNeverExposesEmptyPixelsAtAnyAspectRatio() {
        for((w,h) in listOf(1600 to 900,900 to 1600,512 to 512)) {
            var crop=PhotoCrop()
            repeat(120){i->
                crop=crop.transform(w,h,.2f,.8f,if(i%2==0)10f else -10f,3f,if(i%3==0).7f else 1.3f)
                val b=crop.bounds(w,h)
                assertTrue(b.left>=0 && b.top>=0)
                assertTrue(b.left+b.side<=w+.01f && b.top+b.side<=h+.01f)
                assertTrue(crop.zoom in 1f..4f)
            }
        }
    }
    @Test fun pinchKeepsTheImagePointUnderTheFingers() {
        val first=PhotoCrop(2f)
        val next=first.transform(800,600,.6f,.4f,0f,0f,1.5f)
        val a=first.bounds(800,600);val b=next.bounds(800,600)
        assertEquals(a.left+.6f*a.side,b.left+.6f*b.side,.01f)
        assertEquals(a.top+.4f*a.side,b.top+.4f*b.side,.01f)
    }
    @Test fun panChangesTheCropInTheExpectedDirection() {
        val next=PhotoCrop().transform(800,400,.5f,.5f,.3f,0f,1f)
        assertTrue(next.bounds(800,400).left<200f)
        assertEquals(0f,next.bounds(800,400).top,.01f)
    }
    @Test fun pcmConversionPreservesUnityGainAndSaturatesWithoutWrapping() {
        for(sample in listOf(-32768,-20000,-100,0,100,16384,32767))assertEquals(sample.toShort(),Pcm16.encode(sample/32768.0))
        assertEquals(32767.toShort(),Pcm16.encode(1.5))
        assertEquals((-32768).toShort(),Pcm16.encode(-1.5))
    }
    @Test fun customNotchHasNoBlanketHalfVolumeGainAndKeepsChannelsSeparate() {
        val rate=48000
        val notch=StreamingNotch(rate,4000,1f,2)
        var real=0.0;var imag=0.0;var count=0
        for(i in 0 until rate*2){
            val x=.2*sin(2*PI*500*i/rate)
            val output=Pcm16.encode(notch.sample(x,0))/32768.0
            assertEquals(0.0,notch.sample(0.0,1),0.0)
            if(i>=rate){real+=output*cos(2*PI*500*i/rate);imag+=output*sin(2*PI*500*i/rate);count++}
        }
        val amplitude=2*hypot(real,imag)/count
        assertTrue("Passing amplitude=$amplitude",amplitude in 0.19..0.201)
    }
}
