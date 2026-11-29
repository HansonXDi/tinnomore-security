package com.tinnomore.sprint3

import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage

@Composable
fun AudiogramPreviewDialog(result:ImportedAudiogram,onCancel:()->Unit,onConfirm:(Map<Int,Int>)->Unit,imageUri:Uri?=null) {
    var fields by remember(result){mutableStateOf(AudiogramAxes.frequencies.associateWith{result.values[it]?.toString().orEmpty()})}
    var reviewed by remember(result){mutableStateOf(false)}
    val valid=AudiogramAxes.frequencies.all{fields[it]?.toIntOrNull() in -10..120}
    Dialog(onDismissRequest=onCancel,properties=DialogProperties(usePlatformDefaultWidth=false)) {
        Surface(Modifier.fillMaxSize(),color=MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp)) {
                Text("Revisar valores extraídos",style=MaterialTheme.typography.headlineSmall)
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                    Text(result.note)
                    val model:Any?=result.previewPath?.let{java.io.File(it)}?.takeIf{it.exists()} ?: imageUri
                    if(model!=null && result.imageWidth>0 && result.imageHeight>0) {
                        Box(Modifier.fillMaxWidth().aspectRatio(result.imageWidth.toFloat()/result.imageHeight)) {
                            AsyncImage(model=model,contentDescription="Examen con los puntos propuestos",contentScale=ContentScale.FillBounds,modifier=Modifier.fillMaxSize())
                            Canvas(Modifier.matchParentSize()) {
                                for((hz,text) in fields) text.toIntOrNull()?.takeIf{it in -10..120}?.let {db->
                                    // Con proyección (homografía) los puntos siguen la foto aunque esté inclinada.
                                    val p=result.projection?.toImage(hz,db) ?: result.calibration?.let{it.x(hz) to it.y(db)} ?: return@let
                                    val point=Offset(p.first*size.width,p.second*size.height)
                                    if(point.x in 0f..size.width && point.y in 0f..size.height) {
                                        val doubtful=hz in result.doubtful && fields[hz]==result.values[hz]?.toString()
                                        drawCircle(Color.White,7.dp.toPx(),point)
                                        drawCircle(if(doubtful) Color(0xFFB86E2C) else Color(0xFF008577),6.dp.toPx(),point,style=Stroke(2.dp.toPx()))
                                    }
                                }
                            }
                        }
                        Text("Los círculos verdes muestran los valores propuestos (naranjo: revisar con atención). Compáralos con la curva del oído elegido.")
                    }
                    AudiogramAxes.frequencies.forEach {f->OutlinedTextField(
                        value=fields[f].orEmpty(),onValueChange={if(it.length<=4){fields=fields+(f to it);reviewed=false}},
                        label={Text("$f Hz · dB HL")},placeholder={Text("Completar con el examen")},
                        supportingText=when{
                            result.values[f]==null -> {{Text("No se pudo leer: complétalo con tu examen.")}}
                            f in result.doubtful && fields[f]==result.values[f]?.toString() -> {{Text("Lectura poco segura: revísala.")}}
                            else -> null
                        },
                        keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number),isError=fields[f]?.toIntOrNull() !in -10..120,
                        singleLine=true,modifier=Modifier.fillMaxWidth().testTag("threshold_$f"))}
                    Row {Checkbox(checked=reviewed,onCheckedChange={reviewed=it},modifier=Modifier.testTag("review_values"));Text("Revisé los seis valores y corresponden al oído elegido.",modifier=Modifier.padding(top=10.dp))}
                }
                Button(enabled=valid&&reviewed,onClick={onConfirm(fields.mapValues{it.value.toInt()})},modifier=Modifier.fillMaxWidth().testTag("confirm_import")){Text("Usar estos valores")}
                TextButton(onClick=onCancel,modifier=Modifier.fillMaxWidth()){Text("Cancelar")}
            }
        }
    }
}
