package com.tinnomore.ui.screen.patient

import com.tinnomore.ui.components.AppTopBar


import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.tinnomore.crisis.CrisisEvent
import com.tinnomore.crisis.CrisisMath
import com.tinnomore.progress.HistoryRecord
import com.tinnomore.progress.PatientProgress
import org.json.JSONObject
import java.util.Locale

@Composable
fun PatientHistoryScreen(patientId: Long, onBack: () -> Unit, readOnly: Boolean = false) {
    var retry by remember { mutableIntStateOf(0) }
    val state by rememberProgressState(patientId, retry = retry)
    PatientHistoryContent(state.progress, state.error, onBack, { retry++ }, readOnly)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PatientHistoryContent(
    progress: PatientProgress?, error: String?, onBack: () -> Unit, onRetry: () -> Unit,
    readOnly: Boolean = false
) {
    Scaffold(topBar = {
        AppTopBar(title = { Text("Historial") }, navigationIcon = {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Volver") }
        })
    }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding).testTag("patient_history"),
            contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Text("Últimos 6 meses", style = MaterialTheme.typography.headlineSmall)
                Text("Terapias y crisis, de la más reciente a la más antigua.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (readOnly) Text("Consulta de solo lectura", color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 8.dp))
            }
            when {
                error != null -> item {
                    Text(error, color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = onRetry) { Text("Reintentar") }
                }
                progress == null -> item { CircularProgressIndicator() }
                progress.history.isEmpty() -> item {
                    Card(Modifier.fillMaxWidth()) {
                        Text("Aún no hay terapias ni crisis registradas en los últimos 6 meses.", Modifier.padding(20.dp))
                    }
                }
                else -> {
                    items(progress.history, key = { it.key }) { record -> HistoryRecordCard(record) }
                    if (progress.noiseAnalyses.isNotEmpty()) item {
                        Text("Los análisis de ruido se muestran como referencia y no se cuentan como crisis reportadas.",
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

@Composable
private fun HistoryRecordCard(record: HistoryRecord) {
    when (record) {
        is HistoryRecord.Crisis -> CrisisDetailCard(record.event)
        is HistoryRecord.Therapy -> Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Terapia sonora", style = MaterialTheme.typography.titleMedium)
                Text(progressDate(record.timestamp), style = MaterialTheme.typography.bodySmall)
                Text("Tiempo reproducido: ${elapsedTherapy(record.session.durationSeconds.toLong())}")
                Text("Frecuencia central: ${record.session.notchFrequency} Hz")
                val noise = when (record.session.noiseType) {
                    "PINK" -> "Rosa"; "BROWN" -> "Marrón"; "WHITE" -> "Blanco"; else -> record.session.noiseType
                }
                Text("Sonido: $noise · ancho: ${record.session.widthOctaves} octavas",
                    style = MaterialTheme.typography.bodySmall)
            }
        }
        is HistoryRecord.NoiseAnalysis -> OutlinedCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Análisis de ruido", style = MaterialTheme.typography.titleMedium)
                Text(progressDate(record.timestamp), style = MaterialTheme.typography.bodySmall)
                Text("Nivel estimado: ${String.format(Locale.getDefault(), "%.1f", record.record.maxDecibels)} dB")
                Text("Medición del teléfono sin calibrar. No equivale a una medición clínica de dB SPL.",
                    style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun CrisisDetailCard(event: CrisisEvent) {
    var expanded by rememberSaveable(event.eventId) { mutableStateOf(false) }
    val payload = remember(event.payloadJson) { runCatching { JSONObject(event.payloadJson) }.getOrDefault(JSONObject()) }
    val intensity = if (payload.isNull("intensity")) null else payload.optInt("intensity").takeIf { it in 1..10 }
    Card(onClick = { expanded = !expanded }, modifier = Modifier.fillMaxWidth()
        .testTag("history_crisis_${event.eventId}")
        .semantics { stateDescription = if (expanded) "Detalles expandidos" else "Detalles contraídos" }) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(if (event.kind == "manual") "Crisis reportada" else "Crisis confirmada",
                        style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(progressDate(event.capturedAtMs), style = MaterialTheme.typography.bodySmall)
                }
                Icon(if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    if (expanded) "Ocultar detalles" else "Ver detalles")
            }
            Text("Intensidad: ${intensity?.let { "$it/10" } ?: "No registrada"}")
            if (expanded) {
                HorizontalDivider()
                val noise = payload.optJSONObject("metrics")?.let { CrisisMath.value(it, "noise_dbfs") }
                Text("Ruido relativo: ${noise?.let { String.format(Locale.getDefault(), "%.1f dBFS", it) } ?: "No registrado"}")
                Text("Duración: ${event.durationMinutes?.let { "$it min" } ?: "No registrado"}")
                Text("Impacto en el sueño: ${event.sleepImpact ?: "No registrado"}")
                Text("dBFS expresa el nivel relativo del micrófono; no son decibeles SPL calibrados.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(if (event.synced) "Sincronizada" else "Guardada en tu teléfono",
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            } else {
                Text("Toca para ver ruido, duración y sueño", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}
