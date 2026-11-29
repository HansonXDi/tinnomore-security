package com.tinnomore.sprint3

import android.Manifest
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.tinnomore.data.db.entity.User
import com.tinnomore.data.remote.*
import com.tinnomore.ui.components.AppTopBar
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.io.IOException
import kotlin.math.*

object ProfilePhotos {
    val revision=MutableStateFlow(0L)
    private val lock=Mutex()
    suspend fun fetch(context:Context,user:User):Bitmap?=withContext(Dispatchers.IO){ lock.withLock {
        val api=ApiRuntime.instance?:return@withContext null
        val session=api.active()
        val remote=api.remote(user.id)
        val file=File(context.filesDir,"avatars/${session.remoteId}/$remote.jpg")
        try {
            val reply=api.client.request("GET","api/v1/users/$remote/photo",token=session.token).asJsonObject
            require(api.active().localId==session.localId)
            val bytes=Base64.decode(reply["image_base64"].asString,Base64.DEFAULT)
            file.parentFile?.mkdirs();file.writeBytes(bytes)
            BitmapFactory.decodeByteArray(bytes,0,bytes.size)
        }catch(e:ApiException){if(e.status in listOf(403,404))file.delete();null}
        catch(e:IOException){if(user.id==session.localId && file.exists())BitmapFactory.decodeFile(file.path)else null}
    }
    }
    suspend fun load(context:Context,uri:Uri):Bitmap=withContext(Dispatchers.IO){
        val bytes=context.contentResolver.openInputStream(uri)?.use{input->val out=java.io.ByteArrayOutputStream();val buffer=ByteArray(8192);var n:Int
            while(input.read(buffer).also{n=it}!=-1){require(out.size()+n<=30*1024*1024){"Formatos válidos: JPEG o PNG de hasta 30 MB."};out.write(buffer,0,n)};out.toByteArray()
        }?:throw IllegalArgumentException("No se pudo leer la imagen.")
        try{ImageDecoder.decodeBitmap(ImageDecoder.createSource(java.nio.ByteBuffer.wrap(bytes))){decoder,info,_->
            require(info.mimeType in listOf("image/jpeg","image/png")){"Formatos válidos: JPEG o PNG de hasta 30 MB."}
            require(info.size.width.toLong()*info.size.height<=80_000_000 && min(info.size.width,info.size.height)>=32){"Usa una imagen de al menos 32 píxeles y hasta 80 megapíxeles."}
            val scale=min(1.0,1600.0/max(info.size.width,info.size.height));decoder.setTargetSize((info.size.width*scale).toInt(),(info.size.height*scale).toInt());decoder.allocator=ImageDecoder.ALLOCATOR_SOFTWARE
        }}catch(e:IllegalArgumentException){throw e}catch(e:Exception){throw IllegalArgumentException("No se pudo leer la imagen. Usa JPEG o PNG de hasta 30 MB.")}
    }
    fun crop(bitmap:Bitmap,zoom:Float,x:Float,y:Float):Bitmap {
        val side=(min(bitmap.width,bitmap.height)/zoom.coerceIn(1f,3f)).roundToInt().coerceAtLeast(1)
        val left=((bitmap.width-side)*x.coerceIn(0f,1f)).roundToInt()
        val top=((bitmap.height-side)*y.coerceIn(0f,1f)).roundToInt()
        val crop=Bitmap.createBitmap(bitmap,left,top,side,side)
        return Bitmap.createScaledBitmap(crop,512,512,true)
    }
    suspend fun save(context:Context,user:User,bitmap:Bitmap)=withContext(Dispatchers.IO){ lock.withLock {
        val api=ApiRuntime.instance?:error("Inicia sesión nuevamente.")
        val session=api.active();require(session.localId==user.id){"Tu sesión cambió."}
        val buffer=java.io.ByteArrayOutputStream();bitmap.compress(Bitmap.CompressFormat.JPEG,85,buffer)
        val reply=api.client.request("PUT","api/v1/users/me/photo",json("image_base64" to Base64.encodeToString(buffer.toByteArray(),Base64.NO_WRAP)),session.token).asJsonObject
        require(api.active().localId==user.id){"Tu sesión cambió."}
        val file=File(context.filesDir,"avatars/${session.remoteId}/${session.remoteId}.jpg")
        file.parentFile?.mkdirs()
        file.writeBytes(Base64.decode(reply["image_base64"].asString,Base64.DEFAULT))
        revision.value++
    } }
    suspend fun remove(context:Context,user:User)=withContext(Dispatchers.IO){ lock.withLock {
        val api=ApiRuntime.instance?:error("Inicia sesión nuevamente.")
        val session=api.active()
        require(session.localId==user.id){"Tu sesión cambió."}
        try { api.client.request("DELETE","api/v1/users/me/photo",token=session.token) }
        catch(e:ApiException) {
            if(e.status==404 || e.status==405) throw IllegalArgumentException("El servidor necesita la actualización de fotos para permitir el borrado. Tu foto se conserva.")
            throw e
        }
        require(api.active().localId==user.id){"Tu sesión cambió."}
        File(context.filesDir,"avatars/${session.remoteId}/${session.remoteId}.jpg").delete()
        revision.value++
    } }
    fun crop(bitmap:Bitmap,transform:PhotoCrop):Bitmap {
        val b=transform.bounds(bitmap.width,bitmap.height)
        val side=b.side.toInt().coerceAtLeast(1)
        val cut=Bitmap.createBitmap(bitmap,b.left.toInt().coerceIn(0,bitmap.width-side),
            b.top.toInt().coerceIn(0,bitmap.height-side),side,side)
        return Bitmap.createScaledBitmap(cut,512,512,true)
    }
    fun draft(context:Context,userId:Long)=File(context.filesDir,"profile_drafts/$userId.jpg")
    suspend fun prepareDraft(context:Context,userId:Long,uri:Uri):Bitmap=withContext(Dispatchers.IO) {
        val image=load(context,uri)
        val file=draft(context,userId);file.parentFile?.mkdirs()
        val atomic=android.util.AtomicFile(file)
        var stream:java.io.FileOutputStream?=null
        try {
            stream=atomic.startWrite()
            check(image.compress(Bitmap.CompressFormat.JPEG,95,stream))
            atomic.finishWrite(stream)
        } catch(e:Exception) { atomic.failWrite(stream);throw e }
        image
    }
}

@Composable
fun UserAvatar(user:User,modifier:Modifier=Modifier.size(56.dp)) {
    val context=LocalContext.current
    val revision by ProfilePhotos.revision.collectAsState()
    val bitmap by produceState<Bitmap?>(null,user.id,revision){
        value=null
        value=try{ProfilePhotos.fetch(context,user)}catch(e:CancellationException){throw e}catch(e:Exception){null}
    }
    Surface(modifier.clip(CircleShape),color=MaterialTheme.colorScheme.secondaryContainer){
        val image=bitmap
        if(image!=null)Image(image.asImageBitmap(),"Foto de ${user.name}",contentScale=ContentScale.Crop)
        else Box(contentAlignment=Alignment.Center){Text(user.name.firstOrNull()?.uppercaseChar()?.toString()?:"?",style=MaterialTheme.typography.titleLarge)}
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PhotoScreen(user:User,onBack:()->Unit) {
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var bitmap by remember(user.id){mutableStateOf<Bitmap?>(null)}
    var zoom by rememberSaveable(user.id){mutableFloatStateOf(1f)}
    var offsetX by rememberSaveable(user.id){mutableFloatStateOf(0f)}
    var offsetY by rememberSaveable(user.id){mutableFloatStateOf(0f)}
    var busy by remember{mutableStateOf(false)}
    var message by rememberSaveable{mutableStateOf<String?>(null)}
    var confirmDelete by remember{mutableStateOf(false)}
    var showIcons by rememberSaveable{mutableStateOf(false)}
    val transform=PhotoCrop(zoom,offsetX,offsetY)
    fun update(t:PhotoCrop){zoom=t.zoom;offsetX=t.offsetX;offsetY=t.offsetY}
    fun clearDraft(){bitmap=null;ProfilePhotos.draft(context,user.id).delete();update(PhotoCrop())}
    fun load(uri:Uri){busy=true;message=null;scope.launch{
        try{bitmap=ProfilePhotos.prepareDraft(context,user.id,uri);update(PhotoCrop());message="Ajusta el recorte y pulsa Guardar para confirmarla, o Cancelar para descartarla."}
        catch(e:CancellationException){throw e}catch(e:Exception){message=apiMessage(e)}finally{busy=false}
    }}
    // Stable per-user file. Do not remove it onDispose: opening the camera can recreate this screen.
    val photo=remember(user.id){File(context.cacheDir,"profile-capture-${user.id}.jpg")}
    val cameraUri=remember(photo){FileProvider.getUriForFile(context,"${context.packageName}.provider",photo)}
    val gallery=rememberLauncherForActivityResult(ActivityResultContracts.GetContent()){it?.let(::load)}
    val camera=rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()){success->
        if(success && photo.length()>0)load(cameraUri)
        else message=if(success) "La cámara no entregó la imagen. Intenta nuevamente o usa la galería." else "Captura cancelada. Tu foto anterior se conserva."
    }
    fun launchCamera(){photo.delete();try{camera.launch(cameraUri)}catch(_:Exception){message="No se pudo abrir la cámara. Puedes usar la galería."}}
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){if(it)launchCamera()else message="Puedes elegir una imagen de la galería si no deseas permitir la cámara."}
    LaunchedEffect(user.id){
        val draft=ProfilePhotos.draft(context,user.id)
        if(draft.exists())bitmap=withContext(Dispatchers.IO){BitmapFactory.decodeFile(draft.path)}
    }
    fun save(image:Bitmap){busy=true;message=null;scope.launch{
        try{ProfilePhotos.save(context,user,image);clearDraft();photo.delete();showIcons=false;message="Foto actualizada en el servidor."}
        catch(e:CancellationException){throw e}catch(e:Exception){message=apiMessage(e)}finally{busy=false}
    }}
    CompositionLocalProvider(LocalScreenHelp provides "photo"){
    Scaffold(topBar={AppTopBar(title={Text("Cambiar foto")},navigationIcon={IconButton(onClick=onBack,enabled=!busy){Icon(Icons.AutoMirrored.Filled.ArrowBack,"Volver")}})},
        bottomBar={ bitmap?.let { selected ->
            Surface(tonalElevation=3.dp){Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal=20.dp,vertical=8.dp),horizontalAlignment=Alignment.CenterHorizontally){
                Button(onClick={save(ProfilePhotos.crop(selected,transform))},enabled=!busy,modifier=Modifier.fillMaxWidth()){Text("Guardar")}
                TextButton(onClick={clearDraft();photo.delete();message=null},enabled=!busy,modifier=Modifier.fillMaxWidth()){Text("Cancelar")}
            }}
        } }
    ){padding->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(20.dp),verticalArrangement=Arrangement.spacedBy(12.dp),horizontalAlignment=Alignment.CenterHorizontally){
            val selected=bitmap
            if(selected!=null){
                Text("Arrastra la imagen y pellizca para acercar. El círculo indica cómo se verá tu foto.")
                PhotoCropEditor(selected,transform,enabled=!busy,onChange=::update)
            }else {
            UserAvatar(user,Modifier.size(144.dp))
            Text("JPEG o PNG · Hasta 30 MB · Entre 32 píxeles por lado y 80 megapíxeles. La app recorta y comprime la foto a 512 × 512 antes de enviarla.",style=MaterialTheme.typography.bodyMedium)
            OutlinedButton(onClick={gallery.launch("image/*")},enabled=!busy,modifier=Modifier.fillMaxWidth()){Text("Elegir de la galería")}
            OutlinedButton(onClick={permission.launch(Manifest.permission.CAMERA)},enabled=!busy,modifier=Modifier.fillMaxWidth()){Text("Tomar foto")}
            OutlinedButton(onClick={showIcons=!showIcons},enabled=!busy,modifier=Modifier.fillMaxWidth()){Text("Elegir un icono")}
            if(showIcons){
                Text("Elige un icono y pulsa Guardar.")
                FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                    ProfileIcon.entries.forEach{icon->
                        val preview=remember(icon){icon.bitmap().asImageBitmap()}
                        FilledTonalButton(enabled=!busy,onClick={
                            val image=icon.bitmap()
                            val draft=ProfilePhotos.draft(context,user.id);draft.parentFile?.mkdirs()
                            draft.outputStream().use{image.compress(Bitmap.CompressFormat.JPEG,95,it)}
                            bitmap=image;update(PhotoCrop());showIcons=false;message=null
                        }){Column(horizontalAlignment=Alignment.CenterHorizontally){
                            Image(preview,contentDescription=null,modifier=Modifier.size(44.dp).clip(CircleShape))
                            Text(icon.label)
                        }}
                    }
                }
            }
            TextButton(onClick={confirmDelete=true},enabled=!busy){Text("Borrar foto y usar inicial",color=MaterialTheme.colorScheme.error)}
            }
            if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
            message?.let{Text(it,modifier=Modifier.testTag("photo_message"))}
        }
    }
    if(confirmDelete)AlertDialog(onDismissRequest={if(!busy)confirmDelete=false},title={Text("¿Borrar tu foto?")},
        text={Text("Se eliminará tu foto de perfil del servidor y volverá a mostrarse la inicial de tu nombre.")},
        confirmButton={TextButton(enabled=!busy,onClick={busy=true;scope.launch{
            try{ProfilePhotos.remove(context,user);clearDraft();photo.delete();message="Foto eliminada. Ahora se muestra tu inicial."}
            catch(e:CancellationException){throw e}catch(e:Exception){message=apiMessage(e)}finally{busy=false;confirmDelete=false}
        }}){Text("Borrar foto")}},dismissButton={TextButton(enabled=!busy,onClick={confirmDelete=false}){Text("Cancelar")}})
    }
}

@Composable
internal fun PhotoCropEditor(bitmap:Bitmap,transform:PhotoCrop,enabled:Boolean,onChange:(PhotoCrop)->Unit){
    val current by rememberUpdatedState(transform)
    val change by rememberUpdatedState(onChange)
    val image=remember(bitmap){bitmap.asImageBitmap()}
    Canvas(Modifier.widthIn(max=300.dp).fillMaxWidth().aspectRatio(1f).clip(androidx.compose.foundation.shape.RoundedCornerShape(16.dp))
        .testTag("photo_crop").semantics{contentDescription="Recorte de foto. Arrastra para mover y pellizca para ampliar."}
        .pointerInput(bitmap,enabled){if(enabled)detectTransformGestures{centroid,pan,scale,_->
            val edge=size.width.toFloat().coerceAtLeast(1f)
            change(current.transform(bitmap.width,bitmap.height,centroid.x/edge,centroid.y/edge,pan.x/edge,pan.y/edge,scale))
        }}){
        val b=transform.bounds(bitmap.width,bitmap.height)
        drawImage(image,srcOffset=IntOffset(b.left.toInt(),b.top.toInt()),srcSize=IntSize(b.side.toInt().coerceAtLeast(1),b.side.toInt().coerceAtLeast(1)),dstSize=IntSize(size.width.toInt(),size.height.toInt()))
        drawCircle(androidx.compose.ui.graphics.Color.White.copy(alpha=.9f),radius=size.minDimension/2-2.dp.toPx(),center=Offset(size.width/2,size.height/2),style=Stroke(2.dp.toPx()))
    }
}

/** Presets are ordinary profile JPEGs, so they work with the existing photo API on all devices. */
enum class ProfileIcon(val label:String,val glyph:String,val background:Int){
    MUSIC("Música","♫",0xFF2E4257.toInt()), LEAF("Hoja","❧",0xFF355C50.toInt()),
    STAR("Estrella","★",0xFF574C35.toInt()), HEART("Corazón","♥",0xFF67434F.toInt()),
    SUN("Sol","☀",0xFF4D536C.toInt()), MOON("Luna","☾",0xFF3E4565.toInt());
    fun bitmap():Bitmap=Bitmap.createBitmap(512,512,Bitmap.Config.ARGB_8888).also{bitmap->
        val canvas=android.graphics.Canvas(bitmap);canvas.drawColor(background)
        val paint=android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply{color=0xFFE6F2EB.toInt();textSize=280f;textAlign=android.graphics.Paint.Align.CENTER;typeface=android.graphics.Typeface.DEFAULT}
        canvas.drawText(glyph,256f,256f-(paint.ascent()+paint.descent())/2,paint)
    }
}
