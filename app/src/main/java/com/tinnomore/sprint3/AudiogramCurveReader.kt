package com.tinnomore.sprint3

import kotlin.math.*

/** Explicit axis calibration, in image coordinates normalized to 0..1. No inferred clinical values. */
data class AudiogramCalibration(
    val left: Float, val top: Float, val right: Float, val bottom: Float,
    val firstHz: Int = 125, val lastHz: Int = 8000,
    val topDb: Int = -10, val bottomDb: Int = 120
) {
    fun validate() {
        require(listOf(left, top, right, bottom).all { it.isFinite() && it in 0f..1f } &&
            right-left >= .15f && bottom-top >= .15f) { "Marca dos esquinas opuestas del mismo gráfico, de arriba a la izquierda hacia abajo a la derecha." }
        require(firstHz in listOf(125,250) && lastHz in listOf(8000,12000) &&
            topDb in -10..10 && bottomDb in 60..120 && bottomDb-topDb >= 60) { "Revisa los números de los extremos del gráfico." }
    }
    fun x(hz: Int): Float = left + (right-left) * (log2(hz.toDouble()/firstHz)/log2(lastHz.toDouble()/firstHz)).toFloat()
    fun y(db: Int): Float = top + (bottom-top) * (db-topDb).toFloat()/(bottomDb-topDb)
}

/** Adaptation of the notebook's colour/coordinate approach. Handles each ear and connected curves;
 * requires calibrated axes and a visible grid, and leaves ambiguous/missing points blank.
 */
object AudiogramCurveReader {
    val frequencies = listOf(250,500,1000,2000,4000,8000)
    const val UNCLEAR = "No se pudo leer una curva con suficiente claridad. Usa una imagen nítida y de frente, con la cuadrícula y sus números visibles, o ingresa los valores manualmente."

    fun read(pixels: IntArray, width: Int, height: Int, ear: String, axes: AudiogramCalibration): Map<Int,Int> {
        axes.validate()
        require(ear in listOf("LEFT","RIGHT")) { "Selecciona el oído." }
        require(width >= 300 && height >= 250 && pixels.size == width*height) { UNCLEAR }
        val x0=(axes.left*(width-1)).roundToInt(); val x1=(axes.right*(width-1)).roundToInt()
        val y0=(axes.top*(height-1)).roundToInt(); val y1=(axes.bottom*(height-1)).roundToInt()
        require(x1-x0>=140 && y1-y0>=140) { "El gráfico seleccionado es demasiado pequeño. Acércate al tomar la fotografía." }
        fun neutral(p: Int): Boolean {
            val r=(p shr 16)and 255;val g=(p shr 8)and 255;val b=p and 255
            return maxOf(r,g,b)-minOf(r,g,b)<40 && (r+g+b)/3<235 && ((p ushr 24)and 255)>200
        }
        fun lineCount(indices: List<Int>): Int {
            var count=0;var previous=-100
            for(i in indices){if(i-previous>4)count++;previous=i}
            return count
        }
        fun light(p:Int):Int = (((p shr 16)and 255)+((p shr 8)and 255)+(p and 255))/3
        fun gridPixel(x:Int,y:Int,vertical:Boolean):Boolean {
            val p=pixels[y*width+x]
            if(!neutral(p))return false
            val d=max(3,((if(vertical)width else height)*.004).roundToInt())
            val before=if(vertical)pixels[y*width+max(0,x-d)] else pixels[max(0,y-d)*width+x]
            val after=if(vertical)pixels[y*width+min(width-1,x+d)] else pixels[min(height-1,y+d)*width+x]
            return light(p)+12 < (light(before)+light(after))/2
        }
        // A set of coloured spots alone must not be accepted as an audiogram.
        val vertical=(x0..x1).filter { x -> (y0..y1).count { y -> gridPixel(x,y,true) } > (y1-y0)*.48 }
        val horizontal=(y0..y1).filter { y -> (x0..x1).count { x -> gridPixel(x,y,false) } > (x1-x0)*.48 }
        require(lineCount(vertical)>=4 && lineCount(horizontal)>=4) { "No se distingue la cuadrícula de una audiometría. Usa una imagen nítida, de frente y con los ejes completos." }
        fun curve(p: Int): Boolean {
            val r=(p shr 16)and 255;val g=(p shr 8)and 255;val b=p and 255
            if(((p ushr 24)and 255)<200 || maxOf(r,g,b)<55) return false
            return if(ear=="LEFT") b>r*1.2 && b>g*1.1 else r>b*1.2 && r>g*1.1
        }
        val pixelsPerDb=(y1-y0).toDouble()/(axes.bottomDb-axes.topDb)
        val radius=max(2,((x1-x0)*.004).roundToInt())
        val result=linkedMapOf<Int,Int>()
        for(hz in frequencies) {
            val x=(axes.x(hz)*(width-1)).roundToInt()
            val rows=(y0..y1).filter { y ->
                (max(0,x-radius)..min(width-1,x+radius)).count { xx -> curve(pixels[y*width+xx]) } >= 2
            }
            val clusters=mutableListOf<MutableList<Int>>()
            for(y in rows) {
                if(clusters.isEmpty() || y-clusters.last().last()>max(2,(pixelsPerDb*1.5).roundToInt())) clusters.add(mutableListOf(y))
                else clusters.last().add(y)
            }
            // Do not choose between bone/air curves or two readings of the same colour.
            if(clusters.size!=1) continue
            val cluster=clusters.single()
            if(cluster.size<2 || cluster.last()-cluster.first()>pixelsPerDb*18) continue
            val db=(axes.topDb+(cluster[cluster.size/2]-y0)/pixelsPerDb).roundToInt()
            if(db in -10..120) result[hz]=db
        }
        require(result.size>=4) { "No se distinguen al menos cuatro puntos de la curva ${if(ear=="LEFT")"azul del oído izquierdo" else "roja del oído derecho"}. Revisa el oído, las esquinas o usa una foto más clara." }
        return result
    }
}
