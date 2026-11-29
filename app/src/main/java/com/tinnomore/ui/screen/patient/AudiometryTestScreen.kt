package com.tinnomore.ui.screen.patient

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Earbuds
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Headset
import androidx.compose.material.icons.filled.HeadsetOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tinnomore.data.api.HeadphonePreset
import com.tinnomore.ui.theme.TinGreen
import com.tinnomore.util.FrequencyPredictor
import com.tinnomore.util.HeadphoneSearch
import com.tinnomore.viewmodel.AudiometryTestStep
import com.tinnomore.viewmodel.EqSelectionState
import com.tinnomore.viewmodel.AudiometryTestViewModel

// ── Paleta específica de la audiometría guiada (fondo oscuro / verde pastel,
//    reutilizando el verde propio de la app en vez de un verde neón) ─────────
private val TestBg          = Color(0xFF0A0F0A)
private val TestSurface     = Color(0xFF121A12)
private val PastelGreen     = Color(0xFFA5D6A7)          // texto principal
private val DimGreen        = TinGreen.copy(alpha = 0.45f) // grillas / detalles secundarios
private val ButtonGreen     = TinGreen                    // botones: verde de la app, más oscuro
private val WarnRed         = Color(0xFFEF9A9A)

/**
 * Pantalla de audiometría autoadministrada.
 *
 * Flujo (ver AudiometryTestViewModel):
 *   1. Calibración/volumen (placeholder) — exige entorno silencioso + auriculares.
 *   2. Advertencia de riesgo → instrucciones → prueba por frecuencia/nivel (ISO 389-7:2019).
 *   3. Vista previa del audiograma resultante y opción de guardar.
 */
@Composable
fun AudiometryTestScreen(
    onExit: () -> Unit,
    onSaveResults: (Map<Int, Int>, Set<Int>) -> Unit,
    vm: AudiometryTestViewModel = viewModel()
) {
    val step by vm.step.collectAsState()

    // Pantalla inmersiva: oculta la barra de estado y la de navegación del
    // sistema mientras dure el test, restaurándolas al salir.
    ImmersiveSystemBars()

    // Salir a mitad de la prueba borra el progreso, así que confirmamos antes
    // de hacerlo — ya sea con la flecha de la barra superior o con el botón
    // de retroceso físico/gesto del sistema.
    var showExitConfirm by remember { mutableStateOf(false) }
    val requestExit = { showExitConfirm = true }
    BackHandler(onBack = requestExit)

    Surface(modifier = Modifier.fillMaxSize(), color = TestBg) {
        Column(Modifier.fillMaxSize()) {
            AudiometryTestTopBar(onExit = requestExit)

            AnimatedContent(
                targetState = step,
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "audiometry_test_step",
                modifier = Modifier.weight(1f)
            ) { current ->
                when (current) {
                    AudiometryTestStep.CALIBRATION  -> CalibrationStep(vm)
                    AudiometryTestStep.EQ_CALIBRATION -> EqCalibrationStep(vm)
                    AudiometryTestStep.RISK_WARNING -> RiskWarningStep(vm)
                    AudiometryTestStep.INSTRUCTIONS -> InstructionsStep(vm)
                    AudiometryTestStep.TESTING      -> TestingStep(vm)
                    AudiometryTestStep.RESULTS      -> ResultsStep(vm, onSaveResults, onExit)
                }
            }
        }
    }

    if (showExitConfirm) {
        AlertDialog(
            onDismissRequest = { showExitConfirm = false },
            containerColor = TestSurface,
            titleContentColor = PastelGreen,
            textContentColor = PastelGreen.copy(alpha = 0.85f),
            title = { Text("¿Salir del test?") },
            text = {
                Text(
                    "Se perderá el progreso de la prueba y tendrás que empezar " +
                        "de nuevo desde el principio."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showExitConfirm = false
                    vm.exitTest()
                    onExit()
                }) {
                    Text("Salir", color = WarnRed, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showExitConfirm = false }) {
                    Text("Cancelar", color = PastelGreen)
                }
            }
        )
    }
}

/** Oculta las barras del sistema (estado + navegación) mientras esta pantalla esté visible. */
@Composable
private fun ImmersiveSystemBars() {
    val view = LocalView.current
    if (view.isInEditMode) return
    DisposableEffect(Unit) {
        val window = (view.context as? Activity)?.window
        val controller = window?.let { WindowInsetsControllerCompat(it, view) }
        // BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE hace que, si el usuario desliza
        // desde el borde para asomar la barra de estado/navegación, esta se
        // muestre sólo de forma flotante y transitoria y vuelva a ocultarse
        // sola — a diferencia de BEHAVIOR_DEFAULT, que la deja visible de
        // forma permanente y tapa la UI por el resto del test.
        controller?.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose {
            controller?.show(WindowInsetsCompat.Type.systemBars())
        }
    }
}

/** Barra superior minimalista: sólo la flecha de volver, sin título, para una experiencia inmersiva. */
@Composable
private fun AudiometryTestTopBar(onExit: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(TestSurface)
            .padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onExit) {
            Icon(Icons.Default.ArrowBack, contentDescription = "Salir", tint = PastelGreen)
        }
        Spacer(Modifier.weight(1f))
        CompositionLocalProvider(LocalContentColor provides PastelGreen) {
            com.tinnomore.sprint3.HelpButton("guided_audiometry")
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────
//  Paso 1 — Calibración / volumen (placeholder, sólo chequeo de auriculares)
// ─────────────────────────────────────────────────────────────────────────

@Composable
private fun CalibrationStep(vm: AudiometryTestViewModel) {
    val headphonesConnected by vm.headphonesConnected.collectAsState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            if (headphonesConnected) Icons.Default.Headset else Icons.Default.HeadsetOff,
            contentDescription = null,
            tint = PastelGreen,
            modifier = Modifier.size(72.dp)
        )
        Spacer(Modifier.height(24.dp))
        Text(
            "Preparación del test",
            color = PastelGreen,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(16.dp))
        Text(
            "Antes de empezar, asegúrate de estar en un ambiente silencioso, " +
                "sin ruido de fondo ni interrupciones. Esto es fundamental para " +
                "que los resultados sean confiables.",
            color = PastelGreen.copy(alpha = 0.85f),
            fontSize = 15.sp,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(24.dp))

        Card(
            colors = CardDefaults.cardColors(containerColor = TestSurface),
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, if (headphonesConnected) DimGreen else WarnRed.copy(alpha = 0.6f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    if (headphonesConnected) "Auriculares conectados" else "Conecta tus auriculares",
                    color = if (headphonesConnected) PastelGreen else WarnRed,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "El test debe realizarse siempre con auriculares (con o sin cable). " +
                        "No podrás continuar hasta detectar unos conectados.",
                    color = PastelGreen.copy(alpha = 0.7f),
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center
                )
            }
        }

        Spacer(Modifier.height(32.dp))

        Button(
            onClick = { vm.proceedFromCalibration() },
            enabled = headphonesConnected,
            modifier = Modifier.fillMaxWidth().height(52.dp),
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = ButtonGreen,
                disabledContainerColor = ButtonGreen.copy(alpha = 0.3f)
            )
        ) {
            Text("Continuar", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────
//  Paso 1b — Ecualización por modelo de auricular
// ─────────────────────────────────────────────────────────────────────────

@Composable
private fun EqCalibrationStep(vm: AudiometryTestViewModel) {
    val detectedName by vm.detectedHeadphoneName.collectAsState()
    val manualSearchMode by vm.manualSearchMode.collectAsState()
    val eqState by vm.eqState.collectAsState()
    var manualQuery by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp)
    ) {
        Text(
            "Ecualización de auriculares",
            color = PastelGreen,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(Modifier.height(8.dp))
        Text(
            "Cada modelo de auricular colorea el sonido de forma distinta. Vamos " +
                "a compensar eso para que el volumen relativo entre frecuencias " +
                "sea lo más fiel posible durante la prueba.",
            color = PastelGreen.copy(alpha = 0.85f),
            fontSize = 14.sp
        )
        Spacer(Modifier.height(20.dp))

        // ── Modelo detectado automáticamente ────────────────────────────────
        if (detectedName != null && !manualSearchMode) {
            Card(
                colors = CardDefaults.cardColors(containerColor = TestSurface),
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, DimGreen),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(16.dp)) {
                    Text(
                        "Detectamos estos auriculares:",
                        color = PastelGreen.copy(alpha = 0.7f),
                        fontSize = 13.sp
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        detectedName ?: "",
                        color = PastelGreen,
                        fontWeight = FontWeight.Bold,
                        fontSize = 17.sp
                    )
                    Spacer(Modifier.height(14.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = { vm.confirmDetectedHeadphone() },
                            enabled = eqState !is EqSelectionState.Loading,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = ButtonGreen)
                        ) {
                            Text("Sí, son estos", color = Color.White, fontSize = 13.sp)
                        }
                        OutlinedButton(
                            onClick = { vm.startManualSearch() },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, PastelGreen.copy(alpha = 0.6f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = PastelGreen)
                        ) {
                            Text("No, buscar otro", fontSize = 13.sp)
                        }
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
        } else if (detectedName == null) {
            Text(
                "No pudimos detectar el modelo automáticamente. Escríbelo abajo o " +
                    "elige un preajuste básico.",
                color = PastelGreen.copy(alpha = 0.6f),
                fontSize = 13.sp,
                fontStyle = FontStyle.Italic
            )
            Spacer(Modifier.height(16.dp))
        }

        // ── Búsqueda manual (sólo visible tras descartar el modelo detectado,
        //    o directamente si no se detectó ninguno) ────────────────────────
        val showManualSearch = manualSearchMode || detectedName == null
        if (showManualSearch) {
            val allModels by vm.headphoneModels.collectAsState()
            val modelsLoading by vm.modelsLoading.collectAsState()
            val modelsError by vm.modelsError.collectAsState()
            val suggestions = remember(manualQuery, allModels) {
                HeadphoneSearch.rank(manualQuery, allModels, limit = 8)
            }

            Text("Buscar mi modelo manualmente", color = PastelGreen, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = manualQuery,
                onValueChange = { manualQuery = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("p. ej. Sony WH-CH510", color = PastelGreen.copy(alpha = 0.4f)) },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = PastelGreen,
                    unfocusedTextColor = PastelGreen,
                    focusedBorderColor = PastelGreen,
                    unfocusedBorderColor = DimGreen,
                    cursorColor = PastelGreen
                )
            )

            if (modelsLoading) {
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(color = PastelGreen, modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("Cargando lista de auriculares…", color = PastelGreen.copy(alpha = 0.6f), fontSize = 12.sp)
                }
            } else if (modelsError != null && allModels.isEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "No se pudo cargar la lista completa, pero igual puedes buscar en el servidor.",
                    color = WarnRed,
                    fontSize = 12.sp
                )
            }

            // ── Sugerencias filtradas en vivo, mejores coincidencias primero ──
            if (manualQuery.isNotBlank() && suggestions.isNotEmpty()) {
                Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    suggestions.forEachIndexed { index, name ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { manualQuery = name; vm.lookupEq(name) }
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(name, color = PastelGreen, fontSize = 14.sp)
                        }
                        if (index != suggestions.lastIndex) {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .height(1.dp)
                                    .background(DimGreen.copy(alpha = 0.25f))
                            )
                        }
                    }
                }
            } else if (manualQuery.isNotBlank() && !modelsLoading && allModels.isNotEmpty()) {
                Text(
                    "No encontramos auriculares que coincidan en la lista.",
                    color = PastelGreen.copy(alpha = 0.5f),
                    fontSize = 12.sp,
                    modifier = Modifier.padding(top = 10.dp)
                )
            }

            Spacer(Modifier.height(10.dp))
            TextButton(
                onClick = { vm.lookupEq(manualQuery) },
                enabled = manualQuery.isNotBlank() && eqState !is EqSelectionState.Loading
            ) {
                Text(
                    "Buscar igual en el servidor",
                    color = PastelGreen.copy(alpha = if (manualQuery.isNotBlank()) 0.8f else 0.3f),
                    fontSize = 13.sp
                )
            }

            Spacer(Modifier.height(6.dp))
        }

        // ── Estado de la búsqueda ────────────────────────────────────────────
        when (val state = eqState) {
            is EqSelectionState.Loading -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(color = PastelGreen, modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Text("Buscando modelo…", color = PastelGreen.copy(alpha = 0.8f), fontSize = 13.sp)
                }
            }
            is EqSelectionState.NotFound -> {
                Text(
                    "No encontramos \"${state.query}\". Revisa cómo lo escribiste o elige " +
                        "un preajuste básico abajo.",
                    color = WarnRed,
                    fontSize = 13.sp
                )
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = { vm.retryLastEqLookup() }) {
                    Text("Reintentar", color = PastelGreen, fontSize = 13.sp)
                }
            }
            is EqSelectionState.Error -> {
                Text(
                    state.message,
                    color = WarnRed,
                    fontSize = 13.sp
                )
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = { vm.retryLastEqLookup() }) {
                    Text("Reintentar", color = PastelGreen, fontSize = 13.sp)
                }
            }
            is EqSelectionState.Applied -> {
                Card(
                    colors = CardDefaults.cardColors(containerColor = TestSurface),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, DimGreen),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(14.dp)) {
                        Text(
                            "Auriculares ecualizados ✓",
                            color = PastelGreen,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            state.profile.label,
                            color = PastelGreen.copy(alpha = 0.7f),
                            fontSize = 13.sp
                        )
                    }
                }
            }
            EqSelectionState.Idle -> Unit
        }

        Spacer(Modifier.height(24.dp))
        Text(
            "¿No encuentras tu modelo o no sabes cuál es?",
            color = PastelGreen,
            fontWeight = FontWeight.SemiBold,
            fontSize = 15.sp
        )
        Text(
            "Elige uno de estos preajustes básicos según la forma de tu auricular.",
            color = PastelGreen.copy(alpha = 0.6f),
            fontSize = 13.sp
        )
        Spacer(Modifier.height(12.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            PresetCard(
                icon = Icons.Default.Earbuds,
                label = "In-ear",
                selected = (eqState as? EqSelectionState.Applied)?.let {
                    it.isPreset && it.profile.label.contains("in-ear", ignoreCase = true)
                } ?: false,
                modifier = Modifier.weight(1f),
                onClick = { vm.applyPreset(HeadphonePreset.IN_EAR) }
            )
            PresetCard(
                icon = Icons.Default.Headphones,
                label = "On-ear",
                selected = (eqState as? EqSelectionState.Applied)?.let {
                    it.isPreset && it.profile.label.contains("on-ear", ignoreCase = true)
                } ?: false,
                modifier = Modifier.weight(1f),
                onClick = { vm.applyPreset(HeadphonePreset.ON_EAR) }
            )
            PresetCard(
                icon = Icons.Default.Headset,
                label = "Over-ear",
                selected = (eqState as? EqSelectionState.Applied)?.let {
                    it.isPreset && it.profile.label.contains("over-ear", ignoreCase = true)
                } ?: false,
                modifier = Modifier.weight(1f),
                onClick = { vm.applyPreset(HeadphonePreset.OVER_EAR) }
            )
        }

        Spacer(Modifier.height(28.dp))

        Button(
            onClick = { vm.proceedFromEqCalibration() },
            enabled = eqState is EqSelectionState.Applied,
            modifier = Modifier.fillMaxWidth().height(52.dp),
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = ButtonGreen,
                disabledContainerColor = ButtonGreen.copy(alpha = 0.3f)
            )
        ) {
            Text("Continuar", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
        }

        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun PresetCard(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Card(
        onClick = onClick,
        colors = CardDefaults.cardColors(containerColor = if (selected) DimGreen.copy(alpha = 0.35f) else TestSurface),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, if (selected) PastelGreen else DimGreen),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(icon, contentDescription = label, tint = PastelGreen, modifier = Modifier.size(28.dp))
            Spacer(Modifier.height(6.dp))
            Text(label, color = PastelGreen, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────
//  Paso 2a — Advertencia de riesgo
// ─────────────────────────────────────────────────────────────────────────

@Composable
private fun RiskWarningStep(vm: AudiometryTestViewModel) {
    val acknowledged by vm.riskAcknowledged.collectAsState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp)
    ) {
        Icon(
            Icons.Default.Warning,
            contentDescription = null,
            tint = WarnRed,
            modifier = Modifier.size(56.dp).align(Alignment.CenterHorizontally)
        )
        Spacer(Modifier.height(16.dp))
        Text(
            "Antes de continuar",
            color = PastelGreen,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(16.dp))
        Text(
            "Esta prueba reproduce sonidos que aumentan de volumen de forma " +
                "progresiva para encontrar el nivel más bajo que puedes escuchar " +
                "en cada frecuencia.",
            color = PastelGreen.copy(alpha = 0.9f),
            fontSize = 15.sp
        )
        Spacer(Modifier.height(12.dp))
        Text(
            "Ten cuidado: si continúas de forma descuidada, algunos de los " +
                "sonidos más intensos podrían dañar tu audición. No subas el " +
                "volumen del dispositivo por encima de un nivel cómodo, quítate " +
                "los auriculares si sientes molestia o dolor, y detén la prueba " +
                "en cualquier momento si lo necesitas.",
            color = WarnRed,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(Modifier.height(24.dp))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Checkbox(
                checked = acknowledged,
                onCheckedChange = { vm.setRiskAcknowledged(it) },
                colors = CheckboxDefaults.colors(
                    checkedColor = PastelGreen,
                    uncheckedColor = PastelGreen.copy(alpha = 0.6f),
                    checkmarkColor = TestBg
                )
            )
            Spacer(Modifier.width(8.dp))
            Text(
                "Entiendo los riesgos y quiero continuar con precaución",
                color = PastelGreen,
                fontSize = 14.sp
            )
        }

        Spacer(Modifier.height(24.dp))

        Button(
            onClick = { vm.proceedFromRiskWarning() },
            enabled = acknowledged,
            modifier = Modifier.fillMaxWidth().height(52.dp),
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = ButtonGreen,
                disabledContainerColor = ButtonGreen.copy(alpha = 0.3f)
            )
        ) {
            Text("Siguiente", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────
//  Paso 2b — Explicación del proceso
// ─────────────────────────────────────────────────────────────────────────

@Composable
private fun InstructionsStep(vm: AudiometryTestViewModel) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp)
    ) {
        Text(
            "Cómo funciona el test",
            color = PastelGreen,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(Modifier.height(16.dp))

        val steps = listOf(
            "Escucharás un sonido breve (3 segundos) en una frecuencia determinada.",
            "Al terminar, indica si lo escuchaste, si no lo escuchaste, o si quieres " +
                "volver a reproducirlo.",
            "Si no lo escuchaste, el mismo sonido se repetirá un poco más fuerte.",
            "Si lo escuchaste, pasaremos a la siguiente frecuencia, empezando " +
                "otra vez con un volumen bajo.",
            "El test evalúa 6 frecuencias en total: 250, 500, 1000, 2000, 4000 y 8000 Hz."
        )

        steps.forEachIndexed { i, text ->
            Row(modifier = Modifier.padding(vertical = 8.dp)) {
                Text(
                    "${i + 1}.",
                    color = PastelGreen,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.width(28.dp)
                )
                Text(text, color = PastelGreen.copy(alpha = 0.9f), fontSize = 15.sp)
            }
        }

        Spacer(Modifier.height(12.dp))
        Text(
            "Responde con calma: no hay una respuesta \"correcta\", solo indica lo " +
                "que realmente percibes.",
            color = PastelGreen.copy(alpha = 0.6f),
            fontSize = 13.sp,
            fontStyle = FontStyle.Italic
        )

        Spacer(Modifier.height(28.dp))

        Button(
            onClick = { vm.startTesting() },
            modifier = Modifier.fillMaxWidth().height(52.dp),
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(containerColor = ButtonGreen)
        ) {
            Text("Comenzar test", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────
//  Paso 2c — Prueba por frecuencia/nivel
// ─────────────────────────────────────────────────────────────────────────

@Composable
private fun TestingStep(vm: AudiometryTestViewModel) {
    val freqIndex by vm.currentFreqIndex.collectAsState()
    val levelIndex by vm.currentLevelIndex.collectAsState()
    val isPlaying by vm.isPlaying.collectAsState()
    val canRespond by vm.canRespond.collectAsState()
    val canGoBack = freqIndex > 0 || levelIndex > 0

    // Reproduce automáticamente al entrar a la pantalla y cada vez que cambia
    // la frecuencia (el cambio de nivel se dispara desde el propio ViewModel).
    LaunchedEffect(Unit) { vm.playCurrentTone() }

    val freq = vm.frequencies.getOrElse(freqIndex) { vm.frequencies.last() }
    val currentDb = AudiometryTestViewModel.LEVELS_DB.getOrElse(levelIndex) {
        AudiometryTestViewModel.LEVELS_DB.last()
    }
    val progress = (freqIndex + 1f) / vm.frequencies.size

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        LinearProgressIndicator(
            progress = progress,
            modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
            color = PastelGreen,
            trackColor = DimGreen.copy(alpha = 0.25f)
        )
        Spacer(Modifier.height(6.dp))
        Text(
            "Frecuencia ${freqIndex + 1} de ${vm.frequencies.size}",
            color = PastelGreen.copy(alpha = 0.6f),
            fontSize = 12.sp
        )

        Spacer(Modifier.height(40.dp))

        Text(
            FrequencyPredictor.freqLabel(freq),
            color = PastelGreen,
            fontSize = 40.sp,
            fontWeight = FontWeight.ExtraBold
        )
        Text(
            "$currentDb dB",
            color = PastelGreen.copy(alpha = 0.7f),
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold
        )

        Spacer(Modifier.height(24.dp))

        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(120.dp)
                .background(TestSurface, shape = androidx.compose.foundation.shape.CircleShape)
                .border(
                    width = 2.dp,
                    color = if (isPlaying) PastelGreen else DimGreen,
                    shape = androidx.compose.foundation.shape.CircleShape
                )
        ) {
            Icon(
                Icons.Default.VolumeUp,
                contentDescription = null,
                tint = if (isPlaying) PastelGreen else DimGreen,
                modifier = Modifier.size(48.dp)
            )
        }

        Spacer(Modifier.height(16.dp))
        Text(
            if (isPlaying) "Reproduciendo sonido…" else "¿Escuchaste el sonido?",
            color = PastelGreen.copy(alpha = 0.85f),
            fontSize = 15.sp
        )

        Spacer(Modifier.weight(1f))

        Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = { vm.onNotHeard() },
                    enabled = canRespond,
                    modifier = Modifier.weight(1f).height(52.dp),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, PastelGreen.copy(alpha = if (canRespond) 1f else 0.3f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = PastelGreen)
                ) {
                    Text("No lo escuché", fontSize = 14.sp, textAlign = TextAlign.Center)
                }
                Button(
                    onClick = { vm.onHeard() },
                    enabled = canRespond,
                    modifier = Modifier.weight(1f).height(52.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ButtonGreen,
                        disabledContainerColor = ButtonGreen.copy(alpha = 0.3f)
                    )
                ) {
                    Text("Sí, lo escuché", color = Color.White, fontSize = 14.sp, textAlign = TextAlign.Center)
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
                TextButton(
                    onClick = { vm.onReplay() },
                    enabled = canRespond,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        "Reproducir de nuevo",
                        color = PastelGreen.copy(alpha = if (canRespond) 0.8f else 0.3f),
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center
                    )
                }
                TextButton(
                    onClick = { vm.goBack() },
                    enabled = canRespond && canGoBack,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        "Volver atrás y repetir",
                        color = PastelGreen.copy(alpha = if (canRespond && canGoBack) 0.8f else 0.3f),
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────
//  Paso 3 — Resultados
// ─────────────────────────────────────────────────────────────────────────

@Composable
private fun ResultsStep(
    vm: AudiometryTestViewModel,
    onSaveResults: (Map<Int, Int>, Set<Int>) -> Unit,
    onExit: () -> Unit
) {
    val thresholds by vm.thresholds.collectAsState()
    val noResponse by vm.noResponseFreqs.collectAsState()
    var saved by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp)
    ) {
        Text(
            "Resultado del test",
            color = PastelGreen,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(Modifier.height(4.dp))
        Text(
            "Así quedó tu audiograma. Puedes guardarlo o descartarlo y repetir el test.",
            color = PastelGreen.copy(alpha = 0.7f),
            fontSize = 13.sp
        )
        Spacer(Modifier.height(16.dp))

        DarkAudiogramChart(thresholds = thresholds, frequencies = vm.frequencies, noResponse = noResponse)

        Spacer(Modifier.height(16.dp))

        vm.frequencies.forEach { freq ->
            val db = thresholds[freq]
            val label = when {
                db == null -> "—"
                freq in noResponse -> "≥ 80 dB (sin respuesta)"
                else -> "$db dB"
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(FrequencyPredictor.freqLabel(freq), color = PastelGreen.copy(alpha = 0.8f), fontSize = 14.sp)
                Text(label, color = PastelGreen, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            }
        }

        Spacer(Modifier.height(24.dp))

        if (saved) {
            Text(
                "Resultados guardados. Ya puedes ajustarlos manualmente si lo necesitas.",
                color = PastelGreen,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(bottom = 12.dp)
            )
        }

        Button(
            onClick = {
                onSaveResults(thresholds, noResponse)
                saved = true
            },
            enabled = !saved,
            modifier = Modifier.fillMaxWidth().height(52.dp),
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = ButtonGreen,
                disabledContainerColor = ButtonGreen.copy(alpha = 0.3f)
            )
        ) {
            Text(
                if (saved) "Guardado" else "Guardar resultados",
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp
            )
        }

        Spacer(Modifier.height(10.dp))

        OutlinedButton(
            onClick = { vm.restart() },
            modifier = Modifier.fillMaxWidth().height(48.dp),
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, PastelGreen.copy(alpha = 0.6f)),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = PastelGreen)
        ) {
            Text("Repetir test", fontSize = 14.sp)
        }

        Spacer(Modifier.height(8.dp))

        TextButton(onClick = onExit, modifier = Modifier.fillMaxWidth()) {
            Text("Salir sin guardar", color = PastelGreen.copy(alpha = 0.6f), fontSize = 13.sp)
        }

        Spacer(Modifier.height(16.dp))
    }
}

// ─────────────────────────────────────────────────────────────────────────
//  Gráfico de audiograma estilo "ficha clínica", fondo oscuro
// ─────────────────────────────────────────────────────────────────────────

@Composable
private fun DarkAudiogramChart(
    thresholds: Map<Int, Int>,
    frequencies: List<Int>,
    noResponse: Set<Int>
) {
    // El rango arranca un poco antes de 0 dB para que el nivel de prueba más
    // bajo (-5 dB) no quede pegado a la primera línea de grilla ni se solape
    // con las etiquetas de frecuencia de arriba.
    val minDb = -10f
    val maxDb = 90f
    val textMeasurer = rememberTextMeasurer()

    val axisStyle = TextStyle(color = PastelGreen, fontSize = 11.sp)
    val watermarkStyle = TextStyle(
        color = PastelGreen.copy(alpha = 0.35f),
        fontSize = 12.sp,
        fontStyle = FontStyle.Italic
    )

    Card(
        colors = CardDefaults.cardColors(containerColor = Color.Black),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, DimGreen),
        modifier = Modifier.fillMaxWidth().height(340.dp)
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .padding(12.dp)
        ) {
            val leftMargin = 34.dp.toPx()
            val topMargin = 26.dp.toPx()
            val rightMargin = 10.dp.toPx()
            val bottomMargin = 6.dp.toPx()

            val plotWidth = (size.width - leftMargin - rightMargin).coerceAtLeast(1f)
            val plotHeight = (size.height - topMargin - bottomMargin).coerceAtLeast(1f)
            val range = maxDb - minDb
            val slotWidth = plotWidth / frequencies.size

            fun dbToY(db: Int): Float {
                val clamped = db.toFloat().coerceIn(minDb, maxDb)
                return topMargin + plotHeight * (clamped - minDb) / range
            }

            fun slotCenterX(index: Int) = leftMargin + slotWidth * (index + 0.5f)

            val gridColor = DimGreen

            // ── Líneas de grilla horizontales + etiquetas de dB (0..90) ────
            var db = 0
            while (db <= maxDb.toInt()) {
                val y = dbToY(db)
                drawLine(
                    gridColor,
                    Offset(leftMargin, y),
                    Offset(leftMargin + plotWidth, y),
                    strokeWidth = 1f
                )
                val text = db.toString()
                val measured = textMeasurer.measure(text, axisStyle)
                drawText(
                    textMeasurer, text, style = axisStyle,
                    topLeft = Offset(
                        leftMargin - measured.size.width - 6.dp.toPx(),
                        y - measured.size.height / 2f
                    )
                )
                db += 10
            }

            // ── Líneas de grilla verticales + etiquetas de frecuencia ──────
            frequencies.forEachIndexed { i, freq ->
                val x = slotCenterX(i)
                drawLine(
                    gridColor,
                    Offset(x, topMargin),
                    Offset(x, topMargin + plotHeight),
                    strokeWidth = 1f
                )
                val label = com.tinnomore.util.FrequencyPredictor.freqShortLabel(freq)
                val measured = textMeasurer.measure(label, axisStyle)
                drawText(
                    textMeasurer, label, style = axisStyle,
                    topLeft = Offset(x - measured.size.width / 2f, (topMargin - measured.size.height) / 2f)
                )
            }

            // ── Etiquetas de rango (estilo "ficha clínica") ─────────────────
            val watermarkX = leftMargin + 6.dp.toPx()
            listOf(
                "Audición normal" to 5,
                "Pérdida leve" to 28,
                "Pérdida moderada" to 50,
                "Pérdida severa" to 75
            ).forEach { (text, refDb) ->
                val measured = textMeasurer.measure(text, watermarkStyle)
                drawText(
                    textMeasurer, text, style = watermarkStyle,
                    topLeft = Offset(watermarkX, dbToY(refDb) - measured.size.height / 2f)
                )
            }

            // ── Marcadores "+" en cada umbral ────────────────────────────────
            frequencies.forEachIndexed { i, freq ->
                val value = thresholds[freq] ?: return@forEachIndexed
                val x = slotCenterX(i)
                val y = dbToY(value)
                val armLen = 8.dp.toPx()
                drawLine(
                    PastelGreen,
                    Offset(x - armLen, y),
                    Offset(x + armLen, y),
                    strokeWidth = 3f,
                    cap = StrokeCap.Round
                )
                drawLine(
                    PastelGreen,
                    Offset(x, y - armLen),
                    Offset(x, y + armLen),
                    strokeWidth = 3f,
                    cap = StrokeCap.Round
                )
                if (freq in noResponse) {
                    drawCircle(
                        WarnRed,
                        radius = armLen + 5.dp.toPx(),
                        center = Offset(x, y),
                        style = Stroke(width = 2f)
                    )
                }
            }
        }
    }
}
