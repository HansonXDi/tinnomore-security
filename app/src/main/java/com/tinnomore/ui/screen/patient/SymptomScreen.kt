package com.tinnomore.ui.screen.patient

import com.tinnomore.ui.components.AppTopBar


import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tinnomore.data.db.entity.SymptomEntry
import com.tinnomore.viewmodel.SymptomUiState
import com.tinnomore.viewmodel.SymptomViewModel
import com.tinnomore.ui.components.DiscreteRatingSlider
import java.text.SimpleDateFormat
import java.util.*

private val SymptomPrimary: Color @Composable get() =
    if(com.tinnomore.ui.theme.isTinDarkTheme()) MaterialTheme.colorScheme.primaryContainer else Color(0xFF3E6A93)
private val SymptomPrimaryDark = Color(0xFF2E4257)   // TinBlueDark

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SymptomScreen(
    patientId: Long,
    onBack: () -> Unit,
    showBackButton: Boolean = false,
    topTabs: (@Composable () -> Unit)? = null,
    vm: SymptomViewModel = viewModel()
) {
    val uiState by vm.uiState.collectAsState()
    val toast   by vm.toast.collectAsState()

    var showDialog       by remember { mutableStateOf(false) }
    var editingSymptom   by remember { mutableStateOf<SymptomEntry?>(null) }

    LaunchedEffect(patientId) { vm.loadSymptoms(patientId) }

    toast?.let { (_, msg) ->
        LaunchedEffect(msg) {
            kotlinx.coroutines.delay(3000)
            vm.clearToast()
        }
    }

    Scaffold(
        topBar = {
            Column {
                AppTopBar(
                    title = { Text(if (topTabs != null) "Mis Registros" else "Registro de Síntomas") },
                    navigationIcon = {
                        if (showBackButton) {
                            IconButton(onClick = onBack) {
                                Icon(Icons.Default.ArrowBack, "Volver", tint = Color.White)
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor    = SymptomPrimary,
                        titleContentColor = Color.White
                    )
                )
                topTabs?.invoke()
            }
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick          = { editingSymptom = null; showDialog = true },
                containerColor   = SymptomPrimary
            ) {
                Icon(Icons.Default.Add, "Registrar síntoma", tint = Color.White)
            }
        },
        snackbarHost = {
            toast?.let { (isSuccess, msg) ->
                Snackbar(
                    modifier          = Modifier.padding(8.dp),
                    containerColor    = if (isSuccess) Color(0xFF3F7D6F) else MaterialTheme.colorScheme.error,
                    contentColor      = Color.White
                ) { Text(msg) }
            }
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            when (val s = uiState) {

                is SymptomUiState.Loading -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }

                is SymptomUiState.Success -> {
                    if (s.symptoms.isEmpty()) {
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Text("No tienes registros.", fontSize = 18.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.height(16.dp))
                            Button(onClick = { editingSymptom = null; showDialog = true }) {
                                Text("Crear mi primer registro")
                            }
                        }
                    } else {
                        LazyColumn(modifier = Modifier.fillMaxSize().padding(8.dp)) {
                            items(s.symptoms, key = { it.id }) { symptom ->
                                SymptomCard(symptom = symptom) {
                                    editingSymptom = symptom
                                    showDialog = true
                                }
                            }
                        }
                    }
                }

                is SymptomUiState.Error -> {
                    Text(s.message, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp))
                }
            }
        }
    }

    if (showDialog) {
        SymptomDialog(
            existing  = editingSymptom,
            onDismiss = { showDialog = false },
            onSave    = { intensity, duration, sleep, concentration ->
                val e = editingSymptom
                if (e != null) {
                    vm.updateSymptom(
                        id                = e.id,
                        patientId         = patientId,
                        originalTimestamp = e.timestamp,
                        intensity         = intensity,
                        durationMinutes   = duration,
                        sleepImpact       = sleep,
                        concentrationImpact = concentration
                    )
                } else {
                    vm.saveSymptom(patientId, intensity, duration, sleep, concentration)
                }
                showDialog = false
            }
        )
    }
}

// ─── Tarjeta de síntoma ──────────────────────────────────────────────────────

@Composable
private fun SymptomCard(symptom: SymptomEntry, onEdit: () -> Unit) {
    val fmt     = SimpleDateFormat("dd/MM/yyyy  HH:mm", Locale.getDefault())
    val canEdit = System.currentTimeMillis() - symptom.timestamp < 24 * 3_600_000L

    Card(
        modifier  = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        elevation = CardDefaults.cardElevation(2.dp)
    ) {
        Row(
            modifier          = Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    fmt.format(Date(symptom.timestamp)),
                    fontSize = 14.sp,
                    color    = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Intensidad: ", fontWeight = FontWeight.Medium, fontSize = 14.sp)
                    IntensityChip(symptom.intensity)
                }
                symptom.durationMinutes?.let {
                    Text("Duración: $it min", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface)
                }
                symptom.sleepImpact?.let {
                    Text("Impacto sueño: $it/10", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface)
                }
                symptom.concentrationImpact?.let {
                    Text("Concentración: $it/10", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface)
                }
            }
            if (canEdit) {
                IconButton(onClick = onEdit) {
                    Icon(Icons.Default.Edit, "Editar", tint = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

@Composable
private fun IntensityChip(intensity: Int) {
    val color = when {
        intensity <= 3 -> Color(0xFF3F7D6F)
        intensity <= 6 -> Color(0xFFB86E2C)
        else           -> Color(0xFFB3544C)
    }
    Surface(color = color, shape = MaterialTheme.shapes.extraSmall) {
        Text(
            "$intensity / 10",
            color      = Color.White,
            fontWeight = FontWeight.Bold,
            fontSize   = 14.sp,
            modifier   = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}

// ─── Diálogo de registro / edición ──────────────────────────────────────────

@Composable
private fun SymptomDialog(
    existing: SymptomEntry?,
    onDismiss: () -> Unit,
    onSave: (Int?, Int?, Int?, Int?) -> Unit
) {
    var intensity             by remember { mutableIntStateOf(existing?.intensity ?: 5) }
    var intensityTouched      by remember { mutableStateOf(existing != null) }
    var durationText          by remember { mutableStateOf(existing?.durationMinutes?.toString() ?: "") }
    var sleepImpact           by remember { mutableIntStateOf(existing?.sleepImpact ?: 5) }
    var concentrationImpact   by remember { mutableIntStateOf(existing?.concentrationImpact ?: 5) }
    var showIntensityError    by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (existing != null) "Editar registro" else "Registrar síntomas") },
        text  = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                DiscreteRatingSlider(
                    label          = "Intensidad del tinnitus",
                    value          = intensity,
                    onValueChange  = {
                        intensity = it
                        intensityTouched = true
                        showIntensityError = false
                    },
                    modifier       = Modifier.fillMaxWidth()
                )
                if(!intensityTouched) Text("Selecciona tu intensidad con la barra o los botones.",style=MaterialTheme.typography.bodySmall)
                if (showIntensityError) {
                    Text("Selecciona intensidad y una duración válida (0 o más minutos).", color = MaterialTheme.colorScheme.error, fontSize = 14.sp)
                }

                Spacer(Modifier.height(12.dp))

                OutlinedTextField(
                    value         = durationText,
                    onValueChange = { durationText = it },
                    label         = { Text("Duración (minutos)") },
                    modifier      = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType=KeyboardType.Number),
                    singleLine    = true
                )

                Spacer(Modifier.height(12.dp))

                DiscreteRatingSlider(
                    label = "Impacto en el sueño",
                    value = sleepImpact,
                    onValueChange = { sleepImpact = it }
                )

                Spacer(Modifier.height(8.dp))

                DiscreteRatingSlider(
                    label = "Impacto en la concentración",
                    value = concentrationImpact,
                    onValueChange = { concentrationImpact = it }
                )
            }
        },
        confirmButton = {
            Button(onClick = {
                if (!intensityTouched || durationText.toIntOrNull()?.let { it < 0 } != false) { showIntensityError = true; return@Button }
                onSave(
                    intensity,
                    durationText.toIntOrNull(),
                    sleepImpact,
                    concentrationImpact
                )
            }) { Text("Guardar") }
        },
        dismissButton = {
            OutlinedButton(onClick = onDismiss) { Text("Cancelar") }
        }
    )
}
