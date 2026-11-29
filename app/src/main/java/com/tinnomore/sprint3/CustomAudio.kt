package com.tinnomore.sprint3

import android.content.Context
import android.media.*
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

data class ProcessedAudio(val file:File,val rate:Int,val channels:Int,val durationMs:Long,val frequency:Int,val width:Float,val sourceName:String="Audio")
object CustomAudio {
    suspend fun deleteSaved(context:Context,userId:Long,file:File)=withContext(Dispatchers.IO) {
        require(com.tinnomore.data.SessionManager(context).savedUserId.first()==userId) { "Tu sesión cambió." }
        val directory=File(context.filesDir,"custom_audio/$userId").canonicalFile
        require(file.canonicalFile.parentFile==directory && file.extension=="wav") { "Este audio no pertenece a tu biblioteca." }
        check(!file.exists() || file.delete()) { "No se pudo borrar el audio. Intenta nuevamente." }
    }
    fun displayName(context:Context,uri:Uri):String = runCatching {
        context.contentResolver.query(uri,arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),null,null,null)?.use { cursor ->
            if(cursor.moveToFirst()) cursor.getString(0)?.takeIf{it.isNotBlank()} else null
        }
    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf{it.isNotBlank()} ?: "Audio"
    const val LIMIT_BYTES=50*1024*1024
    const val LIMIT_SECONDS=20*60
    suspend fun process(context:Context,uri:Uri,frequency:Int,width:Float,onProgress:(Float)->Unit):ProcessedAudio=withContext(Dispatchers.IO){
        val input=File(context.cacheDir,"custom-input-${java.util.UUID.randomUUID()}")
        val output=File(context.cacheDir,CustomAudioNames.output(displayName(context,uri),frequency,java.util.UUID.randomUUID().toString()))
        val extractor=MediaExtractor()
        var decoder:MediaCodec?=null
        try {
            context.contentResolver.openInputStream(uri)?.use {source->input.outputStream().use {sink->
                val buffer=ByteArray(16384);var bytes=0;var count:Int
                while(source.read(buffer).also{count=it}!=-1){currentCoroutineContext().ensureActive();bytes+=count;require(bytes<=LIMIT_BYTES){"El archivo supera 50 MB. Usa MP3 o WAV de hasta 20 minutos."};sink.write(buffer,0,count)}
            }}?:error("No se pudo abrir el archivo.")
            val header=ByteArray(12);input.inputStream().use{it.read(header)}
            val wav=header.size==12 && String(header,0,4,Charsets.US_ASCII)=="RIFF" && String(header,8,4,Charsets.US_ASCII)=="WAVE"
            try { extractor.setDataSource(input.path) } catch (e:Exception) {
                throw IllegalArgumentException("Formato no soportado o archivo dañado. Selecciona un archivo MP3 o WAV PCM.",e)
            }
            val index=(0 until extractor.trackCount).firstOrNull{extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/")==true}
                ?:throw IllegalArgumentException("Formato no soportado. Selecciona un archivo MP3 o WAV.")
            val format=extractor.getTrackFormat(index);val mime=format.getString(MediaFormat.KEY_MIME)!!
            require(mime=="audio/mpeg" || wav && mime=="audio/raw"){"Formato no soportado. Selecciona MP3 o WAV PCM."}
            val duration=if(format.containsKey(MediaFormat.KEY_DURATION))format.getLong(MediaFormat.KEY_DURATION)else 0
            require(duration<=LIMIT_SECONDS*1_000_000L){"El archivo supera 20 minutos."}
            extractor.selectTrack(index)
            var rate=format.getInteger(MediaFormat.KEY_SAMPLE_RATE);var channels=format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var encoding=if(format.containsKey(MediaFormat.KEY_PCM_ENCODING))format.getInteger(MediaFormat.KEY_PCM_ENCODING)else AudioFormat.ENCODING_PCM_16BIT
            var filter=StreamingNotch(rate,frequency,width,channels)
            var count=0L
            RandomAccessFile(output,"rw").use {sink->
                sink.write(ByteArray(44))
                fun consume(data:ByteBuffer){
                    data.order(ByteOrder.LITTLE_ENDIAN)
                    require(encoding in listOf(AudioFormat.ENCODING_PCM_16BIT,AudioFormat.ENCODING_PCM_FLOAT)){"Este WAV usa una codificación no compatible. Usa PCM de 16 bits o MP3."}
                    val bytes=if(encoding==AudioFormat.ENCODING_PCM_FLOAT)4 else 2
                    require(data.remaining()%(bytes*channels)==0){"El audio contiene muestras incompletas."}
                    val out=ByteArray(data.remaining()/bytes*2);val target=ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
                    while(data.remaining()>=bytes){
                        val sample=if(bytes==4)data.float.toDouble() else data.short/32768.0
                        val filtered=filter.sample(sample,(count%channels).toInt())
                        target.putShort(Pcm16.encode(filtered));count++
                    }
                    require(count/channels<=rate.toLong()*LIMIT_SECONDS){"El archivo supera 20 minutos."}
                    sink.write(out)
                    if(duration>0)onProgress((count.toDouble()/channels/rate*1_000_000/duration).toFloat().coerceIn(0f,1f))
                }
                if(mime=="audio/raw"){
                    val buffer=ByteBuffer.allocate(256*1024)
                    while(true){currentCoroutineContext().ensureActive();buffer.clear();val size=extractor.readSampleData(buffer,0);if(size<0)break;buffer.position(0);buffer.limit(size);consume(buffer);extractor.advance()}
                }else{
                    val codec=MediaCodec.createDecoderByType(mime);decoder=codec;codec.configure(format,null,null,0);codec.start()
                    var inputDone=false;var outputDone=false;val info=MediaCodec.BufferInfo()
                    var lastOutput=android.os.SystemClock.elapsedRealtime()
                    while(!outputDone){
                        currentCoroutineContext().ensureActive()
                        check(android.os.SystemClock.elapsedRealtime()-lastOutput<30_000){"El archivo no pudo decodificarse."}
                        if(!inputDone){val slot=codec.dequeueInputBuffer(10000);if(slot>=0){val buffer=codec.getInputBuffer(slot)!!;val size=extractor.readSampleData(buffer,0)
                            if(size<0){codec.queueInputBuffer(slot,0,0,0,MediaCodec.BUFFER_FLAG_END_OF_STREAM);inputDone=true}
                            else{codec.queueInputBuffer(slot,0,size,extractor.sampleTime,0);extractor.advance()}
                        }}
                        val slot=codec.dequeueOutputBuffer(info,10000)
                        if(slot==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED){
                            val actual=codec.outputFormat;require(count==0L){"El audio cambia de formato durante la reproducción."}
                            rate=actual.getInteger(MediaFormat.KEY_SAMPLE_RATE);channels=actual.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            encoding=if(actual.containsKey(MediaFormat.KEY_PCM_ENCODING))actual.getInteger(MediaFormat.KEY_PCM_ENCODING)else AudioFormat.ENCODING_PCM_16BIT
                            filter=StreamingNotch(rate,frequency,width,channels)
                        }else if(slot>=0){
                            lastOutput=android.os.SystemClock.elapsedRealtime()
                            try{if(info.size>0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG==0){val data=codec.getOutputBuffer(slot)!!;data.position(info.offset);data.limit(info.offset+info.size);consume(data)}}finally{codec.releaseOutputBuffer(slot,false)}
                            outputDone=info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM!=0
                        }
                    }
                }
                require(count>0){"El archivo no contiene audio."}
                val dataSize=count*2;require(dataSize<Int.MAX_VALUE)
                val h=ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
                h.put("RIFF".toByteArray()).putInt(dataSize.toInt()+36).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(channels.toShort()).putInt(rate).putInt(rate*channels*2).putShort((channels*2).toShort()).putShort(16).put("data".toByteArray()).putInt(dataSize.toInt())
                sink.seek(0);sink.write(h.array())
            }
            onProgress(1f)
            ProcessedAudio(output,rate,channels,count/channels*1000/rate,frequency,width,displayName(context,uri))
        } catch(e:Exception){output.delete();throw e}
        finally{runCatching{decoder?.stop();decoder?.release()};extractor.release();input.delete()}
    }
    suspend fun save(context:Context,userId:Long,audio:ProcessedAudio):File=withContext(Dispatchers.IO){
        require(com.tinnomore.data.SessionManager(context).savedUserId.first()==userId){"Tu sesión cambió."}
        val dir=File(context.filesDir,"custom_audio/$userId").apply{mkdirs()}
        val name=CustomAudioNames.output(audio.sourceName,audio.frequency,java.util.UUID.randomUUID().toString())
        val temp=File(dir,"$name.tmp");val output=File(dir,name)
        try{audio.file.copyTo(temp);check(temp.renameTo(output));output}catch(e:Exception){temp.delete();throw e}
    }
}
