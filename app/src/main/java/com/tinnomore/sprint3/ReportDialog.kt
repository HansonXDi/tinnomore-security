package com.tinnomore.sprint3

import android.app.DatePickerDialog
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.tinnomore.data.db.entity.User
import com.tinnomore.data.remote.apiMessage
import kotlinx.coroutines.*
import java.io.File
import java.time.LocalDate

@Composable
fun ExportReportsButton(user: User) {
    var show by remember { mutableStateOf(false) }
    OutlinedButton(onClick={show=true},modifier=Modifier.fillMaxWidth()) {Text("Exportar mis reportes")}
    var history by remember(user.id) { mutableStateOf(false) }
    OutlinedButton(onClick={history=true},modifier=Modifier.fillMaxWidth()) { Text("Ver mis archivos exportados") }
    if(show) ReportDialog(user) {show=false}
    if(history) ReportHistoryDialog(user.id) {history=false}
}

@Composable
internal fun ReportDialog(user: User,onDismiss: () -> Unit) {
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var from by remember {mutableStateOf(LocalDate.now().minusDays(30))}
    var through by remember {mutableStateOf(LocalDate.now())}
    var pdf by remember {mutableStateOf(true)}
    var busy by remember {mutableStateOf(false)}
    var message by remember {mutableStateOf<String?>(null)}
    var file by remember {mutableStateOf<File?>(null)}
    var viewing by remember {mutableStateOf<File?>(null)}
    viewing?.let { ReportViewer(it) {viewing=null} }
    val save=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val source=file
        if(uri!=null && source!=null) scope.launch {try { withContext(Dispatchers.IO) {
            context.contentResolver.openOutputStream(uri)?.use {out->source.inputStream().use{it.copyTo(out)}} ?: error("No se pudo abrir el destino.")
        };message="Archivo guardado en la ubicación elegida."} catch(e:CancellationException){throw e}catch(e:Exception){message=apiMessage(e)}}
    }
    fun choose(date:LocalDate,changed:(LocalDate)->Unit) {
        DatePickerDialog(context,{_,y,m,d->changed(LocalDate.of(y,m+1,d));file=null},date.year,date.monthValue-1,date.dayOfMonth).show()
    }
    AlertDialog(onDismissRequest={if(!busy)onDismiss()},title={Text("Exportar mis reportes")},text={
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)) {
            Text("Elige las fechas de tus registros de síntomas.")
            OutlinedButton(onClick={choose(from){from=it}},enabled=!busy){Text("Desde: $from")}
            OutlinedButton(onClick={choose(through){through=it}},enabled=!busy){Text("Hasta: $through")}
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                FilterChip(pdf,{pdf=true;file=null},label={Text("PDF")},enabled=!busy)
                FilterChip(!pdf,{pdf=false;file=null},label={Text("CSV")},enabled=!busy)
            }
            if(busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            message?.let{Text(it)}
            file?.let {output->
                Button(onClick={viewing=output},modifier=Modifier.fillMaxWidth()) {Text("Ver archivo en la app")}
                OutlinedButton(onClick={save.launch("TinNoMore-${from}-${through}.${output.extension}")}){Text("Guardar una copia")}
                OutlinedButton(onClick={
                    val uri=FileProvider.getUriForFile(context,"${context.packageName}.provider",output)
                    val share=Intent(Intent.ACTION_SEND).setType(if(output.extension=="pdf")"application/pdf" else "text/csv")
                        .putExtra(Intent.EXTRA_STREAM,uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    context.startActivity(Intent.createChooser(share,"Compartir reporte"))
                }){Text("Compartir archivo")}
            }
        }
    },confirmButton={TextButton(enabled=!busy,onClick={
        busy=true;message=null;file=null
        scope.launch {try {val report=ReportFiles.load(context,user,ReportPeriod(from,through));file=ReportFiles.create(context,report,pdf);message="Archivo generado con ${report.symptoms.size} registros. Origen: ${report.source}."}
        catch(e:CancellationException){throw e}catch(e:Exception){message=apiMessage(e)}finally{busy=false}}
    }){Text("Generar archivo")}},dismissButton={TextButton(onClick=onDismiss,enabled=!busy){Text("Cerrar")}})
}

@Composable
internal fun ReportHistoryDialog(userId:Long,onDismiss:()->Unit) {
    val context=LocalContext.current
    var error by remember(userId){mutableStateOf<String?>(null)}
    val files by produceState<List<File>?>(null,userId) {
        try {value=ReportFiles.saved(context,userId)}
        catch(e:CancellationException){throw e}
        catch(e:Exception){error=apiMessage(e);value=emptyList()}
    }
    var viewing by remember(userId){mutableStateOf<File?>(null)}
    AlertDialog(onDismissRequest=onDismiss,title={Text("Mis archivos exportados")},text={
        androidx.compose.foundation.lazy.LazyColumn(verticalArrangement=Arrangement.spacedBy(10.dp)) {
            item {Text("Los reportes generados aquí quedan disponibles para esta cuenta, también sin conexión.")}
            if(files==null)item {CircularProgressIndicator()}
            error?.let{item{Text(it,color=MaterialTheme.colorScheme.error)}}
            if(error==null&&files?.isEmpty()==true)item {Text("Aún no has generado archivos en esta versión.")}
            files?.forEach {file-> item(key=file.name) {
                OutlinedButton(onClick={viewing=file},modifier=Modifier.fillMaxWidth()) {
                    Text(ReportFiles.label(file))
                }
            } }
        }
    },confirmButton={TextButton(onClick=onDismiss){Text("Cerrar")}})
    viewing?.let {ReportViewer(it){viewing=null}}
}
