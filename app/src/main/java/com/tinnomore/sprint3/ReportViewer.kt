package com.tinnomore.sprint3

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.*
import java.io.File

/** Reads quoted CSV cells, including commas, escaped quotes and multiline names. */
object ReportCsv {
    fun rows(text: String): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        val row = mutableListOf<String>()
        val cell = StringBuilder()
        var quoted = false
        var index = if (text.startsWith('\uFEFF')) 1 else 0
        while (index < text.length) {
            val c = text[index++]
            when {
                c == '"' && quoted && index < text.length && text[index] == '"' -> { cell.append('"'); index++ }
                c == '"' -> quoted = !quoted
                c == ',' && !quoted -> { row.add(cell.toString()); cell.clear() }
                (c == '\n' || c == '\r') && !quoted -> {
                    if (c == '\r' && index < text.length && text[index] == '\n') index++
                    row.add(cell.toString()); cell.clear(); rows.add(row.toList()); row.clear()
                }
                else -> cell.append(c)
            }
        }
        require(!quoted) { "El CSV está incompleto." }
        if (cell.isNotEmpty() || row.isNotEmpty()) { row.add(cell.toString()); rows.add(row.toList()) }
        return rows
    }
}

internal suspend fun renderReportPage(file: File, index: Int): Bitmap = withContext(Dispatchers.IO) {
    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
        PdfRenderer(descriptor).use { renderer ->
            renderer.openPage(index).use { page ->
                val width = 1440
                val bitmap = Bitmap.createBitmap(width, (width.toFloat() * page.height / page.width).toInt(), Bitmap.Config.ARGB_8888)
                bitmap.eraseColor(android.graphics.Color.WHITE)
                try { page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY); bitmap }
                catch (e: Exception) { bitmap.recycle(); throw e }
            }
        }
    }
}

@Composable
fun ReportViewer(file: File, onClose: () -> Unit) {
    var pages by remember(file) { mutableIntStateOf(0) }
    var rows by remember(file) { mutableStateOf<List<List<String>>?>(null) }
    var error by remember(file) { mutableStateOf<String?>(null) }
    var page by rememberSaveable(file.path) { mutableIntStateOf(0) }
    var zoom by rememberSaveable(file.path) { mutableFloatStateOf(1f) }
    LaunchedEffect(file) {
        try {
            withContext(Dispatchers.IO) {
                if (file.extension == "pdf") {
                    val count = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd -> PdfRenderer(fd).use { it.pageCount } }
                    withContext(Dispatchers.Main) { pages = count }
                } else {
                    val parsed = ReportCsv.rows(file.readText())
                    withContext(Dispatchers.Main) { rows = parsed }
                }
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = e.message ?: "No se pudo abrir el reporte." }
    }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BackHandler(onBack = onClose)
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Mi reporte ${file.extension.uppercase()}", style = MaterialTheme.typography.titleLarge)
                    TextButton(onClick = onClose) { Text("Cerrar") }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (file.extension == "pdf" && pages > 0) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { page-- }, enabled = page > 0) { Text("Anterior") }
                        OutlinedButton(onClick = { page++ }, enabled = page < pages - 1) { Text("Siguiente") }
                    }
                    Text("Página ${page + 1} de $pages", modifier = Modifier.testTag("report_page"))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { zoom = (zoom - .5f).coerceAtLeast(1f) }, enabled = zoom > 1f) { Text("Alejar") }
                        OutlinedButton(onClick = { zoom = (zoom + .5f).coerceAtMost(3f) }, enabled = zoom < 3f) { Text("Acercar") }
                    }
                    val bitmap by produceState<Bitmap?>(null, file, page) {
                        value = null
                        try { value = renderReportPage(file, page) }
                        catch (e: CancellationException) { throw e }
                        catch (e: Exception) { error = "No se pudo mostrar esta página." }
                    }
                    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                        val displayWidth = maxWidth * zoom
                        LazyColumn(Modifier.fillMaxSize()) {
                            item { Row(Modifier.horizontalScroll(rememberScrollState())) {
                                bitmap?.let { image -> Image(image.asImageBitmap(), "Página ${page+1} del reporte", Modifier.width(displayWidth).aspectRatio(image.width.toFloat()/image.height).testTag("report_pdf")) }
                                    ?: CircularProgressIndicator()
                            } }
                        }
                    }
                } else rows?.let { data ->
                    val labels = data.firstOrNull().orEmpty()
                    Text("${(data.size - 1).coerceAtLeast(0)} registros · CSV", modifier = Modifier.testTag("report_csv"))
                    LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        itemsIndexed(data.drop(1)) { index, row -> OutlinedCard(Modifier.fillMaxWidth()) {
                            SelectionContainer { Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("Registro ${index+1}", style = MaterialTheme.typography.titleMedium)
                                row.forEachIndexed { column, cell -> Text("${labels.getOrNull(column)?.replace('_', ' ') ?: "Dato"}: $cell") }
                            } }
                        } }
                    }
                } ?: run { if (error == null) CircularProgressIndicator() }
            }
        }
    }
}
