package com.tinnomore.sprint3

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.tinnomore.data.remote.apiMessage
import com.tinnomore.service.TherapyPlaybackService
import com.tinnomore.ui.components.AppTopBar
import kotlinx.coroutines.*
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CustomAudioScreen(userId:Long,frequency:Int,width:Float,onBack:()->Unit) {
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var uri by remember(userId){mutableStateOf<Uri?>(null)}
    var selectedName by remember(userId){mutableStateOf<String?>(null)}
    var processed by remember(userId){mutableStateOf<ProcessedAudio?>(null)}
    var busy by remember{mutableStateOf(false)}
    var progress by remember{mutableFloatStateOf(0f)}
    var processing by remember{mutableStateOf(false)}
    var message by remember{mutableStateOf<String?>(null)}
    var work by remember{mutableStateOf<Job?>(null)}
    var savedPreview by remember{mutableStateOf<File?>(null)}
    var deleting by remember(userId){mutableStateOf<File?>(null)}
    var files by remember(userId){mutableStateOf(File(context.filesDir,"custom_audio/$userId").listFiles()?.filter{it.extension=="wav"}?.sortedByDescending{it.lastModified()}.orEmpty())}
    // Playback belongs to the shared service. Closing this editor only discards its working copy.
    DisposableEffect(userId){onDispose{processed?.file?.delete()}}
    fun play(file:File,hz:Int){
        busy=true;message=null
        scope.launch{
            try{TherapyPlaybackService.playCustom(context,userId,file,hz);message="Puedes controlar el audio desde el reproductor, incluso al cambiar de pantalla."}
            catch(e:CancellationException){throw e}catch(e:Exception){message=apiMessage(e)}finally{busy=false}
        }
    }
    fun applyNotch(source:Uri){
        processed?.file?.delete();processed=null;savedPreview=null;busy=true;processing=true;message=null;progress=0f
        work=scope.launch{try{processed=CustomAudio.process(context,source,frequency,width){p->scope.launch{progress=p}};message="Audio procesado. Puedes escucharlo o guardarlo."}
            catch(e:CancellationException){message="Procesamiento cancelado.";throw e}catch(e:Exception){message=apiMessage(e)}finally{busy=false;processing=false}}
    }
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.GetContent()){selected->
        if(selected!=null){
            processed?.file?.delete();processed=null;savedPreview=null;uri=selected;message=null
            selectedName=null;busy=true
            // HU-16 CA1: al elegir un archivo compatible se le aplica el Notch de inmediato.
            // Un formato no soportado muestra el error con los formatos válidos (CA3).
            scope.launch{try{selectedName=withContext(Dispatchers.IO){CustomAudio.displayName(context,selected)}}finally{busy=false}
                if(uri==selected)applyNotch(selected)}
        }
    }
    CompositionLocalProvider(LocalScreenHelp provides "custom_audio") {
    Scaffold(topBar={AppTopBar(title={Text("Audios personalizados")},navigationIcon={IconButton(onClick=onBack){Icon(Icons.AutoMirrored.Filled.ArrowBack,"Volver")}})}){padding->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(20.dp),verticalArrangement=Arrangement.spacedBy(14.dp)){
            Text("Filtro: $frequency Hz · $width octavas",style=MaterialTheme.typography.titleLarge)
            Text("MP3 o WAV PCM · Hasta 50 MB y 20 minutos. Al elegirlo se crea una copia WAV con el filtro en la frecuencia central, sin reducir el volumen general; el original se conserva.")
            OutlinedButton(onClick={picker.launch("audio/*")},enabled=!busy){Text("Seleccionar MP3 o WAV")}
            selectedName?.let{Text("Archivo seleccionado: $it",modifier=Modifier.testTag("selected_audio_name"))}
            Button(enabled=uri!=null&&!busy,onClick={uri?.let{applyNotch(it)}}){Text(if(processed!=null)"Volver a aplicar filtro Notch" else "Aplicar filtro Notch")}
            if(processing){LinearProgressIndicator(progress,Modifier.fillMaxWidth());TextButton(onClick={work?.cancel()}){Text("Cancelar procesamiento")}}
            message?.let{Text(it)}
            processed?.let{audio->
                OutlinedButton(enabled=!busy,onClick={play(savedPreview?:audio.file,audio.frequency)}){Text("Escuchar audio modificado")}
                Button(enabled=!busy&&savedPreview==null,onClick={busy=true;scope.launch{
                    try{val saved=CustomAudio.save(context,userId,audio);files=(listOf(saved)+files).distinctBy{it.path};savedPreview=saved;message="Guardado: ${saved.name}"}
                    catch(e:CancellationException){throw e}catch(e:Exception){message=apiMessage(e)}finally{busy=false}
                }}){Text(if(savedPreview!=null) "Audio guardado" else "Guardar")}
            }
            Text("Mis audios guardados",style=MaterialTheme.typography.titleLarge)
            if(files.isEmpty())Text("Aún no guardaste audios personalizados.")
            files.forEach{file->OutlinedCard(modifier=Modifier.fillMaxWidth()){
                Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                    Text(file.nameWithoutExtension,style=MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                        FilledTonalButton(onClick={play(file,CustomAudioNames.frequency(file.name)?:frequency)},enabled=!busy){Text("Reproducir")}
                        OutlinedButton(onClick={deleting=file},enabled=!busy){Text("Borrar")}
                    }
                }
            }}
        }
    }
    deleting?.let {file->AlertDialog(onDismissRequest={if(!busy)deleting=null},
        title={Text("¿Borrar audio guardado?")},
        text={Text("Se borrará ${file.nameWithoutExtension} de tu biblioteca. El archivo original de tu dispositivo se conserva. Si esta copia está sonando, la reproducción se detendrá.")},
        confirmButton={TextButton(enabled=!busy,onClick={busy=true;scope.launch {
            try {
                CustomAudio.deleteSaved(context,userId,file)
                val playing=com.tinnomore.widget.TherapyPlaybackState.state.value
                if(playing.config?.patientId==userId && playing.customTitle==file.nameWithoutExtension)
                    TherapyPlaybackService.command(context,TherapyPlaybackService.STOP)
                files=files.filterNot{it.path==file.path}
                if(savedPreview?.path==file.path)savedPreview=null
                deleting=null;message="Audio borrado de tu biblioteca."
            }catch(e:CancellationException){throw e}catch(e:Exception){message=apiMessage(e);deleting=null}finally{busy=false}
        }}){Text(if(busy)"Borrando…" else "Borrar audio")}},
        dismissButton={TextButton(enabled=!busy,onClick={deleting=null}){Text("Cancelar")}})
    }
    }
}

