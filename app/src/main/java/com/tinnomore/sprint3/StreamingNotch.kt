package com.tinnomore.sprint3

import kotlin.math.*

/** RBJ notch with independent state for each decoded PCM channel. */
class StreamingNotch(rate:Int,frequency:Int,width:Float,channels:Int) {
    private val states=Array(channels){DoubleArray(4)}
    private val coefficients:DoubleArray
    init {
        require(channels in 1..2 && rate in 8000..192000)
        require(frequency in 250..12000 && frequency < rate*.45) {"La frecuencia elegida es demasiado alta para este archivo. Usa un audio de 44,1 o 48 kHz."}
        require(width.isFinite() && width in .1f..3f)
        val w=2*PI*frequency/rate;val alpha=sin(w)*sinh(ln(2.0)/2*width*w/sin(w));val a0=1+alpha
        coefficients=doubleArrayOf(1/a0,-2*cos(w)/a0,1/a0,-2*cos(w)/a0,(1-alpha)/a0)
    }
    fun sample(input:Double,channel:Int):Double {
        require(input.isFinite())
        val s=states[channel];val c=coefficients
        val out=c[0]*input+c[1]*s[0]+c[2]*s[1]-c[3]*s[2]-c[4]*s[3]
        s[1]=s[0];s[0]=input;s[3]=s[2];s[2]=out
        return out
    }
}
