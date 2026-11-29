package com.tinnomore.ui.screen.patient

import com.tinnomore.ui.components.AppTopBar


import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.tinnomore.data.db.entity.User
import com.tinnomore.progress.PatientProgress
import com.tinnomore.progress.ProgressPeriod
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

@Composable
fun PatientProfileScreen(
    user: User, onBack: () -> Unit, onEdit: () -> Unit,
    onHistory: () -> Unit, onConnections: () -> Unit, onPhoto: () -> Unit = {}
) {
    var period by rememberSaveable(user.id) { mutableStateOf(ProgressPeriod.WEEK) }
    var retry by remember { mutableIntStateOf(0) }
    val state by rememberProgressState(user.id, period, retry)
    PatientProfileContent(user, period, { period = it }, state.progress, state.error, { retry++ },
        onBack, onEdit, onHistory, onConnections,onPhoto)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PatientProfileContent(
    user: User, period: ProgressPeriod, onPeriod: (ProgressPeriod) -> Unit,
    progress: PatientProgress?, error: String?, onRetry: () -> Unit,
    onBack: () -> Unit, onEdit: () -> Unit, onHistory: () -> Unit, onConnections: () -> Unit, onPhoto: () -> Unit = {}
) {
    Scaffold(topBar = {
        AppTopBar(title = { Text("Mi Perfil") }, navigationIcon = {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Volver") }
        })
    }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding).testTag("patient_profile"),
            contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            item {
                Card(onClick = onEdit, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                    modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        com.tinnomore.sprint3.UserAvatar(user, Modifier.size(64.dp).clickable(onClickLabel="Cambiar foto", onClick=onPhoto).testTag("profile_photo"))
                        FilledTonalButton(onClick=onPhoto, modifier=Modifier.testTag("change_photo")) {
                            Icon(Icons.Default.Edit, null, modifier=Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Cambiar foto")
                        }
                        Text(user.name, style = MaterialTheme.typography.headlineSmall)
                        Text(user.email)
                        Text("RUT: ${user.rut}", style = MaterialTheme.typography.bodyMedium)
                        FilledTonalButton(onClick = onEdit, modifier = Modifier.testTag("edit_profile")) {
                            Icon(Icons.Default.Edit, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Editar datos")
                        }
                    }
                }
            }
            item {
                Text("Tu progreso", style = MaterialTheme.typography.headlineSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ProgressPeriod.entries.forEach { value ->
                        FilterChip(selected = period == value, onClick = { onPeriod(value) },
                            label = { Text(value.label) }, modifier = Modifier.testTag("period_${value.name}"))
                    }
                }
                Text(if (period == ProgressPeriod.WEEK) "Últimos 7 días" else "Último mes",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            when {
                error != null -> item {
                    Text(error, color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = onRetry) { Text("Reintentar") }
                }
                progress == null -> item { CircularProgressIndicator() }
                else -> {
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                            SummaryCard("Terapia realizada", String.format(Locale.getDefault(), "%.2f h", progress.therapyHours),
                                elapsedTherapy(progress.therapySeconds), Modifier.weight(1f).testTag("therapy_hours"))
                            SummaryCard("Crisis reportadas", progress.crisisCount.toString(),
                                "En este periodo", Modifier.weight(1f).testTag("crisis_count"))
                        }
                    }
                    item { IntensityChart(progress) }
                }
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    com.tinnomore.sprint3.ExportReportsButton(user)
                    OutlinedButton(onClick = onHistory, modifier = Modifier.fillMaxWidth()) { Text("Ver historial de 6 meses") }
                    OutlinedButton(onClick = onConnections, modifier = Modifier.fillMaxWidth()) { Text("Conexión con especialista") }
                }
            }
        }
    }
}

@Composable
private fun SummaryCard(title: String, value: String, detail: String, modifier: Modifier) {
    OutlinedCard(modifier) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.labelLarge)
            Text(value, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary)
            Text(detail, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun IntensityChart(progress: PatientProgress) {
    val zone = ZoneId.systemDefault()
    val points = remember(progress, zone) { progress.intensityPoints(zone) }
    val from = Instant.ofEpochMilli(progress.window.fromMs).atZone(zone).toLocalDate()
    val to = Instant.ofEpochMilli(progress.window.throughMs).atZone(zone).toLocalDate()
    val dateFormat = DateTimeFormatter.ofPattern("d MMM", Locale.forLanguageTag("es-CL"))
    val primary = MaterialTheme.colorScheme.primary
    val grid = MaterialTheme.colorScheme.outlineVariant
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Intensidad de tinnitus", style = MaterialTheme.typography.titleLarge)
            Text("Promedio diario de tus registros de síntomas · escala 1 a 10",
                style = MaterialTheme.typography.bodySmall)
            if (points.isEmpty()) {
                Text("No hay registros de intensidad en este periodo.", modifier = Modifier.testTag("intensity_empty"))
            } else {
                val accessible = points.joinToString("; ") {
                    "${dateFormat.format(it.date)}: ${String.format(Locale.getDefault(), "%.1f", it.average)} de 10, ${it.reports} registros"
                }
                Row(Modifier.fillMaxWidth().height(176.dp)) {
                    Column(Modifier.fillMaxHeight().padding(end = 8.dp), verticalArrangement = Arrangement.SpaceBetween) {
                        Text("10", style = MaterialTheme.typography.labelSmall)
                        Text("5", style = MaterialTheme.typography.labelSmall)
                        Text("0", style = MaterialTheme.typography.labelSmall)
                    }
                    Canvas(Modifier.weight(1f).fillMaxHeight().testTag("intensity_chart")
                        .semantics { contentDescription = "Intensidad promedio por día. $accessible" }) {
                        val inset = 6.dp.toPx()
                        val usableWidth = (size.width - inset * 2).coerceAtLeast(1f)
                        val usableHeight = (size.height - inset * 2).coerceAtLeast(1f)
                        listOf(0f, 0.5f, 1f).forEach { fraction ->
                            val y = inset + usableHeight * fraction
                            drawLine(grid, Offset(inset, y), Offset(inset + usableWidth, y), 1.dp.toPx())
                        }
                        val days = ChronoUnit.DAYS.between(from, to).coerceAtLeast(1)
                        val positions = points.map { point ->
                            Offset(inset + (ChronoUnit.DAYS.between(from, point.date).toFloat() / days) * usableWidth,
                                inset + (1f - point.average.toFloat() / 10f) * usableHeight)
                        }
                        // Empty days remain gaps, rather than an invented zero or interpolated symptom report.
                        positions.zipWithNext().forEachIndexed { index, (first, second) ->
                            if (ChronoUnit.DAYS.between(points[index].date, points[index + 1].date) == 1L) {
                                drawLine(primary, first, second, 2.dp.toPx())
                            }
                        }
                        positions.forEach { drawCircle(primary, 4.dp.toPx(), it) }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(dateFormat.format(from), style = MaterialTheme.typography.labelSmall)
                    Text(dateFormat.format(to), style = MaterialTheme.typography.labelSmall)
                }
                Text("${points.sumOf { it.reports }} registros · los días sin registro quedan vacíos.",
                    style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
