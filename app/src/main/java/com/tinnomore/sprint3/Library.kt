package com.tinnomore.sprint3

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Hearing
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tinnomore.ui.components.AppTopBar
import kotlin.math.ceil

data class EducationalArticle(val id: String, val category: String, val title: String, val paragraphs: List<String>, val source: String, val url: String) {
    val minutes get() = ceil(paragraphs.joinToString(" ").split(Regex("\\s+")).size/160.0).toInt().coerceAtLeast(1)
}
val educationalArticles = listOf(
    EducationalArticle("tinnitus","¿Qué es el Tinnitus?","Entender lo que escuchas", listOf(
        "El tinnitus es percibir un sonido que no proviene de una fuente externa. Puede parecer un pitido, zumbido u otro sonido, y percibirse en uno o ambos oídos. La experiencia varía de una persona a otra.",
        "Puede relacionarse con pérdida auditiva y exposición al ruido, entre otras causas. Una evaluación profesional ayuda a investigar su origen y a elegir opciones de apoyo.",
        "TinNoMore permite registrar cómo cambia tu experiencia y revisar esa información. Sus estimaciones de frecuencia no confirman un diagnóstico ni reemplazan la audiometría profesional. Lleva tus observaciones a la consulta."),"NIDCD · Tinnitus","https://www.nidcd.nih.gov/health/tinnitus"),
    EducationalArticle("crisis","Gestión de crisis","Registrar un momento difícil", listOf(
        "El tinnitus puede afectar la concentración, el sueño y el estado de ánimo. Registrar cuándo aparece una molestia y cómo te afecta ayuda a describir la experiencia en una consulta.",
        "En TinNoMore, el botón Crisis abre un formulario breve. Registra la intensidad que sientes; no hay una respuesta correcta que debas alcanzar. El comprobante informa si los datos quedaron en el teléfono o si la API confirmó su recepción.",
        "Una alerta de la app es una pregunta para recoger tu respuesta, no una predicción clínica confirmada. Si el tinnitus cambia o te preocupa, consulta a un profesional. No necesitas provocar una crisis ni aumentar el volumen para utilizar este registro."),"NIDCD · Tinnitus; funcionamiento de TinNoMore","https://www.nidcd.nih.gov/health/tinnitus"),
    EducationalArticle("listening","Higiene acústica","Cuidar la exposición al sonido", listOf(
        "El riesgo para la audición depende del nivel del sonido y del tiempo de exposición. Reducir el volumen y descansar de entornos ruidosos ayuda a disminuir esa exposición.",
        "Evita subir el volumen para competir con el ruido del entorno. En lugares ruidosos, considera la protección auditiva apropiada. Los auriculares que ajustan bien pueden evitar que necesites elevar el volumen.",
        "En la app, un valor digital de volumen no equivale a una medición del sonido recibido por tu oído. El teléfono, la salida y los auriculares influyen. Empieza con un nivel cómodo, conserva acceso a Detener y suspende el audio si causa molestias. Consulta a un profesional ante cambios de audición."),"OMS · Escucha segura","https://www.who.int/news-room/questions-and-answers/item/deafness-and-hearing-loss-safe-listening")
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(onBack: () -> Unit) {
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var textSize by rememberSaveable { mutableFloatStateOf(20f) }
    var contrast by rememberSaveable { mutableStateOf(false) }
    var readingOptions by rememberSaveable { mutableStateOf(false) }
    val article = educationalArticles.find { it.id == selected }
    val context = LocalContext.current
    val background = if(contrast && article!=null) Color.Black else MaterialTheme.colorScheme.background
    val foreground = if(contrast && article!=null) Color.White else MaterialTheme.colorScheme.onBackground
    CompositionLocalProvider(LocalScreenHelp provides "library") {
    Scaffold(containerColor=background, contentColor=foreground,topBar={ AppTopBar(title={Text("Biblioteca")},navigationIcon={
        IconButton(onClick={if(selected!=null)selected=null else onBack()}){Icon(Icons.AutoMirrored.Filled.ArrowBack,"Volver")}
    }) }) { padding ->
        if(article == null) LazyVerticalGrid(columns=GridCells.Adaptive(160.dp),modifier=Modifier.fillMaxSize().padding(padding),contentPadding=PaddingValues(20.dp),horizontalArrangement=Arrangement.spacedBy(12.dp),verticalArrangement=Arrangement.spacedBy(16.dp)) {
            item(span={GridItemSpan(maxLineSpan)}) {
                Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    Text("Aprende a tu ritmo",style=MaterialTheme.typography.headlineSmall,fontWeight=FontWeight.SemiBold)
                    Text("Información para acompañarte cada día. Elige un tema para empezar.",style=MaterialTheme.typography.bodyLarge)
                    Text("Disponible sin conexión",style=MaterialTheme.typography.labelLarge,color=MaterialTheme.colorScheme.primary)
                }
            }
            items(educationalArticles,key={it.id}) { a ->
                val color=when(a.id){"tinnitus"->MaterialTheme.colorScheme.primaryContainer;"crisis"->MaterialTheme.colorScheme.secondaryContainer;else->MaterialTheme.colorScheme.tertiaryContainer}
                val ink=when(a.id){"tinnitus"->MaterialTheme.colorScheme.onPrimaryContainer;"crisis"->MaterialTheme.colorScheme.onSecondaryContainer;else->MaterialTheme.colorScheme.onTertiaryContainer}
                Card(onClick={selected=a.id},shape=androidx.compose.foundation.shape.RoundedCornerShape(24.dp),colors=CardDefaults.cardColors(containerColor=color,contentColor=ink),modifier=Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(20.dp),verticalArrangement=Arrangement.spacedBy(14.dp)) {
                        Icon(when(a.id){"tinnitus"->Icons.Default.Hearing;"crisis"->Icons.Default.Favorite;else->Icons.Default.Headphones},null,Modifier.size(32.dp))
                        Text(a.category,style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.SemiBold)
                        Text(a.title,style=MaterialTheme.typography.bodyLarge)
                        Text("${a.minutes} min de lectura",style=MaterialTheme.typography.labelLarge)
                        Text("Leer artículo →",style=MaterialTheme.typography.labelLarge)
                    }
                }
            }
        } else Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(20.dp),verticalArrangement=Arrangement.spacedBy(20.dp)) {
            OutlinedButton(onClick={readingOptions=true},modifier=Modifier.align(Alignment.End).testTag("reading_options"),colors=ButtonDefaults.outlinedButtonColors(contentColor=foreground)) {
                Icon(Icons.Default.Tune,null,Modifier.size(20.dp));Spacer(Modifier.width(8.dp));Text("Opciones de lectura")
            }
            Text(article.category,color=if(contrast)Color.White else MaterialTheme.colorScheme.primary,style=MaterialTheme.typography.labelLarge)
            Text(article.title,fontSize=(textSize+6).sp,lineHeight=(textSize+12).sp,color=foreground,fontWeight=FontWeight.SemiBold)
            Text("${article.minutes} min de lectura",color=foreground)
            article.paragraphs.forEach { Text(it,fontSize=textSize.sp,lineHeight=(textSize*1.5f).sp,color=foreground) }
            Text("Material informativo · Revisado el 17 de octubre de 2026",color=foreground,fontSize=14.sp)
            TextButton(onClick={context.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(article.url)))}) { Text("Fuente: ${article.source}",color=if(contrast)Color(0xFF9ACBFF)else MaterialTheme.colorScheme.primary) }
        }
    }
    if(readingOptions) AlertDialog(onDismissRequest={readingOptions=false},title={Text("Opciones de lectura")},text={
        Column(verticalArrangement=Arrangement.spacedBy(16.dp)) {
            Text("Tamaño del texto: ${textSize.toInt()}")
            Row(horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick={textSize=(textSize-2).coerceAtLeast(16f)},enabled=textSize>16){Text("A−")}
                OutlinedButton(onClick={textSize=(textSize+2).coerceAtMost(32f)},enabled=textSize<32){Text("A+")}
            }
            Row(verticalAlignment=Alignment.CenterVertically) {
                Column(Modifier.weight(1f)){Text("Alto contraste",style=MaterialTheme.typography.titleMedium);Text("Texto blanco sobre fondo negro.")}
                Switch(contrast,{contrast=it},modifier=Modifier.testTag("reading_contrast"))
            }
        }
    },confirmButton={TextButton(onClick={readingOptions=false}){Text("Listo")}})
    }
}
