package com.tinnomore.sprint3

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.hypot

/** Fila de opciones como chips: se ve de un vistazo y no hay valor elegido por defecto. */
@Composable
internal fun AxisChoice(label:String,value:Int,choices:List<Int>,onChange:(Int)->Unit,modifier:Modifier=Modifier,tag:String="") {
    Column(modifier) {
        Text(label,style=MaterialTheme.typography.labelLarge)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            choices.forEach { c->
                FilterChip(selected=value==c,onClick={onChange(c)},label={Text(c.toString())},modifier=Modifier.testTag("${tag}_$c"))
            }
        }
    }
}

/**
 * «Marcar el gráfico a mano» (alternativa a la lectura automática).
 * Paso 1: ajustar un recuadro arrastrando sus esquinas (se propone uno si se detecta la cuadrícula).
 * Paso 2: tocar los números de los cuatro extremos tal como aparecen en el examen.
 */
@Composable
fun AudiogramCalibrationDialog(uri:Uri,ear:String,onCancel:()->Unit,onRead:(AudiogramCalibration)->Unit) {
    val context=LocalContext.current
    var bitmap by remember(uri){mutableStateOf<Bitmap?>(null)}
    var error by remember(uri){mutableStateOf<String?>(null)}
    var left by rememberSaveable(uri.toString()){mutableFloatStateOf(-1f)}
    var top by rememberSaveable(uri.toString()){mutableFloatStateOf(-1f)}
    var right by rememberSaveable(uri.toString()){mutableFloatStateOf(-1f)}
    var bottom by rememberSaveable(uri.toString()){mutableFloatStateOf(-1f)}
    var detected by rememberSaveable(uri.toString()){mutableStateOf(false)}
    var firstHz by rememberSaveable(uri.toString()){mutableIntStateOf(0)}
    var lastHz by rememberSaveable(uri.toString()){mutableIntStateOf(0)}
    var topDb by rememberSaveable(uri.toString()){mutableIntStateOf(999)}
    var bottomDb by rememberSaveable(uri.toString()){mutableIntStateOf(999)}
    LaunchedEffect(uri) {
        try {
            val bmp=AudiogramImporter.load(context,uri);bitmap=bmp
            if(left<0) {
                // Recuadro inicial: la cuadrícula detectada o, si no, un margen razonable.
                val box:FloatArray?=withContext(Dispatchers.Default){runCatching{
                    val px=IntArray(bmp.width*bmp.height).also{bmp.getPixels(it,0,bmp.width,0,0,bmp.width,bmp.height)}
                    val img=AudiogramVision.downscale(px,bmp.width,bmp.height)
                    AudiogramVision.grids(img).firstOrNull()?.corners?.let{c->
                        floatArrayOf(c.minOf{it[0]}.toFloat()/(img.w-1),c.minOf{it[1]}.toFloat()/(img.h-1),c.maxOf{it[0]}.toFloat()/(img.w-1),c.maxOf{it[1]}.toFloat()/(img.h-1))
                    }
                }.getOrNull()}
                if(box!=null && box[2]-box[0]>=.15f && box[3]-box[1]>=.15f){left=box[0];top=box[1];right=box[2];bottom=box[3];detected=true}
                else {left=.15f;top=.15f;right=.85f;bottom=.85f}
            }
        }
        catch(e:CancellationException){throw e}
        catch(e:Exception){error=e.message?:"No se pudo abrir la imagen."}
    }
    val axes=AudiogramCalibration(left,top,right,bottom,firstHz,lastHz,topDb,bottomDb)
    val boxOk=left>=0 && right-left>=.15f && bottom-top>=.15f
    val scaleOk=firstHz!=0 && lastHz!=0 && topDb!=999 && bottomDb!=999
    val valid=bitmap!=null && runCatching {axes.validate()}.isSuccess
    val curve=if(ear=="LEFT") Color(0xFF3E6A93) else Color(0xFFC62828)
    // 0.5.12: la foto ocupa como máximo ~40% de la pantalla, para que se vea que hay un paso 2 más abajo.
    val maxImage=(LocalConfiguration.current.screenHeightDp*0.4f).dp
    val scroll=rememberScrollState()
    val scope=rememberCoroutineScope()
    Dialog(onDismissRequest=onCancel,properties=DialogProperties(usePlatformDefaultWidth=false)) {
        Surface(Modifier.fillMaxSize(),color=MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp)) {
                Text("Marcar el gráfico a mano",style=MaterialTheme.typography.headlineSmall)
                Row(verticalAlignment=Alignment.CenterVertically,modifier=Modifier.padding(top=4.dp)) {
                    Box(Modifier.size(12.dp).background(curve,CircleShape))
                    Spacer(Modifier.width(6.dp))
                    Text("Oído ${if(ear=="LEFT")"izquierdo · se leerá la curva azul" else "derecho · se leerá la curva roja"}",style=MaterialTheme.typography.bodyMedium)
                }
                // Dónde va la persona: son dos pasos y el segundo queda debajo de la foto.
                Surface(color=MaterialTheme.colorScheme.secondaryContainer,shape=MaterialTheme.shapes.medium,modifier=Modifier.fillMaxWidth().padding(top=10.dp)) {
                    Text(when{!boxOk->"Paso 1 de 2: ajusta el recuadro. Después baja para el paso 2.";!scaleOk->"Paso 2 de 2: baja y elige los números de los bordes.";else->"¡Listo! Pulsa «Leer la curva»."},
                        style=MaterialTheme.typography.bodyMedium,fontWeight=FontWeight.SemiBold,color=MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier=Modifier.padding(horizontal=12.dp,vertical=8.dp))
                }
                Column(Modifier.weight(1f).padding(top=12.dp).verticalScroll(scroll),verticalArrangement=Arrangement.spacedBy(14.dp)) {
                    // ── Paso 1 ───────────────────────────────────────────────────
                    StepTitle(1,"Ajusta el recuadro a la cuadrícula",boxOk)
                    Text(if(detected)"Encontramos la cuadrícula y la marcamos. Si no calza, arrastra las esquinas."
                         else "Arrastra las cuatro esquinas verdes hasta los bordes de la cuadrícula del oído elegido (sin los números ni los títulos). Arrastra desde el centro para mover el recuadro.",
                        style=MaterialTheme.typography.bodyMedium)
                    bitmap?.let { image ->
                        Box(Modifier.align(Alignment.CenterHorizontally).heightIn(max=maxImage).aspectRatio(image.width.toFloat()/image.height)) {
                            Image(image.asImageBitmap(),"Gráfico para marcar",Modifier.fillMaxSize())
                            var handle by remember{mutableIntStateOf(-1)}
                            Canvas(Modifier.matchParentSize().testTag("axis_canvas")
                                .semantics{contentDescription="Recuadro de la cuadrícula. Arrastra sus esquinas para ajustarlo o el centro para moverlo."}
                                .pointerInput(Unit){
                                    detectDragGestures(
                                        onDragStart={p->
                                            val w=size.width.toFloat();val h=size.height.toFloat()
                                            val corners=listOf(left*w to top*h,right*w to top*h,right*w to bottom*h,left*w to bottom*h)
                                            val near=corners.indices.minByOrNull{hypot(corners[it].first-p.x,corners[it].second-p.y)}!!
                                            handle=if(hypot(corners[near].first-p.x,corners[near].second-p.y)<56.dp.toPx()) near
                                                   else if(p.x/w in left..right && p.y/h in top..bottom) 4 else -1
                                        },
                                        onDragEnd={handle=-1},onDragCancel={handle=-1}
                                    ) {change,drag->
                                        change.consume()
                                        val dx=drag.x/size.width;val dy=drag.y/size.height
                                        fun c(v:Float)=v.coerceIn(0f,1f)
                                        when(handle) {
                                            0->{left=c(minOf(left+dx,right-.1f));top=c(minOf(top+dy,bottom-.1f))}
                                            1->{right=c(maxOf(right+dx,left+.1f));top=c(minOf(top+dy,bottom-.1f))}
                                            2->{right=c(maxOf(right+dx,left+.1f));bottom=c(maxOf(bottom+dy,top+.1f))}
                                            3->{left=c(minOf(left+dx,right-.1f));bottom=c(maxOf(bottom+dy,top+.1f))}
                                            4->{val mx=dx.coerceIn(-left,1f-right);val my=dy.coerceIn(-top,1f-bottom);left+=mx;right+=mx;top+=my;bottom+=my}
                                        }
                                    }
                                }) {
                                if(left<0) return@Canvas
                                val tl=Offset(left*size.width,top*size.height);val br=Offset(right*size.width,bottom*size.height)
                                // Oscurecer lo que queda fuera del recuadro.
                                val shade=Color.Black.copy(alpha=.35f)
                                drawRect(shade,Offset.Zero,Size(size.width,tl.y))
                                drawRect(shade,Offset(0f,br.y),Size(size.width,size.height-br.y))
                                drawRect(shade,Offset(0f,tl.y),Size(tl.x,br.y-tl.y))
                                drawRect(shade,Offset(br.x,tl.y),Size(size.width-br.x,br.y-tl.y))
                                drawRect(Color(0xFF5E9A8A),tl,Size(br.x-tl.x,br.y-tl.y),style=Stroke(2.dp.toPx()))
                                // Guía de tercios para alinear con las líneas de la cuadrícula.
                                for(k in 1..2) {
                                    val x=tl.x+(br.x-tl.x)*k/3;val y=tl.y+(br.y-tl.y)*k/3
                                    drawLine(Color(0xFF5E9A8A).copy(alpha=.6f),Offset(x,tl.y),Offset(x,br.y),1.dp.toPx(),pathEffect=PathEffect.dashPathEffect(floatArrayOf(8f,8f)))
                                    drawLine(Color(0xFF5E9A8A).copy(alpha=.6f),Offset(tl.x,y),Offset(br.x,y),1.dp.toPx(),pathEffect=PathEffect.dashPathEffect(floatArrayOf(8f,8f)))
                                }
                                for((i,p) in listOf(tl,Offset(br.x,tl.y),br,Offset(tl.x,br.y)).withIndex()) {
                                    drawCircle(Color.White,13.dp.toPx(),p)
                                    drawCircle(Color(0xFF4E8A79),if(handle==i)12.dp.toPx() else 10.dp.toPx(),p)
                                }
                            }
                        }
                    } ?: run {if(error==null) Box(Modifier.fillMaxWidth().height(200.dp),contentAlignment=Alignment.Center){CircularProgressIndicator()} else Text(error!!,color=MaterialTheme.colorScheme.error)}
                    if(bitmap!=null && !scaleOk) Text("⬇  Cuando el recuadro calce, sigue bajando: falta el paso 2.",
                        style=MaterialTheme.typography.bodyMedium,fontWeight=FontWeight.SemiBold,color=MaterialTheme.colorScheme.primary)

                    // ── Paso 2 ───────────────────────────────────────────────────
                    StepTitle(2,"Toca los números de los bordes",scaleOk)
                    Text("Mira tu examen y elige el número que aparece en cada borde de la cuadrícula.",style=MaterialTheme.typography.bodyMedium)
                    ElevatedCard {
                        Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                            AxisChoice("⬆  Arriba (dB)",topDb,listOf(-10,0,10),{topDb=it},tag="scale_topDb")
                            AxisChoice("⬇  Abajo (dB)",bottomDb,listOf(120,110,100,90,80,70,60),{bottomDb=it},tag="scale_bottomDb")
                            AxisChoice("⬅  Izquierda (Hz)",firstHz,listOf(125,250),{firstHz=it},tag="scale_firstHz")
                            AxisChoice("➡  Derecha (Hz)",lastHz,listOf(8000,12000),{lastHz=it},tag="scale_lastHz")
                        }
                    }
                    Text("Si tu examen usa otros números, cancela e ingresa los valores manualmente. Nada se guarda hasta que revises los valores.",
                        style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if(bitmap!=null && boxOk && !scaleOk) FilledTonalButton(onClick={scope.launch{scroll.animateScrollTo(scroll.maxValue)}},modifier=Modifier.fillMaxWidth().padding(top=8.dp)){
                    Text("Ir al paso 2: elegir los números ⬇")
                }
                Button(enabled=valid,onClick={onRead(axes)},modifier=Modifier.fillMaxWidth().height(52.dp).testTag("read_calibrated")){
                    Text(when{!boxOk->"Ajusta el recuadro";!scaleOk->"Elige los 4 números";else->"Leer la curva"},fontWeight=FontWeight.Bold)
                }
                TextButton(onClick=onCancel,modifier=Modifier.fillMaxWidth()){Text("Cancelar")}
            }
        }
    }
}

@Composable
private fun StepTitle(n:Int,text:String,done:Boolean) {
    Row(verticalAlignment=Alignment.CenterVertically) {
        Box(Modifier.size(26.dp).background(if(done) Color(0xFF4E8A79) else MaterialTheme.colorScheme.secondaryContainer,CircleShape),contentAlignment=Alignment.Center) {
            Text(if(done)"✓" else "$n",color=if(done) Color.White else MaterialTheme.colorScheme.onSecondaryContainer,fontWeight=FontWeight.Bold)
        }
        Spacer(Modifier.width(10.dp))
        Text(text,style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold)
    }
}
