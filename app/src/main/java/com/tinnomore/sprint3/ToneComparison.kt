package com.tinnomore.sprint3

import android.content.Context
import android.media.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.tinnomore.data.db.entity.AudiometryProfile
import com.tinnomore.service.TherapyPlaybackService
import com.tinnomore.ui.components.AppTopBar
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.math.*

/** Small digital amplitude; not a calibrated acoustic output or a hearing test. */
class ComparisonTone(private val context:Context) {
    @Volatile var frequency=4000.0
    @Volatile var level=15.0
    /** 0.5.10: tipo de sonido; puede cambiarse mientras suena. */
    @Volatile var kind=ToneKind.PURE
    val playing=MutableStateFlow(false)
    val error=MutableStateFlow<String?>(null)
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private var generation=0L
    private var job:Job?=null
    private val manager=context.getSystemService(AudioManager::class.java)
    private val attributes=AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
    private val focus=AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        .setAudioAttributes(attributes).setOnAudioFocusChangeListener{if(it!=AudioManager.AUDIOFOCUS_GAIN)stop()}.build()
    fun start(ear:String) {
        val previous=job
        stop();error.value=null
        val token=generation
        job=scope.launch {
            previous?.join()
            ensureActive()
            if(token!=generation)return@launch
            if(manager.requestAudioFocus(focus)!=AudioManager.AUDIOFOCUS_REQUEST_GRANTED){error.value="El audio está ocupado. Intenta nuevamente.";return@launch}
            playing.value=true
            var track:AudioTrack?=null
            try {
                TherapyPlaybackService.stopForLogout(context)
                com.tinnomore.data.NotchSettingsStore(context).setEnabled(false)
                com.tinnomore.service.GlobalNotchService.stop(context)
                withContext(Dispatchers.Default) {
                val rate=48000
                val output=AudioTrack.Builder().setAudioAttributes(attributes).setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
                    .setTransferMode(AudioTrack.MODE_STREAM).setBufferSizeInBytes(max(4096,AudioTrack.getMinBufferSize(rate,AudioFormat.CHANNEL_OUT_STEREO,AudioFormat.ENCODING_PCM_16BIT))).build()
                track=output
                output.play()
                val samples=ShortArray(960)
                val synth=ToneSynth(rate)
                var gain=0.0;var hz=frequency
                var frames=0
                while(isActive && frames<rate*20){
                    for(i in 0 until 480){
                        hz+=(frequency.coerceIn(250.0,12000.0)-hz)*0.002
                        val target=0.1*(level.coerceIn(0.0,100.0)/100).pow(2)
                        gain+=(target-gain)*0.002
                        val tail=((rate*20-frames-i).toDouble()/480).coerceIn(0.0,1.0)
                        val sample=(synth.next(kind,hz)*gain*tail*32767).roundToInt().coerceIn(-32767,32767).toShort()
                        samples[2*i]=if(ear=="RIGHT")0 else sample
                        samples[2*i+1]=if(ear=="LEFT")0 else sample
                    }
                    var offset=0
                    while(offset<samples.size && isActive){val n=output.write(samples,offset,samples.size-offset,AudioTrack.WRITE_NON_BLOCKING);check(n>=0);if(n==0)delay(5)else offset+=n}
                    frames+=480
                }
                }
            } catch(e:CancellationException){throw e}catch(e:Exception){error.value="No se pudo reproducir el tono. Revisa la salida de audio."}
            finally{
                runCatching{track?.pause();track?.flush();track?.release()}
                if(token==generation){playing.value=false;manager.abandonAudioFocusRequest(focus)}
            }
        }
    }
    fun stop(){generation++;job?.cancel();playing.value=false;manager.abandonAudioFocusRequest(focus)}
    fun close(){stop();scope.cancel()}
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ToneComparisonScreen(profile:AudiometryProfile,
    notchVm:com.tinnomore.viewmodel.NotchViewModel=androidx.lifecycle.viewmodel.compose.viewModel(),onBack:()->Unit) {
    val context=LocalContext.current
    val tone=remember(profile.id){ComparisonTone(context.applicationContext)}
    var hz by remember(profile.id){mutableStateOf((profile.mlPredictedFc?:profile.predictedFc).coerceIn(250,12000).toString())}
    var level by remember {mutableFloatStateOf(15f)}
    var kind by remember {mutableStateOf(ToneKind.PURE)}
    val scope=rememberCoroutineScope()
    var confirmHz by remember {mutableStateOf<Int?>(null)}
    var saving by remember {mutableStateOf(false)}
    var savedMessage by remember {mutableStateOf<String?>(null)}
    var savedHz by remember {mutableStateOf<Int?>(null)}
    val playing by tone.playing.collectAsState()
    val error by tone.error.collectAsState()
    val owner=androidx.compose.ui.platform.LocalLifecycleOwner.current
    DisposableEffect(tone,owner){val observer=LifecycleEventObserver{_,event->if(event==Lifecycle.Event.ON_STOP)tone.stop()};owner.lifecycle.addObserver(observer);onDispose{owner.lifecycle.removeObserver(observer);tone.close()}}
    val value=hz.toIntOrNull()?.takeIf{it in 250..12000}
    LaunchedEffect(value,level,kind){value?.let{tone.frequency=it.toDouble()};tone.level=level.toDouble();tone.kind=kind}
    CompositionLocalProvider(LocalScreenHelp provides "compare") {
    Scaffold(topBar={AppTopBar(title={Text("Comparar con mi tinnitus")},navigationIcon={IconButton(onClick=onBack){Icon(Icons.AutoMirrored.Filled.ArrowBack,"Volver")}})},bottomBar={
        Surface(tonalElevation=3.dp){Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp)){
            if(playing) Button(onClick={tone.stop()},modifier=Modifier.fillMaxWidth()){Text("Detener pitido")}
            else Button(onClick={tone.start(profile.affectedEar)},enabled=value!=null&&!saving,modifier=Modifier.fillMaxWidth()){Text("Reproducir pitido")}
            OutlinedButton(onClick={tone.stop();confirmHz=value},enabled=value!=null&&!saving,modifier=Modifier.fillMaxWidth()){Text("Usar como frecuencia central")}
        }}
    }) {padding->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(20.dp),verticalArrangement=Arrangement.spacedBy(16.dp)) {
            Text("Oído ${if(profile.affectedEar=="RIGHT")"derecho" else "izquierdo"}",style=MaterialTheme.typography.titleLarge)
            Text("Punto inicial orientativo de la audiometría más reciente. Ajusta el tono para comparar; esto no confirma la frecuencia de tu tinnitus.")
            OutlinedTextField(hz,{if(it.length<=5 && it.all(Char::isDigit))hz=it},label={Text("Frecuencia (Hz)")},keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number),isError=value==null,supportingText={Text("250 a 12000 Hz")},modifier=Modifier.fillMaxWidth())
            Slider((value?:250).toFloat(),{hz=it.roundToInt().toString()},valueRange=250f..12000f)
            // 0.5.10: distintos sonidos para comparar mejor (pitido, intermitente, ondulante o siseo).
            Text("Tipo de sonido",style=MaterialTheme.typography.titleMedium)
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                ToneKind.entries.forEach{option->
                    FilterChip(selected=kind==option,onClick={kind=option},label={Text(option.label)})
                }
            }
            Text(kind.description,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            Text("Volumen: ${level.roundToInt()} % del control de comparación")
            Slider(level,{level=it},valueRange=0f..100f)
            Text("Empieza con un volumen bajo. El nivel recibido depende del teléfono y los auriculares. El tono se detiene a los 20 segundos o al salir.")
            error?.let{Text(it,color=MaterialTheme.colorScheme.error)}
            savedMessage?.let{Text(it)}
        }
    }
    savedHz?.let { frequency ->
        AlertDialog(onDismissRequest=onBack, title={Text("Frecuencia guardada")},
            text={Text("$frequency Hz se guardaron como frecuencia central para Terapias.")},
            confirmButton={TextButton(onClick=onBack){Text("Volver a Audición")}})
    }
    confirmHz?.let { frequency ->
        AlertDialog(onDismissRequest={if(!saving)confirmHz=null},title={Text("¿Usar $frequency Hz en Terapias?")},
            text={Text("Esta frecuencia quedará guardada como tu ajuste central. El ancho de banda se conserva. Puedes cambiarla después en Terapias.")},
            confirmButton={TextButton(enabled=!saving,onClick={saving=true;scope.launch{
                try{notchVm.saveComparedFrequency(profile.patientId,frequency);savedMessage=null;savedHz=frequency}
                catch(e:CancellationException){throw e}catch(e:Exception){savedMessage=com.tinnomore.data.remote.apiMessage(e)}
                finally{saving=false;confirmHz=null}
            }}){Text(if(saving) "Guardando…" else "Guardar frecuencia")}},
            dismissButton={TextButton(enabled=!saving,onClick={confirmHz=null}){Text("Cancelar")}})
    }
    }
}
