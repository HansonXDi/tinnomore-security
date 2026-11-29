package com.tinnomore.sprint3

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.*

data class AxisLabel(val text:String,val x:Double,val y:Double)
data class AxisFit(val slope:Double,val offset:Double,val error:Double){fun at(value:Double)=offset+slope*value}
object AudiogramAxes {
    val frequencies=listOf(250,500,1000,2000,4000,8000)
    fun hz(text:String):Int? {
        val t=text.lowercase().replace("hz","").replace(",",".").trim()
        val value=if(t.endsWith("k")) t.dropLast(1).toDoubleOrNull()?.times(1000)?.roundToInt() else t.toIntOrNull()
        return value?.takeIf{it in listOf(125,250,500,1000,2000,3000,4000,6000,8000,12000)}
    }
    fun fit(points:List<Pair<Double,Double>>):AxisFit {
        require(points.size>=3)
        val mx=points.map{it.first}.average();val my=points.map{it.second}.average()
        val variance=points.sumOf{(it.first-mx).pow(2)}
        require(variance>0)
        val slope=points.sumOf{(it.first-mx)*(it.second-my)}/variance
        val offset=my-slope*mx
        return AxisFit(slope,offset,sqrt(points.map{(it.second-offset-slope*it.first).pow(2)}.average()))
    }
}
data class ImportedAudiogram(
    val ear:String, val values:Map<Int,Int>, val note:String,
    val calibration:AudiogramCalibration?=null, val imageWidth:Int=0, val imageHeight:Int=0,
    /** Relación (Hz, dB) → imagen; permite dibujar los puntos aunque la foto esté inclinada. */
    val projection:AudiogramProjection?=null,
    /** Frecuencias leídas con poca seguridad: se resaltan en la revisión. */
    val doubtful:Set<Int> = emptySet(),
    /** Copia de la imagen analizada (sirve también para PDF y HEIC en la vista previa). */
    val previewPath:String?=null,
)

/**
 * HU-14 · Importación de audiometrías desde una imagen o PDF, procesada en el teléfono.
 * Formatos: JPEG, PNG, WebP, HEIC/HEIF, AVIF (Android 12+), BMP, GIF y PDF (primeras páginas).
 * El análisis está en [AudiogramVision] (Kotlin puro); aquí solo se decodifica y se lee el texto con ML Kit.
 */
object AudiogramImporter {
    private const val ERROR=AudiogramCurveReader.UNCLEAR
    const val MAX_BYTES=20*1024*1024
    const val FORMATS="JPEG, PNG, WebP, HEIC, AVIF, BMP, GIF o PDF"
    private const val MAX_PDF_PAGES=4

    private suspend fun bytes(context:Context,uri:Uri):ByteArray = withContext(Dispatchers.IO) {
        context.contentResolver.openInputStream(uri)?.use{input->
            val out=java.io.ByteArrayOutputStream();val buffer=ByteArray(8192);var n:Int
            while(input.read(buffer).also{n=it}!=-1){require(out.size()+n<=MAX_BYTES){"El archivo debe pesar hasta 20 MB."};out.write(buffer,0,n)};out.toByteArray()
        }?:throw IllegalArgumentException("No se pudo abrir el archivo.")
    }

    private fun isPdf(b:ByteArray)=b.size>4 && b[0]=='%'.code.toByte() && b[1]=='P'.code.toByte() && b[2]=='D'.code.toByte() && b[3]=='F'.code.toByte()

    private fun decodeImage(bytes:ByteArray):Bitmap {
        val bitmap=try {ImageDecoder.decodeBitmap(ImageDecoder.createSource(java.nio.ByteBuffer.wrap(bytes))){decoder,info,_->
            require(info.size.width.toLong()*info.size.height<=60_000_000){"La imagen supera 60 megapíxeles."}
            val scale=min(1.0,2000.0/max(info.size.width,info.size.height))
            decoder.setTargetSize(max(1,(info.size.width*scale).toInt()),max(1,(info.size.height*scale).toInt()))
            decoder.allocator=ImageDecoder.ALLOCATOR_SOFTWARE
        }}catch(e:IllegalArgumentException){throw e}
        catch(e:Exception){throw IllegalArgumentException("No se pudo leer el archivo. Formatos admitidos: $FORMATS.")}
        // Fotos HDR/HEIC de 10 bits llegan como RGBA_F16: se convierten a ARGB_8888 para leer píxeles.
        if(bitmap.config==Bitmap.Config.ARGB_8888) return bitmap
        val copy=bitmap.copy(Bitmap.Config.ARGB_8888,false) ?: return bitmap
        bitmap.recycle();return copy
    }

    /** Páginas del PDF como imágenes de 2000 px de lado mayor, sobre fondo blanco. */
    private suspend fun pdfPages(context:Context,bytes:ByteArray,maxPages:Int):List<Bitmap> = withContext(Dispatchers.IO) {
        val file=File(context.cacheDir,"audiograma-importado.pdf").also{it.writeBytes(bytes)}
        try {
            ParcelFileDescriptor.open(file,ParcelFileDescriptor.MODE_READ_ONLY).use{fd->PdfRenderer(fd).use{pdf->
                require(pdf.pageCount>0){"El PDF no tiene páginas."}
                (0 until min(maxPages,pdf.pageCount)).map{i->pdf.openPage(i).use{page->
                    val s=2000.0/max(page.width,page.height)
                    val bmp=Bitmap.createBitmap(max(1,(page.width*s).toInt()),max(1,(page.height*s).toInt()),Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(Color.WHITE)
                    page.render(bmp,null,null,PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);bmp
                }}
            }}
        }catch(e:IllegalArgumentException){throw e}
        catch(e:SecurityException){throw IllegalArgumentException("El PDF está protegido con contraseña. Exporta la página del audiograma como imagen.")}
        catch(e:Exception){throw IllegalArgumentException("No se pudo leer el PDF. Exporta la página del audiograma como imagen.")}
        finally{file.delete()}
    }

    /** Primera página (o la imagen) lista para mostrar o calibrar a mano. */
    suspend fun load(context:Context,uri:Uri):Bitmap = pages(context,uri,1).first()

    private suspend fun pages(context:Context,uri:Uri,maxPages:Int):List<Bitmap> {
        val b=bytes(context,uri)
        val list=if(isPdf(b)) pdfPages(context,b,maxPages) else listOf(withContext(Dispatchers.Default){decodeImage(b)})
        list.firstOrNull{it.width<250||it.height<250}?.let{list.forEach{bmp->bmp.recycle()};throw AudiogramReadException(AudiogramIssue.SMALL,AudiogramVision.MSG_SMALL)}
        return list
    }

    private fun pixels(bitmap:Bitmap)=IntArray(bitmap.width*bitmap.height).also{bitmap.getPixels(it,0,bitmap.width,0,0,bitmap.width,bitmap.height)}

    /** OCR de ML Kit (modelo latino incluido en la app; sin red). Se llama desde un hilo de fondo. */
    private class MlKitReader(val recognizer:TextRecognizer):AudiogramVision.TextReader {
        fun labels(bitmap:Bitmap):List<AxisLabel> = Tasks.await(recognizer.process(InputImage.fromBitmap(bitmap,0)))
            .textBlocks.flatMap{it.lines}.flatMap{it.elements}
            .mapNotNull{el->el.boundingBox?.let{AxisLabel(el.text,it.exactCenterX().toDouble(),it.exactCenterY().toDouble())}}
        override fun read(px:IntArray,w:Int,h:Int):List<AxisLabel> {
            val bmp=Bitmap.createBitmap(px,w,h,Bitmap.Config.ARGB_8888)
            try {return labels(bmp)} finally {bmp.recycle()}
        }
    }

    suspend fun read(context:Context,uri:Uri,ear:String,calibration:AudiogramCalibration?=null):ImportedAudiogram = withContext(Dispatchers.Default) {
        require(ear in listOf("LEFT","RIGHT")) {"Selecciona el oído antes de importar."}
        val list=pages(context,uri,if(calibration!=null) 1 else MAX_PDF_PAGES)
        try {
            if(calibration!=null) return@withContext extractCalibrated(list.first(),ear,calibration).withPreview(context,list.first())
            val recognizer=TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            try {
                // En un PDF se prueba cada página hasta encontrar el audiograma; se informa el error de la primera.
                var firstError:Exception?=null
                for(bitmap in list) {
                    currentCoroutineContext().ensureActive()
                    try {return@withContext extract(bitmap,ear,MlKitReader(recognizer)).withPreview(context,bitmap)}
                    catch(e:AudiogramReadException){if(firstError==null||(firstError as? AudiogramReadException)?.issue==AudiogramIssue.NO_GRID)firstError=e}
                }
                throw firstError ?: IllegalArgumentException(ERROR)
            } finally {recognizer.close()}
        } finally {list.forEach{it.recycle()}}
    }

    private suspend fun ImportedAudiogram.withPreview(context:Context,bitmap:Bitmap):ImportedAudiogram = withContext(Dispatchers.IO) {
        // Nombre único: Coil no debe mostrar la revisión anterior desde su caché.
        context.cacheDir.listFiles{f->f.name.startsWith("audiograma-revision")}?.forEach{it.delete()}
        val file=File(context.cacheDir,"audiograma-revision-${System.currentTimeMillis()}.jpg")
        runCatching{file.outputStream().use{bitmap.compress(Bitmap.CompressFormat.JPEG,90,it)}}
            .fold({copy(previewPath=file.path)},{this@withPreview})
    }

    private fun earName(ear:String)=if(ear=="LEFT")"izquierdo (curva azul)" else "derecho (curva roja)"

    private fun toImported(r:VisionResult,ear:String,w:Int,h:Int,calibration:AudiogramCalibration?):ImportedAudiogram {
        val missing=AudiogramAxes.frequencies.filter{it !in r.values}
        val doubtful=r.doubtful.filter{it in r.values}
        val note=buildString {
            append("Lectura automática del oído ${earName(ear)}. Compara cada valor con tu examen antes de usarlo.")
            if(doubtful.isNotEmpty()) append(" Revisa con atención: ${doubtful.joinToString()} Hz.")
            if(missing.isNotEmpty()) append(" No se pudieron leer: ${missing.joinToString()} Hz. Complétalos con tu examen.")
        }
        return ImportedAudiogram(ear,r.values,note,calibration,w,h,r.projection,r.doubtful)
    }

    internal fun extractCalibrated(bitmap:Bitmap,ear:String,calibration:AudiogramCalibration):ImportedAudiogram =
        toImported(AudiogramVision.analyzeCalibrated(pixels(bitmap),bitmap.width,bitmap.height,ear,calibration),ear,bitmap.width,bitmap.height,calibration)

    internal fun extract(bitmap:Bitmap,ear:String,reader:AudiogramVision.TextReader):ImportedAudiogram {
        val px=pixels(bitmap)
        // Primera pasada de OCR sobre la imagen completa; si no alcanza, AudiogramVision vuelve a leer
        // el gráfico ya enderezado y ampliado.
        val labels=runCatching{reader.read(px,bitmap.width,bitmap.height)}.getOrDefault(emptyList())
        return toImported(AudiogramVision.analyze(px,bitmap.width,bitmap.height,labels,ear,reader),ear,bitmap.width,bitmap.height,null)
    }
}
