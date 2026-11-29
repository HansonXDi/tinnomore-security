package com.tinnomore.ui.screen.patient

import com.tinnomore.ui.components.AppTopBar


import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tinnomore.util.NotchProcessor
import com.tinnomore.viewmodel.CrisisState
import com.tinnomore.viewmodel.CrisisViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CrisisScreen(
    patientId: Long,
    onBack: () -> Unit,
    onNavigateToTherapy: (NotchProcessor.NoiseType?) -> Unit = {},
    vm: CrisisViewModel = viewModel()
) {
    val context   = LocalContext.current
    val state     by vm.state.collectAsState()
    val result    by vm.result.collectAsState()
    val progress  by vm.progress.collectAsState()
    val elapsed   by vm.elapsedSeconds.collectAsState()

    // Launcher para solicitar permiso RECORD_AUDIO
    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) vm.startRecording(patientId, context.filesDir)
        else         vm.onPermissionDenied()
    }

    Scaffold(
        topBar = {
            AppTopBar(
                title = { Text("Crisis de Tinnitus") },
                navigationIcon = {
                    IconButton(onClick = { vm.reset(); onBack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Volver", tint = Color.White)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor    = Color(0xFFB3544C),
                    titleContentColor = Color.White
                )
            )
        }
    ) { padding ->
        Box(
            modifier          = Modifier.fillMaxSize().padding(padding).padding(24.dp),
            contentAlignment  = Alignment.Center
        ) {
            when (state) {

                // ── IDLE: pantalla inicial ────────────────────────────────
                CrisisState.IDLE -> Column(
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    
                    Spacer(Modifier.height(20.dp))
                    Text(
                        "¿Estás sufriendo una crisis?",
                        fontSize   = 22.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign  = TextAlign.Center
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "Al pulsar el botón la app grabará el ambiente acústico " +
                        "durante 10 segundos y ajustará tu terapia automáticamente.",
                        textAlign = TextAlign.Center,
                        color     = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f),
                        modifier  = Modifier.padding(bottom = 32.dp)
                    )
                    Button(
                        onClick = {
                            val hasPerm = ContextCompat.checkSelfPermission(
                                context, Manifest.permission.RECORD_AUDIO
                            ) == PackageManager.PERMISSION_GRANTED
                            if (hasPerm) vm.startRecording(patientId, context.filesDir)
                            else permLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        },
                        colors   = ButtonDefaults.buttonColors(containerColor = Color(0xFFB3544C)),
                        modifier = Modifier.fillMaxWidth().height(56.dp)
                    ) {
                        Text("ANALIZAR AMBIENTE", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    }
                }

                // ── SIN PERMISO (HU-01-2) ─────────────────────────────────
                CrisisState.NO_PERMISSION -> Column(
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    
                    Spacer(Modifier.height(16.dp))
                    Text(
                        "Sin acceso al micrófono",
                        fontSize   = 20.sp,
                        fontWeight = FontWeight.Bold,
                        color      = MaterialTheme.colorScheme.error
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "La aplicación no tiene acceso al micrófono, o lo está usando otra app (por ejemplo, una llamada). " +
                        "Concede el permiso o cierra la otra app para poder analizar el ambiente.",
                        textAlign = TextAlign.Center,
                        modifier  = Modifier.padding(bottom = 20.dp)
                    )
                    Button(onClick = { permLauncher.launch(Manifest.permission.RECORD_AUDIO) }) {
                        Text("Conceder permiso")
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { vm.reset() }) { Text("Volver") }
                }

                // ── GRABANDO (HU-01-1) ────────────────────────────────────
                CrisisState.RECORDING -> Column(
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    
                    Spacer(Modifier.height(20.dp))
                    Text("Grabando ambiente...", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(6.dp))
                    Text("$elapsed / 10 segundos", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(20.dp))
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.fillMaxWidth().height(10.dp),
                        color    = Color(0xFFB3544C)
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "No muevas el teléfono para obtener una lectura precisa",
                        fontSize  = 12.sp,
                        color     = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }

                // ── ANALIZANDO (HU-02-1) ──────────────────────────────────
                CrisisState.ANALYZING -> Column(
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    CircularProgressIndicator(color = Color(0xFFB3544C), modifier = Modifier.size(56.dp))
                    Spacer(Modifier.height(16.dp))
                    Text("Analizando el audio...", fontSize = 18.sp)
                }

                // ── AMBIENTE SEGURO (HU-02-3) ─────────────────────────────
                CrisisState.SAFE -> result?.let { r ->
                    // 0.5.13: colores que funcionan en modo oscuro (antes la tarjeta era clara con texto claro).
                    val safeColor = if (com.tinnomore.ui.theme.isTinDarkTheme()) Color(0xFF7FB0A3) else Color(0xFF3F7D6F)
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.verticalScroll(rememberScrollState())) {
                        
                        Spacer(Modifier.height(12.dp))
                        Text(
                            "Ambiente seguro",
                            fontSize   = 24.sp,
                            fontWeight = FontWeight.Bold,
                            color      = safeColor
                        )
                        Text(
                            "${r.decibels.toInt()} dB(A)",
                            fontSize   = 40.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color      = safeColor
                        )
                        LevelDetails(r)
                        Spacer(Modifier.height(12.dp))
                        Text(r.message, textAlign = TextAlign.Center, modifier = Modifier.padding(bottom = 16.dp))

                        Card(colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor   = MaterialTheme.colorScheme.onSecondaryContainer
                        )) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                Text("Terapias recomendadas", fontWeight = FontWeight.Bold)
                                Spacer(Modifier.height(8.dp))
                                TherapyRow(Color(0xFFD9DEE3), "Ruido blanco") { onNavigateToTherapy(NotchProcessor.NoiseType.WHITE) }
                                TherapyRow(Color(0xFFD9A7B5), "Ruido rosa") { onNavigateToTherapy(NotchProcessor.NoiseType.PINK) }
                                TherapyRow(Color(0xFF8A6A55), "Ruido marrón") { onNavigateToTherapy(NotchProcessor.NoiseType.BROWN) }
                            }
                        }
                        Spacer(Modifier.height(20.dp))
                        OutlinedButton(onClick = { vm.reset() }) { Text("Nuevo análisis") }
                    }
                }

                // ── AMBIENTE PELIGROSO (HU-02-2) ──────────────────────────
                CrisisState.DANGEROUS -> result?.let { r ->
                    val dark = com.tinnomore.ui.theme.isTinDarkTheme()
                    val danger = if (dark) Color(0xFFE8857C) else Color(0xFFB3544C)
                    val amber = if (dark) Color(0xFFFFB74D) else Color(0xFFB86E2C)
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.verticalScroll(rememberScrollState())) {
                        
                        Spacer(Modifier.height(12.dp))
                        Icon(Icons.Default.Warning, contentDescription = null, tint = danger, modifier = Modifier.size(48.dp))
                        Text(
                            "¡Riesgo de daño auditivo!",
                            fontSize   = 22.sp,
                            fontWeight = FontWeight.Bold,
                            color      = danger,
                            textAlign  = TextAlign.Center
                        )
                        Text(
                            "${r.decibels.toInt()} dB(A)",
                            fontSize   = 40.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color      = danger
                        )
                        LevelDetails(r)

                        Spacer(Modifier.height(12.dp))
                        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                            Column(modifier = Modifier.padding(14.dp)) {
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    "ADVERTENCIA: ${r.message}",
                                    textAlign = TextAlign.Center,
                                    color     = MaterialTheme.colorScheme.error,
                                    fontSize  = 14.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Spacer(Modifier.height(8.dp))

                                Text(
                                    "Es poco recomendable usar terapias en un ambiente tan ruidoso.",
                                    textAlign = TextAlign.Center,
                                    color     = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize  = 13.sp
                                )
                            }
                        }
                        
                        Spacer(Modifier.height(16.dp))

                        Card(
                            colors = CardDefaults.cardColors(
                                containerColor = if (dark) Color(0xFF3A2C1C) else Color(0xFFF7EEDF),
                                contentColor   = if (dark) Color(0xFFF5E6D3) else Color(0xFF3A2C1C)
                            ),
                            border = BorderStroke(1.dp, Color(0xFFFFB74D))
                        ) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                Text("Recomendación de emergencia", fontWeight = FontWeight.Bold, color = amber)
                                Spacer(Modifier.height(8.dp))
                                
                                Text("Se recomienda el uso de ruidos calmantes para mitigar el impacto del ruido actual.", fontSize = 14.sp)
                                Spacer(Modifier.height(12.dp))

                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Surface(color = Color(0xFF8A6A55), shape = androidx.compose.foundation.shape.CircleShape, modifier = Modifier.size(18.dp)) {}
                                    Spacer(Modifier.width(8.dp))
                                    Column {
                                        Text("Ruido Marrón", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                                        Text("La opción más segura para proteger tus oídos", fontSize = 12.sp, color = LocalContentColor.current.copy(alpha = .75f))
                                    }
                                }
                                
                                Spacer(Modifier.height(16.dp))

                                Button(
                                    onClick = { onNavigateToTherapy(NotchProcessor.NoiseType.BROWN) },
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFB86E2C), contentColor = Color.White),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("IR A RUIDO MARRÓN")
                                }
                                
                                Spacer(Modifier.height(8.dp))

                                OutlinedButton(
                                    onClick = { onNavigateToTherapy(null) },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("Ver opciones de terapia sonora")
                                }
                            }
                        }

                        Spacer(Modifier.height(20.dp))
                        OutlinedButton(onClick = { vm.reset() }) { Text("Nuevo análisis") }
                    }
                }
            }
        }
    }
}

/** 0.5.13: el número grande es el promedio de 10 s; aquí van el máximo y la precisión. */
@Composable
private fun LevelDetails(r: com.tinnomore.viewmodel.CrisisResult) {
    Text(
        "Promedio de 10 s · máximo ${r.maxDecibels.toInt()} dB(A)",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    if (r.saturated) Text(
        "El micrófono llegó a su tope: el ruido real puede ser aún mayor.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.error,
        textAlign = TextAlign.Center
    )
    Text(
        "Estimación con el micrófono del teléfono (± 5 dB aprox.).",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center
    )
}

@Composable
private fun TherapyRow(dot: Color, label: String, onClick: () -> Unit) {
    Row(
        modifier          = Modifier.fillMaxWidth().padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // 0.5.8: punto de color en lugar de emoji; botón con verbo claro.
        Surface(color = dot, shape = androidx.compose.foundation.shape.CircleShape, modifier = Modifier.size(16.dp)) {}
        Spacer(Modifier.width(10.dp))
        Text(label, fontSize = 14.sp, modifier = Modifier.weight(1f))
        TextButton(onClick = onClick) {
            Text("Escuchar", fontWeight = FontWeight.Bold)
        }
    }
}
