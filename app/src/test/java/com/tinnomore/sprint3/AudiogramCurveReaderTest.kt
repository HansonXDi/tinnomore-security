package com.tinnomore.sprint3

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class AudiogramCurveReaderTest {
    private val w=800;private val h=700
    private val axes=AudiogramCalibration(.1f,.1f,.9f,.9f)
    private val expected=listOf(10,20,30,50,60,40)
    private fun image(a:AudiogramCalibration=axes,grid:Boolean=true,color:Int=0xff0000ff.toInt(),connected:Boolean=false,missing:Int?=null,shaded:Boolean=false):IntArray {
        val p=IntArray(w*h){if(shaded){val v=240-70*(it/w)/h;0xff000000.toInt() or(v shl 16)or(v shl 8)or v}else -1}
        val gridColour=if(shaded)0xff777777.toInt() else 0xffbbbbbb.toInt()
        fun dot(x:Int,y:Int,c:Int,r:Int=1){for(yy in max(0,y-r)..min(h-1,y+r))for(xx in max(0,x-r)..min(w-1,x+r))p[yy*w+xx]=c}
        if(grid){
            for(db in a.topDb..a.bottomDb step 10){val y=(a.y(db)*(h-1)).roundToInt();for(x in (a.left*(w-1)).roundToInt()..(a.right*(w-1)).roundToInt())dot(x,y,gridColour,0)}
            for(f in listOf(125,250,500,1000,2000,4000,8000)){if(f<a.firstHz)continue;val x=(a.x(f)*(w-1)).roundToInt();for(y in (a.top*(h-1)).roundToInt()..(a.bottom*(h-1)).roundToInt())dot(x,y,gridColour,0)}
        }
        val points=AudiogramCurveReader.frequencies.zip(expected).map{(f,db)->(a.x(f)*(w-1)).roundToInt() to (a.y(db)*(h-1)).roundToInt()}
        for((i,point) in points.withIndex()){
            if(i==missing)continue
            dot(point.first,point.second,color,3)
            if(connected && i>0 && i-1!=missing){val prev=points[i-1];for(x in prev.first..point.first){val t=(x-prev.first).toDouble()/(point.first-prev.first);dot(x,(prev.second+(point.second-prev.second)*t).roundToInt(),color,1)}}
        }
        return p
    }
    @Test fun readsGridOnGreyShadedBackground() {
        val result=AudiogramCurveReader.read(image(shaded=true,connected=true),w,h,"LEFT",axes)
        expected.zip(result.values).forEach{(a,b)->assertTrue(abs(a-b)<=1)}
    }
    @Test fun readsBrightAndDarkColoursIncludingConnectedCurves() {
        for((ear,color) in listOf("LEFT" to 0xff0000ff.toInt(),"LEFT" to 0xff193c96.toInt(),"RIGHT" to 0xffff0000.toInt())) {
            val result=AudiogramCurveReader.read(image(color=color,connected=true),w,h,ear,axes)
            assertEquals(6,result.size)
            expected.zip(result.values).forEach{(a,b)->assertTrue(abs(a-b)<=1)}
        }
    }
    @Test fun calibrationUsesActualVerticalScaleInsteadOfFixed100db() {
        for(bottom in listOf(80,100,120)) {
            val a=axes.copy(topDb=0,bottomDb=bottom,firstHz=250)
            val result=AudiogramCurveReader.read(image(a),w,h,"LEFT",a)
            expected.zip(result.values).forEach{(x,y)->assertTrue(abs(x-y)<=1)}
        }
    }
    @Test fun missingPointIsNotFilledOrInterpolated() {
        val result=AudiogramCurveReader.read(image(missing=3),w,h,"LEFT",axes)
        assertEquals(5,result.size);assertFalse(result.containsKey(2000))
    }
    @Test fun twoSameColourCurvesAtOneFrequencyAreLeftForReview() {
        val p=image();val x=(axes.x(1000)*(w-1)).roundToInt();val y=(axes.y(70)*(h-1)).roundToInt()
        for(yy in y-3..y+3)for(xx in x-3..x+3)p[yy*w+xx]=0xff0000ff.toInt()
        val result=AudiogramCurveReader.read(p,w,h,"LEFT",axes)
        assertFalse(result.containsKey(1000));assertEquals(5,result.size)
    }
    @Test fun colouredSpotsWithoutGridAreRejected() {
        assertTrue(runCatching{AudiogramCurveReader.read(image(grid=false),w,h,"LEFT",axes)}.isFailure)
    }
    @Test fun wrongEarAndBlankImageAreRejected() {
        assertTrue(runCatching{AudiogramCurveReader.read(image(),w,h,"RIGHT",axes)}.isFailure)
        assertTrue(runCatching{AudiogramCurveReader.read(IntArray(w*h){-1},w,h,"LEFT",axes)}.isFailure)
    }
    @Test fun invalidOrReversedCalibrationCannotProduceValues() {
        for(a in listOf(axes.copy(left=.95f),axes.copy(top=Float.NaN),axes.copy(firstHz=1000),axes.copy(bottomDb=0))) {
            assertTrue(runCatching{AudiogramCurveReader.read(image(),w,h,"LEFT",a)}.isFailure)
        }
    }
}
