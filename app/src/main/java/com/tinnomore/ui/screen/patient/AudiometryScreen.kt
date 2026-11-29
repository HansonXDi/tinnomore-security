package com.tinnomore.ui.screen.patient

import com.tinnomore.ui.components.AppTopBar


import android.Manifest
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.Print
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.HearingDisabled
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.nativeknights.rulerkit.InputType
import com.nativeknights.rulerkit.RulerConfig
import com.tinnomore.data.AudiometryPromptStore
import com.tinnomore.data.api.TinnitusApiResult
import com.tinnomore.ui.components.SyncedRulerPicker
import com.tinnomore.util.FrequencyPredictor
import com.tinnomore.viewmodel.AudiometryTestViewModel
import com.tinnomore.viewmodel.AudiometryViewModel
import com.tinnomore.viewmodel.ServerAnalysisState
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File

private val Teal700 = Color(0xFF3F7D6F)
private val Teal50: Color @Composable get() = MaterialTheme.colorScheme.secondaryContainer

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AudiometryScreen(
    patientId: Long,
    onBack: () -> Unit,
    showBackButton: Boolean = false,
    onImmersiveModeChange: (Boolean) -> Unit = {},
    vm: AudiometryViewModel = viewModel(),
    testVm: AudiometryTestViewModel = viewModel(),
    notchVm: com.tinnomore.viewmodel.NotchViewModel = viewModel()
) {
    val context          = LocalContext.current
    val scope            = rememberCoroutineScope()
    val affectedEar      by vm.affectedEar.collectAsState()
    val thresholds       by vm.thresholds.collectAsState()
    val mlFc             by vm.predictedFc.collectAsState()
    val message          by vm.message.collectAsState()
    val serverState      by vm.serverState.collectAsState()
    val imageState       by vm.imageAnalysisState.collectAsState()
    val selectedImageUri by vm.selectedImageUri.collectAsState()

    val savedEvent by vm.savedEvent.collectAsState()
    val importPreview by vm.importPreview.collectAsState()
    var compareProfile by remember { mutableStateOf<com.tinnomore.data.db.entity.AudiometryProfile?>(null) }
    var comparisonError by remember {mutableStateOf<String?>(null)}
    val sprintPrefs=com.tinnomore.sprint3.rememberSprintPreferences()
    val tutorialChanges by remember(sprintPrefs){sprintPrefs.changes}.collectAsState(0L)
    val tutorialUser=com.tinnomore.sprint3.LocalTutorialUser.current
    val tutorialFinished=remember(tutorialChanges,tutorialUser){tutorialUser==null || sprintPrefs.tutorialDone(tutorialUser,"audiometry")}
    val latest by vm.savedProfile.collectAsState()
    if(compareProfile!=null) {
        com.tinnomore.sprint3.ToneComparisonScreen(compareProfile!!,notchVm) {compareProfile=null}
        return
    }
    savedEvent?.let { saved ->
        if(sprintPrefs.askComparison(patientId)) AlertDialog(onDismissRequest={vm.consumeSavedEvent()},title={Text("¿Comparar con tu tinnitus?")},
            text={Column {Text("La audiometría se guardó. Puedes escuchar y ajustar un tono de referencia.");TextButton(onClick={sprintPrefs.disableComparison(patientId);vm.consumeSavedEvent()}){Text("No volver a preguntar")}}},
            confirmButton={TextButton(onClick={vm.consumeSavedEvent();compareProfile=saved}){Text("Sí")}},dismissButton={TextButton(onClick={vm.consumeSavedEvent()}){Text("No")}})
        else LaunchedEffect(saved.id){vm.consumeSavedEvent()}
    }
    comparisonError?.let { msg->AlertDialog(onDismissRequest={comparisonError=null},title={Text("Comparar con mi tinnitus")},text={Text(msg)},confirmButton={TextButton(onClick={comparisonError=null}){Text("Cerrar")}}) }
    // ── Tab seleccionada: 0 = manual, 1 = imagen ─────────────────────────────
    var selectedTab by remember { mutableIntStateOf(0) }
    var showCalibration by remember { mutableStateOf(false) }
    LaunchedEffect(selectedImageUri,affectedEar) {showCalibration=false}
    if(showCalibration && selectedImageUri!=null && affectedEar!=null) {
        com.tinnomore.sprint3.AudiogramCalibrationDialog(selectedImageUri!!,affectedEar!!,{showCalibration=false}) { axes->
            showCalibration=false
            vm.analyzeImageAudiogram(context,selectedImageUri!!,patientId,axes)
        }
    }
    importPreview?.let { preview -> com.tinnomore.sprint3.AudiogramPreviewDialog(preview,vm::dismissImport,{values->vm.confirmImport(values);selectedTab=0},selectedImageUri) }

    // ── Foto de cámara ────────────────────────────────────────────────────────
    // Cada toma usa un archivo NUEVO. Antes se reutilizaba siempre el mismo URI: al repetir la foto el
    // estado no cambiaba (mismo valor) y Coil mostraba la imagen en caché, así que «quedaba» la primera.
    // La ruta pendiente se guarda con rememberSaveable porque Android puede recrear la pantalla
    // mientras la cámara está abierta.
    var pendingPhotoPath by rememberSaveable { mutableStateOf<String?>(null) }
    fun newCameraUri(): Uri {
        context.cacheDir.listFiles { f -> f.name.startsWith("audiogram_photo") && f.name.endsWith(".jpg") }
            ?.forEach { if (it.path != selectedImageUri?.let { u -> photoPathOf(u, context) }) it.delete() }
        val file = File(context.cacheDir, "audiogram_photo_${System.currentTimeMillis()}.jpg").also { it.createNewFile() }
        pendingPhotoPath = file.path
        return FileProvider.getUriForFile(context, "${context.packageName}.provider", file)
    }

    // ── Launchers ─────────────────────────────────────────────────────────────
    // HU-14: imágenes en cualquier formato habitual (JPEG, PNG, WebP, HEIC…) y PDF.
    val galleryLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? -> vm.setSelectedImage(uri) }

    val cameraLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { success ->
        val file = pendingPhotoPath?.let { File(it) }
        pendingPhotoPath = null
        if (success && file != null && file.length() > 0)
            vm.setSelectedImage(FileProvider.getUriForFile(context, "${context.packageName}.provider", file))
        else file?.delete()
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> if (granted) cameraLauncher.launch(newCameraUri()) }

    // ── Carga del perfil previo (breve margen antes de decidir si es la
    //    primera vez que el paciente entra a esta pantalla) ───────────────────
    var profileLoadSettled by remember { mutableStateOf(false) }
    LaunchedEffect(patientId) {
        vm.loadLatestProfile(patientId)
        kotlinx.coroutines.delay(250)
        profileLoadSettled = true
    }

    message?.let {
        LaunchedEffect(it) {
            kotlinx.coroutines.delay(6000)
            vm.clearMessage()
        }
    }

    // ── Test de audiometría guiado (pantalla completa, tema oscuro/verde) ──
    // Es una experiencia inmersiva: le avisamos al contenedor (PatientMainScreen)
    // para que oculte su propia barra inferior mientras está activa.
    var showGuidedTest by remember { mutableStateOf(false) }
    LaunchedEffect(showGuidedTest) { onImmersiveModeChange(showGuidedTest) }
    DisposableEffect(Unit) { onDispose { onImmersiveModeChange(false) } }

    // Empezar (o volver a empezar) el test siempre debe arrancar desde cero,
    // sin arrastrar el progreso de un intento anterior que se haya abandonado
    // a mitad de camino.
    val startGuidedTest = {
        testVm.restart()
        showGuidedTest = true
    }

    // ── Sugerencia de primera vez: antes incluso de elegir un oído ──────────
    val promptStore = remember { AudiometryPromptStore(context.applicationContext) }
    var showFirstTimePrompt by remember { mutableStateOf(false) }
    LaunchedEffect(profileLoadSettled, affectedEar, tutorialFinished) {
        if (profileLoadSettled && affectedEar == null && tutorialFinished) {
            val alreadyPrompted = promptStore.hasBeenPrompted(patientId).first()
            if (!alreadyPrompted) showFirstTimePrompt = true
        }
    }

    if (showFirstTimePrompt) {
        AlertDialog(
            onDismissRequest = {
                showFirstTimePrompt = false
                scope.launch { promptStore.markPrompted(patientId) }
            },
            icon = { Icon(Icons.Default.HearingDisabled, contentDescription = null) },
            title = { Text("¿Quieres hacer un test de audiometría?") },
            text = {
                Text(
                    "Podemos guiarte paso a paso para medir tu audición en distintas " +
                        "frecuencias. Toma solo unos minutos y vas a poder ajustar los " +
                        "resultados manualmente después. ¿Quieres intentarlo ahora?"
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showFirstTimePrompt = false
                    scope.launch { promptStore.markPrompted(patientId) }
                    startGuidedTest()
                }) { Text("Sí, comenzar") }
            },
            dismissButton = {
                TextButton(onClick = {
                    showFirstTimePrompt = false
                    scope.launch { promptStore.markPrompted(patientId) }
                }) { Text("Ahora no") }
            }
        )
    }

    if (showGuidedTest) {
        AudiometryTestScreen(
            vm = testVm,
            onExit = { showGuidedTest = false },
            onSaveResults = { result, _ ->
                result.forEach { (freq, db) -> vm.setThreshold(freq, db) }
                showGuidedTest = false
            }
        )
        return
    }

    Scaffold(
        topBar = {
            AppTopBar(
                title = { Text("Audiometría") },
                navigationIcon = {
                    when {
                        affectedEar != null -> {
                            IconButton(onClick = { vm.selectEar(null) }) {
                                Icon(Icons.Default.ArrowBack, "Cambiar oído", tint = Color.White)
                            }
                        }
                        showBackButton -> {
                            IconButton(onClick = onBack) {
                                Icon(Icons.Default.ArrowBack, "Volver", tint = Color.White)
                            }
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor    = Teal700,
                    titleContentColor = Color.White
                )
            )
        }
    ) { padding ->

        if (affectedEar == null) {
            Column(Modifier.padding(padding)) {
                OutlinedButton(onClick={if(latest==null)comparisonError="Necesitas ingresar una audiometría para generar el pitido" else compareProfile=latest},modifier=Modifier.fillMaxWidth().padding(16.dp)){Text("Comparar con mi tinnitus")}
                EarSelectionScreen(modifier=Modifier.weight(1f),onSelect={vm.selectEar(it)})
            }
            return@Scaffold
        }

        val earLabel = if (affectedEar == "LEFT") "Izquierdo" else "Derecho"
        val earColor = if (affectedEar == "LEFT") Color(0xFF3E6A93) else Color(0xFFB3544C)

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            OutlinedButton(onClick={
                if(latest==null)comparisonError="Necesitas ingresar una audiometría para generar el pitido" else compareProfile=latest
            },modifier=Modifier.fillMaxWidth().padding(horizontal=16.dp)) {Text("Comparar con mi tinnitus")}
            // ── Tabs ──────────────────────────────────────────────────────────
            TabRow(
                selectedTabIndex = selectedTab,
                containerColor   = Teal50,
                contentColor     = MaterialTheme.colorScheme.onSecondaryContainer
            ) {
                Tab(
                    selected = selectedTab == 0,
                    onClick  = { selectedTab = 0 },
                    text     = { Text("Valores manuales") }
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick  = { selectedTab = 1 },
                    text     = { Text("Subir imagen") }
                )
            }

            // ── Contenido según tab ───────────────────────────────────────────
            when (selectedTab) {
                0 -> ManualTab(
                    patientId   = patientId,
                    earLabel    = earLabel,
                    earColor    = earColor,
                    vm          = vm,
                    thresholds  = thresholds,
                    serverState = serverState,
                    mlFc        = mlFc,
                    message     = message,
                    onStartGuidedTest = startGuidedTest
                )
                1 -> ImageTab(
                    patientId        = patientId,
                    selectedImageUri = selectedImageUri,
                    imageState       = imageState,
                    mlFc             = mlFc,
                    message          = message,
                    onGallery        = { galleryLauncher.launch(arrayOf("image/*", "application/pdf")) },
                    onCamera         = { cameraPermissionLauncher.launch(Manifest.permission.CAMERA) },
                    onClearImage     = { vm.setSelectedImage(null) },
                    onCalibrate      = { showCalibration=true },
                    onAnalyze        = {
                        selectedImageUri?.let { uri ->
                            vm.analyzeImageAudiogram(context, uri, patientId)
                        }
                    }
                )
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
//  Tab 0: valores manuales (igual que antes)
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun ManualTab(
    patientId:   Long,
    earLabel:    String,
    earColor:    Color,
    vm:          AudiometryViewModel,
    thresholds:  Map<Int, Int>,
    serverState: ServerAnalysisState,
    mlFc:        Int?,
    message:     String?,
    onStartGuidedTest: () -> Unit = {}
) {
    // Frecuencia cuyo bottom sheet está abierto (null = ninguno).
    var sheetFreq by remember { mutableStateOf<Int?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Text("Ingresa tus umbrales auditivos", fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Text(
            "Oído afectado: $earLabel — toca cada frecuencia para ajustarla según tu audiograma. " +
            "0 dB = audición normal; mayor valor = mayor pérdida.",
            fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp, bottom = 14.dp)
        )

        // Alternativa guiada (HU-15): si el paciente prefiere que la app le
        // vaya reproduciendo los tonos en vez de ajustar a mano, este botón
        // lo lleva al test paso a paso; al terminar, vuelve acá con los
        // umbrales ya cargados y listos para revisar/ajustar.
        OutlinedButton(
            onClick  = onStartGuidedTest,
            modifier = Modifier.fillMaxWidth().height(48.dp),
            shape    = RoundedCornerShape(12.dp)
        ) {
            Icon(Icons.Default.HearingDisabled, null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Realizar test de audiometría guiado", fontSize = 14.sp)
        }
        Spacer(Modifier.height(16.dp))

        // El gráfico queda siempre visible arriba, incluso con el bottom sheet
        // de ajuste abierto (CA1/CA2): se actualiza en vivo apenas se mueve
        // cualquier frecuencia, esté o no el popup abierto. Mientras el sheet
        // está abierto, además resalta el punto que se está ajustando.
        SingleChannelAudiogramChart(
            thresholds    = thresholds,
            frequencies   = vm.frequencies,
            color         = earColor,
            label         = "Oído $earLabel",
            highlightFreq = sheetFreq
        )

        Spacer(Modifier.height(20.dp))
        Text("Canal $earLabel", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
        Text(
            "Toca una frecuencia para ajustarla",
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 10.dp)
        )

        // Botones grandes, 3 por fila: más fáciles de tocar y de leer que una
        // lista larga de reglas apiladas, pensado para usuarios con menor
        // destreza motriz o visión reducida (p. ej. adultos mayores).
        vm.frequencies.chunked(3).forEach { rowFreqs ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                rowFreqs.forEach { freq ->
                    Box(modifier = Modifier.weight(1f)) {
                        FrequencyValueButton(
                            freq      = freq,
                            threshold = thresholds[freq] ?: 20,
                            onClick   = { sheetFreq = freq }
                        )
                    }
                }
                repeat(3 - rowFreqs.size) { Spacer(Modifier.weight(1f)) }
            }
            Spacer(Modifier.height(10.dp))
        }

        Spacer(Modifier.height(4.dp))
        Text(
            "0–25 dB = normal · 26–55 dB = pérdida leve-moderada · >55 dB = pérdida severa",
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()
        )

        Spacer(Modifier.height(20.dp))

        Button(
            onClick  = { vm.saveAndPredict(patientId) },
            modifier = Modifier.fillMaxWidth().height(56.dp),
            enabled  = serverState !is ServerAnalysisState.Loading,
            colors   = ButtonDefaults.buttonColors(containerColor = if(com.tinnomore.ui.theme.isTinDarkTheme()) MaterialTheme.colorScheme.secondaryContainer else Teal700, contentColor = Color.White)
        ) {
            if (serverState is ServerAnalysisState.Loading) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), color = Color.White, strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text("Analizando con IA…", fontSize = 16.sp)
            } else {
                Text("Guardar y analizar audiometría", fontSize = 16.sp)
            }
        }

        when (val state = serverState) {
            is ServerAnalysisState.Success -> {
                Spacer(Modifier.height(16.dp))
                ServerResultCard(result = state.result)
            }
            is ServerAnalysisState.Error -> {
                Spacer(Modifier.height(12.dp))
                ErrorCard(message = state.message)
            }
            else -> {}
        }

        mlFc?.let { fc ->
            Spacer(Modifier.height(12.dp))
            FreqResultCard(fc = fc)
        }

        message?.let { msg ->
            Spacer(Modifier.height(8.dp))
            Card(colors = CardDefaults.cardColors(containerColor = Teal700)) {
                Text(msg, color = Color.White, fontSize = 13.sp, modifier = Modifier.padding(12.dp))
            }
        }

        Spacer(Modifier.height(32.dp))
    }

    // Bottom sheet de ajuste: deja ver el gráfico de arriba (CA1) porque solo
    // cubre la mitad inferior de la pantalla, no un diálogo a pantalla completa.
    sheetFreq?.let { freq ->
        ThresholdEditorSheet(
            freq          = freq,
            threshold     = thresholds[freq] ?: 20,
            allThresholds = thresholds,
            frequencies   = vm.frequencies,
            earColor      = earColor,
            onValueChange = { vm.setThreshold(freq, it) },
            onDismiss     = { sheetFreq = null }
        )
    }
}

// ─────────────────────────────────────────────────────────────────────────────
//  FrequencyValueButton — botón grande por frecuencia (reemplaza la regla
//  siempre visible). Toque grande, texto grande, color según severidad.
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun FrequencyValueButton(freq: Int, threshold: Int, onClick: () -> Unit) {
    val severityColor = when {
        threshold < 25 -> Color(0xFF3F7D6F)
        threshold < 55 -> Color(0xFFB86E2C)
        else           -> Color(0xFFB3544C)
    }
    Surface(
        onClick  = onClick,
        modifier = Modifier.fillMaxWidth().height(80.dp),
        shape    = RoundedCornerShape(14.dp),
        color    = Teal50,
        border   = BorderStroke(1.dp, Teal700.copy(alpha = 0.25f))
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                FrequencyPredictor.freqLabel(freq),
                fontSize = 16.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.secondary,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "$threshold dB HL",
                fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = severityColor,
                textAlign = TextAlign.Center
            )
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
//  ThresholdEditorSheet — popup (bottom sheet) para ajustar una frecuencia:
//  campo numérico editable + regla ampliada (CA1). El gráfico queda visible
//  arriba porque el sheet no ocupa toda la pantalla.
// ─────────────────────────────────────────────────────────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ThresholdEditorSheet(
    freq: Int,
    threshold: Int,
    allThresholds: Map<Int, Int>,
    frequencies: List<Int>,
    earColor: Color,
    onValueChange: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    // Texto del campo, sincronizado con "threshold" salvo mientras el usuario
    // está tipeando algo que todavía no coincide con el valor externo (mismo
    // patrón anti-eco que usa SyncedRulerPicker): evita que se le borre lo
    // que está escribiendo, pero sí refleja cambios que vengan de la regla.
    var text by remember(freq) { mutableStateOf(threshold.toString()) }
    LaunchedEffect(threshold) {
        if (text.toIntOrNull() != threshold) text = threshold.toString()
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState       = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp)
        ) {
            Text(
                "Ajustar ${FrequencyPredictor.freqLabel(freq)}",
                fontSize = 20.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.secondary
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "Mirá el gráfico mientras deslizás — el punto resaltado es esta frecuencia.",
                fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(Modifier.height(14.dp))

            // Mini-gráfico en vivo: mismo componente que el de arriba de la
            // pantalla, pero más chico y con el punto de "freq" resaltado.
            // Así no hace falta mirar hacia otro lado mientras se arrastra la
            // regla — se ve el efecto al instante, ahí mismo en el popup.
            SingleChannelAudiogramChart(
                thresholds    = allThresholds,
                frequencies   = frequencies,
                color         = earColor,
                label         = "",
                highlightFreq = freq,
                chartHeight   = 150.dp,
                showLegend    = false
            )

            Spacer(Modifier.height(18.dp))

            OutlinedTextField(
                value = text,
                onValueChange = { input ->
                    // Solo dígitos, con un "-" opcional al inicio (rango -10..120).
                    if (input.isEmpty() || input.matches(Regex("^-?\\d{0,3}$"))) {
                        text = input
                        input.toIntOrNull()?.let { parsed ->
                            onValueChange(parsed.coerceIn(-10, 120))
                        }
                    }
                },
                label          = { Text("Valor en dB HL") },
                textStyle      = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.Bold),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine     = true,
                colors         = OutlinedTextFieldDefaults.colors(focusedBorderColor = earColor),
                modifier       = Modifier.fillMaxWidth()
            )

            Spacer(Modifier.height(24.dp))

            // Regla ampliada: marcas más separadas, números más grandes e
            // indicador más grande — más fácil de leer y de arrastrar con
            // precisión que la versión compacta de antes.
            SyncedRulerPicker(
                value         = threshold.toFloat(),
                onValueChange = { onValueChange(it.roundToInt()) },
                config        = RulerConfig(
                    inputType = InputType.Custom(
                        min            = -10f,
                        max            = 120f,
                        step           = 1f,
                        unitLabel      = "dB HL",
                        majorEvery     = 10,
                        mediumEvery    = 5,
                        valueFormatter = { it.roundToInt().toString() }
                    ),
                    indicatorColor    = earColor.toArgb(),
                    showValueLabel    = false, // el campo de texto de arriba ya muestra el valor exacto
                    tickSpacingDp     = 18f,   // marcas más separadas → más fácil de agarrar
                    labelTextSizeSp   = 15f,   // números de las marcas más grandes
                    indicatorSizeDp   = 30f,   // indicador más grande, más fácil de ver
                    majorLineHeightDp = 64f,
                    mediumLineHeightDp = 42f,
                    minorLineHeightDp = 24f
                ),
                modifier = Modifier.fillMaxWidth().height(190.dp)
            )

            Spacer(Modifier.height(24.dp))

            Button(
                onClick  = onDismiss,
                modifier = Modifier.fillMaxWidth().height(56.dp),
                colors   = ButtonDefaults.buttonColors(containerColor = if(com.tinnomore.ui.theme.isTinDarkTheme()) MaterialTheme.colorScheme.secondaryContainer else Teal700, contentColor = Color.White)
            ) {
                Text("Listo", fontSize = 17.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
//  Tab 1: análisis por imagen
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun ImageTab(
    patientId:        Long,
    selectedImageUri: Uri?,
    imageState:       ServerAnalysisState,
    mlFc:             Int?,
    message:          String?,
    onGallery:        () -> Unit,
    onCamera:         () -> Unit,
    onClearImage:     () -> Unit,
    onCalibrate:      () -> Unit,
    onAnalyze:        () -> Unit
) {
    val context = LocalContext.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 16.dp)
    ) {
        Text(
            "Analizar imagen de audiograma",
            fontSize = 18.sp, fontWeight = FontWeight.Bold
        )
        Text(
            "Sube una fotografía, captura o PDF de tu audiograma clínico (JPEG, PNG, WebP, HEIC u otros). " +
            "La app lee la curva del oído elegido en el teléfono. Podrás revisar y corregir los valores antes de guardarlos.",
            fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp, bottom = 16.dp)
        )

        // ── Área de imagen ────────────────────────────────────────────────────
        if (selectedImageUri == null) {
            // Botones para seleccionar imagen
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedButton(
                    onClick  = onGallery,
                    modifier = Modifier.weight(1f).height(88.dp),
                    shape    = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Default.Image, null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(28.dp))
                        Spacer(Modifier.height(4.dp))
                        // HU-14 CA1: texto literal del criterio.
                        Text("Subir imagen de audiometría", fontSize = 13.sp, lineHeight = 15.sp, color = MaterialTheme.colorScheme.secondary,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center, maxLines = 2)
                    }
                }
                OutlinedButton(
                    onClick  = onCamera,
                    modifier = Modifier.weight(1f).height(88.dp),
                    shape    = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Default.CameraAlt, null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(28.dp))
                        Spacer(Modifier.height(4.dp))
                        Text("Tomar foto", fontSize = 13.sp, color = MaterialTheme.colorScheme.secondary, maxLines = 1)
                    }
                }
            }
        } else {
            // Preview de imagen seleccionada
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(220.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .border(1.dp, Color.LightGray, RoundedCornerShape(12.dp))
            ) {
                val isPdf = remember(selectedImageUri) {
                    runCatching { context.contentResolver.getType(selectedImageUri) }.getOrNull() == "application/pdf"
                }
                if (isPdf) {
                    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Default.Image, null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(40.dp))
                        Text("PDF seleccionado", fontWeight = FontWeight.Bold)
                        Text("Se buscará el audiograma en sus primeras páginas.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else AsyncImage(
                    model             = selectedImageUri,
                    contentDescription = "Audiograma seleccionado",
                    contentScale      = ContentScale.Fit,
                    modifier          = Modifier.fillMaxSize()
                )
                // Botón para quitar la imagen
                IconButton(
                    onClick  = onClearImage,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp)
                        .background(Color.Black.copy(alpha = 0.5f), RoundedCornerShape(50))
                        .size(32.dp)
                ) {
                    Icon(Icons.Default.Close, "Quitar imagen", tint = Color.White, modifier = Modifier.size(18.dp))
                }
            }

            Spacer(Modifier.height(8.dp))

            // Acciones: cambiar imagen (galería o cámara) y leer. Etiquetas cortas en una sola línea.
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick  = onGallery,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                ) {
                    Icon(Icons.Default.Image, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Otra imagen", fontSize = 13.sp, maxLines = 1, softWrap = false)
                }
                OutlinedButton(
                    onClick  = onCamera,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                ) {
                    Icon(Icons.Default.CameraAlt, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Otra foto", fontSize = 13.sp, maxLines = 1, softWrap = false)
                }
            }
            Spacer(Modifier.height(10.dp))
            Button(
                onClick  = onAnalyze,
                modifier = Modifier.fillMaxWidth().height(52.dp),
                enabled  = imageState !is ServerAnalysisState.Loading,
                colors   = ButtonDefaults.buttonColors(containerColor = if(com.tinnomore.ui.theme.isTinDarkTheme()) MaterialTheme.colorScheme.secondaryContainer else Teal700, contentColor = Color.White)
            ) {
                if (imageState is ServerAnalysisState.Loading) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("Leyendo audiograma…", fontSize = 15.sp, maxLines = 1)
                } else {
                    Text("Leer audiograma", fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                }
            }
        }

        if(selectedImageUri!=null) {
            Spacer(Modifier.height(8.dp))
            TextButton(onClick=onCalibrate,enabled=imageState !is ServerAnalysisState.Loading,modifier=Modifier.fillMaxWidth()) {Text("¿No lo lee? Marcar el gráfico a mano")}
        }

        // ── Resultados de imagen ──────────────────────────────────────────────
        Spacer(Modifier.height(16.dp))

        when (val state = imageState) {
            is ServerAnalysisState.Success -> {
                ServerResultCard(result = state.result, title = "Resultado — análisis de imagen")
            }
            is ServerAnalysisState.Error -> {
                ErrorCard(message = state.message)
            }
            is ServerAnalysisState.Loading -> {
                Card(
                    colors = CardDefaults.cardColors(containerColor = Teal50),
                    shape  = RoundedCornerShape(12.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), color = MaterialTheme.colorScheme.secondary, strokeWidth = 2.dp)
                        Spacer(Modifier.width(12.dp))
                        Text("Buscando ejes y puntos de la curva…", fontSize = 13.sp, color = MaterialTheme.colorScheme.secondary)
                    }
                }
            }
            else -> {
                // Idle: mostrar ayuda
                if (selectedImageUri == null) {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        shape  = RoundedCornerShape(12.dp)
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text("¿Qué imagen subir?", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            Spacer(Modifier.height(6.dp))
                            listOf(
                                Icons.Outlined.Description to "Audiograma clínico impreso (foto)",
                                Icons.Outlined.PhoneAndroid to "Captura de pantalla de tu app de audiometría",
                                Icons.Outlined.Print to "Escaneo del informe audiológico"
                            ).forEach { (icon, hint) ->
                                Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(hint, fontSize = 13.sp)
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                            Text(
                                "Incluye la cuadrícula, los números de los ejes y la curva roja o azul. Usa una imagen de frente y bien iluminada.",
                                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        message?.let { msg ->
            Spacer(Modifier.height(8.dp))
            Card(colors = CardDefaults.cardColors(containerColor = Teal700)) {
                Text(msg, color = Color.White, fontSize = 13.sp, modifier = Modifier.padding(12.dp))
            }
        }

        Spacer(Modifier.height(32.dp))
    }
}

// ─────────────────────────────────────────────────────────────────────────────
//  Componentes compartidos
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun ErrorCard(message: String) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        shape  = RoundedCornerShape(12.dp)
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Default.Warning, null, tint = Color(0xFFB3544C), modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text("Análisis ML no disponible: $message", fontSize = 13.sp, color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
private fun FreqResultCard(fc: Int) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Default.CheckCircle, null, tint = Color(0xFFFFB300), modifier = Modifier.size(32.dp))
            Spacer(Modifier.width(12.dp))
            Column {
                Text("Frecuencia recomendada (ML)", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface, fontSize = 13.sp)
                Text(FrequencyPredictor.freqLabel(fc), fontSize = 28.sp, fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.onSurface)
                Text("La terapia sonora se configurará con esta frecuencia.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
//  EarSelectionScreen
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun EarSelectionScreen(modifier: Modifier = Modifier, onSelect: (String) -> Unit) {
    Column(
        modifier = modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(Icons.Default.HearingDisabled, null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(64.dp))
        Spacer(Modifier.height(20.dp))
        Text("¿En qué oído percibes el tinnitus?", fontSize = 20.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        Text(
            "Registraremos los umbrales auditivos del oído afectado para configurar tu terapia.",
            fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 8.dp, bottom = 32.dp)
        )

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            EarButton("Oído\nIzquierdo", Color(0xFF3E6A93), Color(0xFFE4EDF5), Modifier.weight(1f)) { onSelect("LEFT") }
            EarButton("Oído\nDerecho",   Color(0xFFB3544C), Color(0xFFF6E6E4), Modifier.weight(1f)) { onSelect("RIGHT") }
        }

        Spacer(Modifier.height(20.dp))
        Text(
            "Si ambos oídos están afectados, comienza con el que presente mayor molestia.",
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun EarButton(label: String, color: Color, bgColor: Color, modifier: Modifier, onClick: () -> Unit) {
    Button(
        onClick  = onClick,
        modifier = modifier.height(120.dp),
        shape    = RoundedCornerShape(16.dp),
        colors   = ButtonDefaults.buttonColors(containerColor = bgColor)
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(label, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = color, textAlign = TextAlign.Center)
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
//  Audiograma single-channel
// ─────────────────────────────────────────────────────────────────────────────

@Composable
fun SingleChannelAudiogramChart(
    thresholds: Map<Int, Int>,
    frequencies: List<Int>,
    color: Color,
    label: String,
    highlightFreq: Int? = null,
    chartHeight: Dp = 210.dp,
    showLegend: Boolean = true
) {
    val textMeasurer   = rememberTextMeasurer()
    val axisLabelStyle = TextStyle(fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    val highlightColor = Color(0xFFB86E2C)

    Column {
        Card(modifier = Modifier.fillMaxWidth().height(chartHeight), elevation = CardDefaults.cardElevation(2.dp)) {
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = 4.dp, top = 12.dp, end = 12.dp, bottom = 12.dp)
            ) {
                // Antes el eje Y no tenía ningún número — solo líneas de
                // grilla sin escala. Reservamos este ancho a la izquierda
                // para dibujar los valores de dB junto a cada línea.
                val yAxisWidth = 30.dp.toPx()
                val w = size.width - yAxisWidth
                val h = size.height
                val minDb = -10f; val maxDb = 120f; val range = maxDb - minDb
                val xStep = if (frequencies.size > 1) w / (frequencies.size - 1) else w

                fun dbToY(db: Int) = h * (db - minDb) / range

                // El rango vertical arranca en -10 dB (igual que un audiograma
                // clínico real) para dejar aire por encima de 0 dB, pero -10
                // NO se etiqueta: al estar a sólo 10 dB de la línea de 0 (la
                // mitad que el resto de las líneas, cada 20 dB), sus textos
                // quedaban pegados y se superponían. Sólo dibujamos/etiquetamos
                // líneas espaciadas parejo cada 20 dB.
                val dbLines = listOf(0, 20, 40, 60, 80, 100, 120)
                dbLines.forEach { db ->
                    val y = dbToY(db)
                    drawLine(Color.LightGray, Offset(yAxisWidth, y), Offset(yAxisWidth + w, y), strokeWidth = 1f)
                    val result = textMeasurer.measure(text = "$db", style = axisLabelStyle)
                    drawText(
                        textLayoutResult = result,
                        topLeft = Offset(0f, (y - result.size.height / 2f).coerceIn(0f, h - result.size.height))
                    )
                }

                // Guía vertical punteada en la frecuencia que se está ajustando
                // (p. ej. desde el ruler del popup), para ubicarla de un vistazo.
                val highlightIdx = highlightFreq?.let { frequencies.indexOf(it) }?.takeIf { it >= 0 }
                if (highlightIdx != null) {
                    val hx = yAxisWidth + highlightIdx * xStep
                    drawLine(
                        color = highlightColor.copy(alpha = 0.45f),
                        start = Offset(hx, 0f), end = Offset(hx, h),
                        strokeWidth = 2f,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))
                    )
                }

                val path = Path()
                frequencies.forEachIndexed { i, freq ->
                    val x = yAxisWidth + i * xStep; val y = dbToY(thresholds[freq] ?: 20)
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                drawPath(path, color, style = Stroke(width = 3f))

                frequencies.forEachIndexed { i, freq ->
                    val x = yAxisWidth + i * xStep; val y = dbToY(thresholds[freq] ?: 20)
                    val isHighlighted = i == highlightIdx
                    val pointColor = if (isHighlighted) highlightColor else color
                    val radius = if (isHighlighted) 10f else 7f
                    drawCircle(pointColor, radius, Offset(x, y))
                    drawCircle(Color.White, if (isHighlighted) 4.5f else 3f, Offset(x, y))
                }
            }
        }

        // Padding start = padding del Canvas (4dp) + ancho reservado para el
        // eje Y (30dp), para que cada frecuencia quede alineada justo debajo
        // de su punto en el gráfico.
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 34.dp, end = 12.dp, top = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            frequencies.forEach { f ->
                val isHighlighted = f == highlightFreq
                Text(
                    com.tinnomore.util.FrequencyPredictor.freqShortLabel(f),
                    fontSize   = 12.sp,
                    color      = if (isHighlighted) highlightColor else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = if (isHighlighted) FontWeight.Bold else FontWeight.Normal
                )
            }
        }
        if (showLegend) {
            Row(modifier = Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                Surface(color = color, shape = MaterialTheme.shapes.extraSmall, modifier = Modifier.size(12.dp)) {}
                Spacer(Modifier.width(4.dp))
                Text("$label  ·  vertical: dB HL  ·  horizontal: Hz", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
//  ServerResultCard
// ─────────────────────────────────────────────────────────────────────────────

@Composable
fun ServerResultCard(result: TinnitusApiResult, title: String? = null) {
    val hasTinnitus = result.tinnitus
    val headerColor = if (hasTinnitus) Color(0xFFB3544C) else Color(0xFF3F7D6F)
    val bgColor     = if (hasTinnitus) Color(0xFFF6E6E4) else Color(0xFFE6F0EC)
    val headerText  = title ?: (if (hasTinnitus) "Patrón de tinnitus detectado (ML)" else "Sin patrón de tinnitus (ML)")

    Card(colors = CardDefaults.cardColors(containerColor = bgColor), shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text(headerText, color = headerColor, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            Text(
                "Score: ${(result.tinnitus_score * 100).toInt()}%  •  Confianza: ${result.confidence}",
                color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp,
                modifier = Modifier.padding(top = 2.dp, bottom = 10.dp)
            )

            if (hasTinnitus) {
                HorizontalDivider(color = headerColor.copy(alpha = 0.2f))
                Spacer(Modifier.height(10.dp))

                result.central_freq_hz?.let { freq ->
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Frecuencia central ML", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
                        Text(if (freq >= 1000) "${freq / 1000}k Hz" else "$freq Hz", color = headerColor, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                }
                result.freq_band?.let { band ->
                    Row(modifier = Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Banda", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
                        Text(when (band) { "low" -> "Baja (≤1kHz)"; "medium" -> "Media (2-3kHz)"; "high" -> "Alta (4-8kHz)"; else -> band }, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    }
                }
                Row(modifier = Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Notch depth", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
                    Text("${result.notch_depth_db} dB", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                }

                result.freq_band_proba?.let { proba ->
                    Spacer(Modifier.height(10.dp))
                    Text("Probabilidad por banda", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                    Spacer(Modifier.height(4.dp))
                    proba.entries.sortedByDescending { it.value }.forEach { (band, prob) ->
                        val lbl = when (band) { "low" -> "Baja (≤1kHz)"; "medium" -> "Media (2-3kHz)"; "high" -> "Alta (4-8kHz)"; else -> band }
                        Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(lbl, fontSize = 12.sp, modifier = Modifier.width(100.dp))
                            Box(Modifier.weight(1f).height(8.dp).clip(RoundedCornerShape(4.dp)).background(Color.LightGray.copy(alpha = 0.4f))) {
                                Box(Modifier.fillMaxWidth(prob).fillMaxHeight().background(headerColor.copy(alpha = 0.7f)))
                            }
                            Text("${(prob * 100).toInt()}%", fontSize = 12.sp, modifier = Modifier.width(36.dp), textAlign = TextAlign.End)
                        }
                    }
                }
            }

            if (result.recommendations.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                HorizontalDivider(color = headerColor.copy(alpha = 0.2f))
                Spacer(Modifier.height(8.dp))
                Text("Recomendaciones", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                result.recommendations.forEach { rec ->
                    Row(modifier = Modifier.padding(top = 4.dp)) {
                        Text("•", color = headerColor, modifier = Modifier.padding(end = 6.dp))
                        Text(rec, fontSize = 12.sp)
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            Text(
                "Análisis orientativo. No reemplaza evaluación audiológica profesional.",
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

// Backward compat
@Composable
fun AudiogramChart(left: Map<Int, Int>, right: Map<Int, Int>, frequencies: List<Int>) {
    SingleChannelAudiogramChart(left, frequencies, Color(0xFF3E6A93), "Oído Izquierdo")
}

/** Ruta del archivo de una foto propia de la cámara (o null si el URI es de otra app). */
private fun photoPathOf(uri: Uri, context: android.content.Context): String? =
    uri.lastPathSegment?.takeIf { it.startsWith("audiogram_photo") }?.let { File(context.cacheDir, it).path }
