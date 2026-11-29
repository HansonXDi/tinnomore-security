package com.tinnomore.ui.screen.patient

import com.tinnomore.ui.components.AppTopBar


import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.Hotel
import androidx.compose.material.icons.outlined.Spa
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material.icons.outlined.Waves
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.viewmodel.compose.viewModel
import com.nativeknights.rulerkit.InputType
import com.nativeknights.rulerkit.RulerConfig
import com.tinnomore.ui.components.SyncedRulerPicker
import com.tinnomore.ui.components.TherapySaveBar
import com.tinnomore.util.FrequencyPredictor
import com.tinnomore.util.GoertzelSpectrum
import com.tinnomore.util.NotchProcessor
import com.tinnomore.util.NotchProcessor.NoiseType
import com.tinnomore.data.db.entity.TherapyProfile
import com.tinnomore.data.db.entity.TherapySession
import com.tinnomore.viewmodel.AudiometryViewModel
import com.tinnomore.viewmodel.GlobalNotchViewModel
import com.tinnomore.viewmodel.NotchGenState
import com.tinnomore.viewmodel.NotchViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlin.math.abs
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.roundToInt

// ── Paleta ────────────────────────────────────────────────────────────────────
private val Teal700  = Color(0xFF3F7D6F)
private val Teal50: Color @Composable get() = MaterialTheme.colorScheme.secondaryContainer
private val Teal100: Color @Composable get() = MaterialTheme.colorScheme.secondaryContainer
private val Amber500 = Color(0xFFFFC107)
private val Amber600: Color @Composable get() = MaterialTheme.colorScheme.onTertiaryContainer
private val NotchGreen      = Color(0xFF4E8A79)
private val NotchGreenDark  = Color(0xFF2F5F52)
private val NotchGreenSoft: Color @Composable get() = MaterialTheme.colorScheme.secondaryContainer
private val GraphInk: Color @Composable get() = MaterialTheme.colorScheme.onSurface
private val AmberBg: Color @Composable get() = MaterialTheme.colorScheme.tertiaryContainer
private val Red50: Color @Composable get() = MaterialTheme.colorScheme.errorContainer
private val Red400   = Color(0xFFC0675F)
private val InkSoft  = Color(0xFF37474F)

// 0.5.8: tonos desaturados del manual de marca (los perfiles ya guardados conservan su color).
private val profileColorChoices = listOf(
    "#3F7D6F", "#9C5A72", "#5A4E8C", "#3E6A93", "#B86E2C", "#4E7A52"
)
// 0.5.8: íconos de Material en lugar de emojis (las claves guardadas no cambian).
private val profileIconChoices = listOf(
    "moon" to Icons.Outlined.Bedtime, "wave" to Icons.Outlined.Waves, "leaf" to Icons.Outlined.Spa,
    "star" to Icons.Outlined.StarOutline, "heart" to Icons.Outlined.FavoriteBorder, "bed" to Icons.Outlined.Hotel
)
private fun profileIcon(key: String) = profileIconChoices.firstOrNull { it.first == key }?.second ?: Icons.Outlined.Headphones

private val noiseAccent = mapOf(
    NoiseType.PINK  to Color(0xFF9C5A72),
    NoiseType.WHITE to Color(0xFF37474F),
    NoiseType.BROWN to Color(0xFF6B5446)
)
private val noiseBg = mapOf(
    NoiseType.PINK  to Color(0xFFF5E7EC),
    NoiseType.WHITE to Color(0xFFECEFF1),
    NoiseType.BROWN to Color(0xFFEFEBE9)
)

// ─────────────────────────────────────────────────────────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotchTherapyScreen(
    patientId: Long,
    onBack: () -> Unit = {},
    showBackButton: Boolean = false,
    initialNoiseType: NoiseType? = null,
    audiometryVm: AudiometryViewModel = viewModel(),
    notchVm: NotchViewModel = viewModel(),
    globalNotchVm: GlobalNotchViewModel = viewModel()
) {
    var showCustomAudio by remember { mutableStateOf(false) }
    val predictedFc  by audiometryVm.predictedFc.collectAsState()
    val selectedFreq by notchVm.selectedFreq.collectAsState()
    val hasFrequencyConfigured by notchVm.hasFrequencyConfigured.collectAsState()
    val noiseType    by notchVm.noiseType.collectAsState()
    val volumeDb     by notchVm.volumeDb.collectAsState()
    val widthOctaves by notchVm.widthOctaves.collectAsState()
    val notchEnabled by notchVm.notchEnabled.collectAsState()
    val earMode      by notchVm.earMode.collectAsState()
    val isPlaying    by notchVm.isPlaying.collectAsState()
    val playback by com.tinnomore.widget.TherapyPlaybackState.state.collectAsState()
    val customPlaying = playback.config?.patientId == patientId && playback.customTitle != null
    val isPaused     by notchVm.isPaused.collectAsState()
    val elapsedSeconds by notchVm.elapsedSeconds.collectAsState()
    val blockedNoFreq by notchVm.blockedNoFrequency.collectAsState()
    val genState     by notchVm.genState.collectAsState()
    val confirmedFreq  by notchVm.confirmedFreq.collectAsState()
    val confirmedWidth by notchVm.confirmedWidth.collectAsState()

    val globalEnabled by globalNotchVm.enabled.collectAsState()
    val globalDepth by globalNotchVm.depthDb.collectAsState()
    val filterError by com.tinnomore.util.GlobalNotchEffect.error.collectAsState()
    if(showCustomAudio) {
        com.tinnomore.sprint3.CustomAudioScreen(patientId,confirmedFreq?:selectedFreq,confirmedWidth?:widthOctaves) {showCustomAudio=false}
        return
    }
    filterError?.let { text->AlertDialog(onDismissRequest={com.tinnomore.util.GlobalNotchEffect.error.value=null},title={Text("Filtro en segundo plano")},text={Text(text)},confirmButton={TextButton(onClick={com.tinnomore.util.GlobalNotchEffect.error.value=null}){Text("Entendido")}}) }

    val recentSessions by notchVm.recentSessions(patientId).collectAsState(initial = emptyList())
    val savedProfiles  by notchVm.profiles(patientId).collectAsState(initial = emptyList())

    var spectrogramEnabled by remember { mutableStateOf(false) }
    var historyExpanded    by remember { mutableStateOf(false) }
    var profilesExpanded   by remember { mutableStateOf(false) }
    var showCreateProfile  by remember { mutableStateOf(false) }
    var editingProfile     by remember { mutableStateOf<TherapyProfile?>(null) }
    var profileToDelete    by remember { mutableStateOf<TherapyProfile?>(null) }

    // ── Toggles de edición manual ────────────────────────────────────────────
    // Por defecto la pantalla es solo informativa: se muestran los valores
    // configurados (frecuencia central y ancho de banda) sin poder tocarlos.
    // Estos toggles habilitan sus respectivos controles cuando el usuario
    // realmente necesita ajustarlos a mano.
    var manualFreqEnabled  by remember { mutableStateOf(false) }
    var manualWidthEnabled by remember { mutableStateOf(false) }
    var savingAdjustments by remember { mutableStateOf(false) }
    var saveMessage by remember { mutableStateOf<String?>(null) }
    var frequencyInputValid by remember { mutableStateOf(true) }
    var widthInputValid by remember { mutableStateOf(true) }
    val scope=rememberCoroutineScope()
    val pendingAdjustments=(manualFreqEnabled && selectedFreq!=confirmedFreq) ||
        (manualWidthEnabled && (confirmedWidth==null || abs(widthOctaves-confirmedWidth!!)>0.001f))
    LaunchedEffect(selectedFreq,widthOctaves) { saveMessage=null }

    // El ancho de banda es uno solo: se define arriba (ruido local) y se
    // replica automáticamente al notch en segundo plano para que ambos
    // filtren siempre exactamente el mismo rango.
    LaunchedEffect(widthOctaves) { globalNotchVm.setWidthOctaves(widthOctaves) }

    LaunchedEffect(patientId) {
        notchVm.setPatient(patientId)
        audiometryVm.loadLatestProfile(patientId)
    }

    // Si el notch global está activo, se mantiene sincronizado con la
    // frecuencia elegida acá (misma fc para el ruido local y el filtro global).
    LaunchedEffect(selectedFreq, globalEnabled) {
        if (globalEnabled) globalNotchVm.setFrequency(selectedFreq)
    }
    LaunchedEffect(predictedFc) {
        predictedFc?.let { fc ->
            if (notchVm.availableFrequencies.contains(fc)) notchVm.applyPredictedFrequency(fc)
        }
    }

    LaunchedEffect(initialNoiseType) {
        initialNoiseType?.let {
            notchVm.setNoiseType(it)
        }
    }

    Scaffold(
        topBar = {
            AppTopBar(
                title = { Text("Terapia sonora") },
                navigationIcon = {
                    if (showBackButton) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, "Volver", tint = Color.White)
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor    = Teal700,
                    titleContentColor = Color.White
                )
            )
        },
        bottomBar = {
            if(manualFreqEnabled || manualWidthEnabled) TherapySaveBar(
                frequency=selectedFreq.takeIf { manualFreqEnabled },width=widthOctaves.takeIf { manualWidthEnabled },
                pending=pendingAdjustments,saving=savingAdjustments,
                valid=(!manualFreqEnabled || frequencyInputValid) && (!manualWidthEnabled || widthInputValid),
                message=if((manualFreqEnabled && !frequencyInputValid) || (manualWidthEnabled && !widthInputValid))
                    "Revisa los valores antes de guardar." else saveMessage,
                onSave={
                    savingAdjustments=true
                    scope.launch {
                        try {
                            notchVm.saveManualAdjustments(patientId,manualFreqEnabled,manualWidthEnabled)
                            saveMessage="Ajustes guardados en este teléfono."
                        } catch(e: CancellationException) { throw e }
                        catch(_: Exception) { saveMessage="No se pudo guardar. Intenta nuevamente." }
                        finally { savingAdjustments=false }
                    }
                },modifier=Modifier.imePadding())
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .testTag("therapy_settings")
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("Escucha un sonido con el filtro de frecuencia que hayas configurado.",
                style=MaterialTheme.typography.bodyLarge,color=MaterialTheme.colorScheme.onSurface,
                modifier=Modifier.fillMaxWidth().padding(bottom=16.dp))
            // ── 0. Uso expedito: historial + perfiles guardados (HU-21 / HU-22) ─────
            QuickAccessRow(
                historyExpanded  = historyExpanded,
                onHistoryToggle  = { historyExpanded = !historyExpanded; if (historyExpanded) profilesExpanded = false },
                profilesExpanded = profilesExpanded,
                onProfilesToggle = { profilesExpanded = !profilesExpanded; if (profilesExpanded) historyExpanded = false }
            )

            AnimatedVisibility(historyExpanded) {
                Column {
                    Spacer(Modifier.height(10.dp))
                    HistoryCard(
                        sessions = recentSessions,
                        onActivate = { s ->
                            notchVm.loadAndPlay(
                                freqHz = s.notchFrequency,
                                width  = s.widthOctaves,
                                db     = s.intensityDb,
                                noise  = runCatching { NoiseType.valueOf(s.noiseType) }.getOrDefault(NoiseType.PINK)
                            )
                        }
                    )
                }
            }

            AnimatedVisibility(profilesExpanded) {
                Column {
                    Spacer(Modifier.height(10.dp))
                    ProfilesCard(
                        profiles = savedProfiles,
                        onActivate = { p ->
                            notchVm.loadAndPlay(
                                freqHz = p.notchFrequency,
                                width  = p.widthOctaves,
                                db     = p.intensityDb,
                                noise  = runCatching { NoiseType.valueOf(p.noiseType) }.getOrDefault(NoiseType.PINK)
                            )
                        },
                        onAddNew   = { showCreateProfile = true },
                        onEdit     = { editingProfile = it },
                        onDelete   = { profileToDelete = it }
                    )
                }
            }

            Spacer(Modifier.height(12.dp))
            com.tinnomore.sprint3.TherapyRemindersSection(patientId)

            Spacer(Modifier.height(14.dp))

            // ── 1. Tipo de ruido + acordeón ───────────────────────────────────────
            NoiseSelector(
                selected  = noiseType,
                isPlaying = isPlaying,
                onSelect  = { notchVm.setNoiseType(it) }
            )

            Spacer(Modifier.height(14.dp))

            // ── 2. Toggles de ajuste manual ───────────────────────────────────────
            ManualAdjustmentTogglesCard(
                manualFreqEnabled  = manualFreqEnabled,
                onManualFreqChange = { enabled ->
                    manualFreqEnabled = enabled
                    // HU-08 CA4: al desactivar, vuelve a la última predicción
                    // ML guardada (no a lo último que el usuario haya tocado).
                    if (!enabled) predictedFc?.let { notchVm.setFrequency(it) }
                },
                manualWidthEnabled = manualWidthEnabled,
                onManualWidthChange = { enabled ->
                    manualWidthEnabled = enabled
                    // HU-08 CA7: no hay "predicción ML" de ancho (el modelo solo
                    // predice frecuencia), así que al desactivar se vuelve al
                    // último ancho que el paciente confirmó a mano, o a 1
                    // octava (valor histórico) si nunca confirmó ninguno.
                    if (!enabled) notchVm.setWidthOctaves(confirmedWidth ?: 1f)
                }
            )

            Spacer(Modifier.height(14.dp))

            // ── 3. Frecuencia central + ancho de banda (un solo contenedor) ────────
            // Sin los toggles activados, solo se informan los valores configurados
            // (ML o predeterminados), sin posibilidad de modificarlos.
            FrequencyAndWidthCard(
                frequencies      = notchVm.availableFrequencies,
                selectedFreq     = selectedFreq,
                hasFrequencyConfigured = hasFrequencyConfigured,
                predictedFc      = predictedFc,
                freqEditable     = manualFreqEnabled,
                onSelectFreq     = { notchVm.setFrequency(it) },
                onFrequencyInputValidity = { frequencyInputValid=it },
                widthOctaves     = widthOctaves,
                widthEditable    = manualWidthEnabled,
                onWidthChange    = { notchVm.setWidthOctaves(it) },
                onWidthInputValidity = { widthInputValid=it },
                volumeDb         = volumeDb,
                onVolumeChange   = { notchVm.setVolume(it) }
            )

            Spacer(Modifier.height(14.dp))

            // ── 4. Bypass del notch / desactivar en un solo oído ────────────────────
            NotchBypassCard(
                notchEnabled   = notchEnabled,
                onNotchToggle  = { notchVm.setNotchEnabled(it) },
                earMode        = earMode,
                onEarModeChange = { notchVm.setEarMode(it) }
            )

            Spacer(Modifier.height(14.dp))

            OutlinedButton(onClick={showCustomAudio=true},enabled=hasFrequencyConfigured,modifier=Modifier.fillMaxWidth()){Text("Audios personalizados")}
            if(!hasFrequencyConfigured) Text("Guarda una frecuencia antes de filtrar tus archivos.",style=MaterialTheme.typography.bodySmall)
            // ── 5. Notch global (todo el audio del dispositivo) ─────────────────────
            GlobalNotchCard(
                enabled        = globalEnabled,
                isSupported    = globalNotchVm.isSupported,
                unsupportedMsg = globalNotchVm.minSdkMessage,
                centerHz       = selectedFreq,
                widthOctaves   = widthOctaves,
                depthDb        = globalDepth,
                onToggle       = { globalNotchVm.setEnabled(it) }
            )

            Spacer(Modifier.height(14.dp))

            // ── 5b. Espectrograma en vivo (HU-20) ────────────────────────────────────
            SpectrogramToggleCard(
                enabled = spectrogramEnabled,
                onToggle = { spectrogramEnabled = it }
            )
            AnimatedVisibility(
                visible = spectrogramEnabled && isPlaying && !customPlaying,
                enter   = fadeIn() + expandVertically(),
                exit    = fadeOut() + shrinkVertically()
            ) {
                Column {
                    Spacer(Modifier.height(10.dp))
                    SpectrogramCard(
                        fcHz = selectedFreq,
                        widthOctaves = widthOctaves,
                        notchEnabled = notchEnabled,
                        isPaused = isPaused,
                        sampleWindow = { notchVm.samplePlaybackWindow() }
                    )
                }
            }

            Spacer(Modifier.height(20.dp))

            // ── Estado generación ─────────────────────────────────────────────────
            AnimatedVisibility(genState is NotchGenState.Generating) {
                Column {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(Teal50)
                            .padding(14.dp)
                    ) {
                        CircularProgressIndicator(color = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                        Text("Preparando tu terapia…", fontSize = 14.sp, color = MaterialTheme.colorScheme.secondary)
                    }
                    Spacer(Modifier.height(8.dp))
                }
            }
            AnimatedVisibility(genState is NotchGenState.Error) {
                Column {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(Red50)
                            .padding(14.dp)
                    ) {
                        Text("⚠ ${(genState as? NotchGenState.Error)?.msg}", fontSize = 14.sp, color = Red400)
                    }
                    Spacer(Modifier.height(8.dp))
                }
            }

            // ── 6. Play / Pause / Stop + temporizador ────────────────────────────────
            if (!isPlaying) {
                PlayButton(
                    isPlaying = false,
                    isLoading = genState is NotchGenState.Generating,
                    noiseType = noiseType,
                    onToggle  = { notchVm.play() }
                )
            } else {
                SessionTimerControls(
                    elapsedSeconds = elapsedSeconds,
                    isPaused = isPaused,
                    onPauseResume = { if (isPaused) notchVm.resume() else notchVm.pause() },
                    onStop = { notchVm.stop() }
                )
            }

            AnimatedVisibility(
                visible = isPlaying,
                enter   = fadeIn() + expandVertically(),
                exit    = fadeOut() + shrinkVertically()
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Spacer(Modifier.height(14.dp))
                    if(customPlaying) Text(playback.customTitle.orEmpty(),style=MaterialTheme.typography.titleMedium)
                    else PlayingBadge(
                        fcHz         = selectedFreq,
                        noiseType    = noiseType,
                        volumeDb     = volumeDb,
                        notchEnabled = notchEnabled,
                        earMode      = earMode
                    )
                }
            }

            Spacer(Modifier.height(32.dp))
        }
    }

    // ── HU-21 CA4: bloqueo si nunca hubo fc predicha ni manual ──────────────────
    if (blockedNoFreq) {
        AlertDialog(
            onDismissRequest = { notchVm.dismissFrequencyBlock() },
            title = { Text("Falta configurar tu frecuencia") },
            text  = { Text("Antes de iniciar tu primera terapia necesitas una frecuencia central: hazte la audiometría para que el sistema la prediga, o actívala manualmente arriba en \"Frecuencia central\".") },
            confirmButton = {
                TextButton(onClick = { notchVm.dismissFrequencyBlock() }) { Text("Entendido") }
            }
        )
    }

    // ── HU-22 CA2/CA3: crear un nuevo perfil ─────────────────────────────────────
    if (showCreateProfile) {
        CreateProfileDialog(
            currentFcHz = selectedFreq,
            onDismiss = { showCreateProfile = false },
            onSave = { name, icon, color, _ ->
                notchVm.saveCurrentAsProfile(patientId, name, icon, color)
                showCreateProfile = false
            }
        )
    }

    // ── HU-22: editar un perfil existente ────────────────────────────────────────
    editingProfile?.let { profile ->
        CreateProfileDialog(
            currentFcHz = profile.notchFrequency,
            initialName = profile.name,
            initialIconKey = profile.iconKey,
            initialColorHex = profile.colorHex,
            showUpdateAudioOption = true,
            onDismiss = { editingProfile = null },
            onSave = { name, icon, color, updateAudio ->
                if (updateAudio) {
                    notchVm.updateProfileWithCurrentAudio(profile, name, icon, color)
                } else {
                    notchVm.updateProfile(profile, name, icon, color)
                }
                editingProfile = null
            }
        )
    }

    // ── HU-22: eliminar un perfil ─────────────────────────────────────────────────
    profileToDelete?.let { profile ->
        AlertDialog(
            onDismissRequest = { profileToDelete = null },
            title = { Text("Eliminar perfil") },
            text  = { Text("¿Seguro que quieres eliminar el perfil \"${profile.name}\"? Esta acción no se puede deshacer.") },
            confirmButton = {
                TextButton(onClick = {
                    notchVm.deleteProfile(profile)
                    profileToDelete = null
                }) { Text("Eliminar", color = Red400) }
            },
            dismissButton = {
                TextButton(onClick = { profileToDelete = null }) { Text("Cancelar") }
            }
        )
    }
}

// ─────────────────────────────────────────────────────────────────────────────
//  NoiseSelector
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun NoiseSelector(
    selected: NoiseType,
    isPlaying: Boolean,
    onSelect: (NoiseType) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }

    Card(
        modifier  = Modifier.fillMaxWidth(),
        colors    = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(2.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Tipo de ruido base", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = MaterialTheme.colorScheme.secondary)
                if (isPlaying) {
                    Surface(color = Teal100, shape = RoundedCornerShape(4.dp)) {
                        Text(
                            "Detener para cambiar",
                            fontSize = 14.sp, color = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                NoiseType.entries.forEach { type ->
                    NoiseChip(
                        type       = type,
                        isSelected = type == selected,
                        enabled    = !isPlaying,
                        modifier   = Modifier.weight(1f),
                        onSelect   = { onSelect(type) }
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { expanded = !expanded }
                    .padding(vertical = 6.dp, horizontal = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    "¿En qué se diferencian?",
                    fontSize = 14.sp,
                    color    = MaterialTheme.colorScheme.secondary,
                    fontWeight = FontWeight.Medium
                )
                Icon(
                    if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.size(20.dp)
                )
            }

            AnimatedVisibility(
                visible = expanded,
                enter   = fadeIn() + expandVertically(),
                exit    = fadeOut() + shrinkVertically()
            ) {
                // 0.5.12: título arriba y descripción debajo, a todo el ancho. Antes el título y el
                // texto iban lado a lado y la descripción quedaba apretada en una columna angosta.
                Column(modifier = Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    NoiseInfoRow(noiseDot(NoiseType.WHITE), "Blanco", "Todas las frecuencias con la misma energía. Es el que suena más agudo, porque nuestro oído es más sensible a los tonos altos.")
                    NoiseInfoRow(noiseDot(NoiseType.PINK), "Rosa", "Baja la energía de los agudos y equilibra graves y agudos. Es más suave que el blanco.")
                    NoiseInfoRow(noiseDot(NoiseType.BROWN), "Marrón", "Refuerza aún más los graves. Suena profundo, como lluvia fuerte o el mar a lo lejos.")
                    HorizontalDivider()
                    NoiseInfoRow(null, "¿Cómo funciona la terapia sonora?", "Un filtro baja el sonido en una banda alrededor de la frecuencia de tu tinnitus. Puedes ajustar esa frecuencia, el ancho de la banda y el tipo de ruido.")
                    NoiseInfoRow(null, "Recomendaciones", "Haz tu terapia en un lugar tranquilo, sin interrupciones. Recomendamos 30 minutos al día.")
                }
            }
        }
    }
}

@Composable
private fun NoiseChip(
    type: NoiseType,
    isSelected: Boolean,
    enabled: Boolean,
    modifier: Modifier,
    onSelect: () -> Unit
) {
    val accent = if (MaterialTheme.colorScheme.background == Color.Black) MaterialTheme.colorScheme.secondary else noiseAccent[type] ?: Teal700
    val bg = if (MaterialTheme.colorScheme.background == Color.Black) MaterialTheme.colorScheme.secondaryContainer else if (isSelected) (noiseBg[type] ?: Teal50) else MaterialTheme.colorScheme.surfaceVariant
    val border = if (isSelected) accent else Color.Transparent

    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .border(2.dp, border, RoundedCornerShape(10.dp))
            .clickable(enabled = enabled) { onSelect() },
        color = bg,
        shape = RoundedCornerShape(10.dp)
    ) {
        Column(
            modifier            = Modifier.padding(vertical = 10.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                type.label,
                fontSize   = 14.sp,
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                color      = if (isSelected) accent else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun noiseDot(type: NoiseType): Color =
    if (MaterialTheme.colorScheme.background == Color.Black) MaterialTheme.colorScheme.secondary else noiseAccent[type] ?: Teal700

@Composable
private fun NoiseInfoRow(dot: Color?, title: String, text: String) {
    Row(verticalAlignment = Alignment.Top, modifier = Modifier.fillMaxWidth()) {
        if (dot != null) {
            Box(Modifier.padding(top = 5.dp).size(10.dp).clip(CircleShape).background(dot))
            Spacer(Modifier.width(10.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
            Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
//  ManualAdjustmentTogglesCard
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun ManualAdjustmentTogglesCard(
    manualFreqEnabled: Boolean,
    onManualFreqChange: (Boolean) -> Unit,
    manualWidthEnabled: Boolean,
    onManualWidthChange: (Boolean) -> Unit
) {
    Card(
        modifier  = Modifier.fillMaxWidth(),
        colors    = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(2.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("Ajustes manuales", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = MaterialTheme.colorScheme.secondary)

            Spacer(Modifier.height(10.dp))

            // HU-08 CA1: al activar esto, más abajo se habilitan el slider Y
            // el campo de texto en Hz para la frecuencia central.
            ManualToggleRow(
                title    = "Ajuste manual de frecuencia central",
                checked  = manualFreqEnabled,
                onCheck  = onManualFreqChange
            )
            Spacer(Modifier.height(4.dp))
            // HU-08 CA5: ídem, para el ancho de la frecuencia inhibida.
            ManualToggleRow(
                title    = "Ajuste manual de ancho de la frecuencia inhibida",
                checked  = manualWidthEnabled,
                onCheck  = onManualWidthChange
            )
        }
    }
}

@Composable
private fun ManualToggleRow(title: String, checked: Boolean, onCheck: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().toggleable(value=checked,role=Role.Switch,onValueChange=onCheck),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(title, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
        Switch(
            checked = checked,
            onCheckedChange = null,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = Teal700
            )
        )
    }
}

// ─────────────────────────────────────────────────────────────────────────────
//  NotchBypassCard — apagar el filtro por completo (reproducir el ruido crudo)
//  o dejarlo activo en un solo oído (útil con tinnitus unilateral).
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun NotchBypassCard(
    notchEnabled: Boolean,
    onNotchToggle: (Boolean) -> Unit,
    earMode: NotchProcessor.NotchEarMode,
    onEarModeChange: (NotchProcessor.NotchEarMode) -> Unit
) {
    Card(
        modifier  = Modifier.fillMaxWidth(),
        colors    = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(2.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            ManualToggleRow(
                title   = "Aplicar filtro de frecuencia",
                checked = notchEnabled,
                onCheck = onNotchToggle
            )

            if (!notchEnabled) {
                Spacer(Modifier.height(6.dp))
                Text(
                    "Vas a escuchar el ruido base sin ningún filtro aplicado.",
                    fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // El selector de oído solo tiene sentido si el notch está activo:
            // si está apagado, ya no hay nada que "desactivar en un oído".
            if (notchEnabled) {
                Spacer(Modifier.height(14.dp))
                Text("Desactivar el filtro en un oído", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = MaterialTheme.colorScheme.secondary)
                Spacer(Modifier.height(8.dp))

                val options = listOf(
                    NotchProcessor.NotchEarMode.BOTH          to "Ambos oídos",
                    NotchProcessor.NotchEarMode.DISABLE_LEFT  to "Desactivar izquierdo",
                    NotchProcessor.NotchEarMode.DISABLE_RIGHT to "Desactivar derecho"
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    options.forEach { (mode, label) ->
                        val isSelected = mode == earMode
                        Surface(
                            modifier = Modifier
                                .clip(RoundedCornerShape(20.dp))
                                .clickable { onEarModeChange(mode) },
                            color = if (isSelected) Teal700 else Teal50,
                            shape = RoundedCornerShape(20.dp)
                        ) {
                            Text(
                                label,
                                fontSize   = 14.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                color      = if (isSelected) Color.White else MaterialTheme.colorScheme.secondary,
                                modifier   = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                            )
                        }
                    }
                }

                if (earMode != NotchProcessor.NotchEarMode.BOTH) {
                    Spacer(Modifier.height(6.dp))
                    val earLabel = if (earMode == NotchProcessor.NotchEarMode.DISABLE_LEFT) "izquierdo" else "derecho"
                    Text(
                        "El oído $earLabel va a sonar sin filtrar; el otro sí lleva el filtro.",
                        fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
//  FrequencyAndWidthCard — frecuencia central, curva del filtro, ancho e
//  intensidad, todo en un solo contenedor cohesivo.
// ─────────────────────────────────────────────────────────────────────────────

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun FrequencyAndWidthCard(
    frequencies: List<Int>,
    selectedFreq: Int,
    hasFrequencyConfigured: Boolean = true,
    predictedFc: Int?,
    freqEditable: Boolean = true,
    onSelectFreq: (Int) -> Unit,
    onFrequencyInputValidity: (Boolean) -> Unit = {},
    widthOctaves: Float,
    widthEditable: Boolean = true,
    onWidthChange: (Float) -> Unit,
    onWidthInputValidity: (Boolean) -> Unit = {},
    volumeDb: Float,
    onVolumeChange: (Float) -> Unit
) {
    val lower = notchEdgeHz(selectedFreq, widthOctaves, lower = true)
    val upper = notchEdgeHz(selectedFreq, widthOctaves, lower = false)

    Card(
        modifier  = Modifier.fillMaxWidth(),
        shape     = RoundedCornerShape(18.dp),
        colors    = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(1.dp)
    ) {
        Column(modifier = Modifier.padding(18.dp)) {

            // ── Frecuencia central ──────────────────────────────────────────
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Frecuencia a filtrar", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = MaterialTheme.colorScheme.secondary)
                if (predictedFc != null) {
                    Surface(color = AmberBg, shape = RoundedCornerShape(4.dp)) {
                        Text(
                            "Según audiometría",
                            fontSize = 14.sp, color = Amber600, fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                        )
                    }
                }
            }

            val isMLSelected = selectedFreq == predictedFc
            if (hasFrequencyConfigured) {
                Text(
                    FrequencyPredictor.freqLabel(selectedFreq),
                    fontSize   = 42.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color      = if (isMLSelected) Amber600 else MaterialTheme.colorScheme.secondary,
                    modifier   = Modifier
                        .align(Alignment.CenterHorizontally)
                        .padding(vertical = 8.dp)
                )
            } else {
                // HU-21 CA4: sin fc predicha ni elegida a mano, no hay nada
                // real que mostrar — el valor por defecto interno (4 kHz) es
                // sólo un placeholder de estado, no una frecuencia configurada,
                // así que no lo mostramos como si lo fuera.
                Text(
                    "No configurada",
                    fontSize   = 22.sp,
                    fontWeight = FontWeight.SemiBold,
                    color      = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier   = Modifier
                        .align(Alignment.CenterHorizontally)
                        .padding(vertical = 16.dp)
                )
            }

            // Ajuste fino con regla: arranca siempre en la frecuencia actualmente
            // seleccionada (la del chip activo, o la que esté vigente aunque los
            // chips estén ocultos), y ambos controles quedan sincronizados entre
            // sí a través de "selectedFreq". Es independiente de "freqEditable":
            // se controla desde el toggle "Ajuste fino de frecuencia con regla
            // (Hz)" en la tarjeta de Ajustes manuales, al mismo nivel que los
            // otros dos toggles.

            if (freqEditable) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    frequencies.forEach { freq ->
                        val isSelected  = freq == selectedFreq
                        val isPredicted = freq == predictedFc

                        val chipBg = when {
                            isSelected && isPredicted -> Amber600
                            isSelected               -> Teal700
                            isPredicted              -> AmberBg
                            else                     -> Teal50
                        }
                        val chipText = when {
                            isSelected && isPredicted -> Color.White
                            isSelected               -> Color.White
                            isPredicted              -> Amber600
                            else                     -> MaterialTheme.colorScheme.secondary
                        }
                        val chipBorder = if (isPredicted && !isSelected) Amber600 else Color.Transparent

                        Surface(
                            modifier = Modifier
                                .clip(RoundedCornerShape(20.dp))
                                .border(if (isPredicted && !isSelected) 1.5.dp else 0.dp, chipBorder, RoundedCornerShape(20.dp))
                                .clickable { onSelectFreq(freq) },
                            color = chipBg,
                            shape = RoundedCornerShape(20.dp)
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                            ) {
                                Text(
                                    FrequencyPredictor.freqLabel(freq),
                                    fontSize   = 14.sp,
                                    fontWeight = if (isSelected || isPredicted) FontWeight.Bold else FontWeight.Normal,
                                    color      = chipText
                                )
                                if (isPredicted) {
                                    Text("Audiometría", fontSize = 14.sp)
                                }
                            }
                        }
                    }
                }
            }

            // HU-08 CA1: activar "Ajuste manual de frecuencia central" habilita
            // TANTO el slider (regla) COMO el campo para escribir el Hz a mano,
            // los dos a la vez — antes esto vivía detrás de un segundo toggle
            // separado ("ajuste fino"), lo cual no cumplía la CA1 tal cual está
            // redactada. Los chips de arriba quedan como atajo opcional, no
            // reemplazan al campo de texto que pide la HU.
            if (freqEditable) {
                Spacer(Modifier.height(10.dp))

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("Frecuencia exacta", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = MaterialTheme.colorScheme.secondary)
                    Surface(color = Teal100, shape = RoundedCornerShape(6.dp)) {
                        Text(
                            // Valor exacto en Hz: freqLabel() de arriba redondea a
                            // "2k Hz"/"3k Hz" y con el ajuste fino se pierde precisión.
                            "$selectedFreq Hz",
                            fontSize = 14.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))

                // Campo de texto en Hz (CA1: "una opción para escribir
                // directamente el valor"), sincronizado con la regla con el
                // mismo patrón anti-eco que usa SyncedRulerPicker: no pisa lo
                // que el usuario está tipeando, pero sí refleja cambios que
                // vengan de la regla o de los chips.
                var freqText by remember(freqEditable) { mutableStateOf(selectedFreq.toString()) }
                LaunchedEffect(selectedFreq) {
                    if (freqText.toIntOrNull() != selectedFreq) freqText = selectedFreq.toString()
                }
                val minFreq = frequencies.min()
                val maxFreq = frequencies.max()
                val validFrequency=freqText.toIntOrNull()?.let { it in minFreq..maxFreq } == true
                LaunchedEffect(validFrequency) { onFrequencyInputValidity(validFrequency) }

                OutlinedTextField(
                    value = freqText,
                    onValueChange = { input ->
                        if (input.isEmpty() || input.matches(Regex("^\\d{0,5}$"))) {
                            freqText = input
                            input.toIntOrNull()?.takeIf { it in minFreq..maxFreq }?.let(onSelectFreq)
                        }
                    },
                    label = { Text("Escribir frecuencia en Hz") },
                    suffix = { Text("Hz") },
                    isError = !validFrequency,
                    supportingText = { Text("Entre $minFreq y $maxFreq Hz") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("therapy_frequency_input")
                )

                Spacer(Modifier.height(18.dp))

                // "value = selectedFreq" es lo que hace que, al activar el
                // toggle, la regla arranque exactamente en la frecuencia
                // vigente (p. ej. 1000 Hz si ese era el chip activo). Si luego
                // se toca un chip distinto, SyncedRulerPicker también
                // desplaza la regla.
                SyncedRulerPicker(
                    value         = selectedFreq.toFloat(),
                    onValueChange = { onSelectFreq(it.roundToInt()) },
                    config        = RulerConfig(
                        inputType = InputType.Custom(
                            min            = minFreq.toFloat(),
                            max            = maxFreq.toFloat(),
                            step           = 10f,
                            unitLabel      = "Hz",
                            majorEvery     = 100, // línea mayor cada 1000 Hz
                            mediumEvery    = 20,  // línea media cada 200 Hz
                            valueFormatter = { it.roundToInt().toString() }
                        ),
                        indicatorColor = Teal700.toArgb(),
                        // El badge de arriba ya muestra el valor exacto; se apaga
                        // la etiqueta interna de la regla para no duplicarla ni
                        // pisar las líneas.
                        showValueLabel = false
                    ),
                    modifier = Modifier.fillMaxWidth().height(130.dp).testTag("frequency_ruler")
                )

                Spacer(Modifier.height(10.dp))

                // HU-08 CA3: guarda esta frecuencia como preferida del
                // paciente, sobrescribiendo la que hubiera antes.
                Text("Usa Guardar ajustes, visible al pie de la pantalla.",style=MaterialTheme.typography.bodySmall,color=GraphInk)
            }

            // ── Curva verde del notch: solo visible con ajuste manual de ancho ──
            if (widthEditable) {
                // Con el ruler de frecuencia visible (ajuste manual) hay más
                // contenido arriba (badge + campo + regla), así que hace falta
                // más separación para que no se vea apretado contra el gráfico.
                Spacer(Modifier.height(if (freqEditable) 64.dp else 40.dp))

                NotchCurveGraph(
                    fcHz = selectedFreq,
                    widthOctaves = widthOctaves,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(FrequencyPredictor.freqLabel(lower), fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("centro ${FrequencyPredictor.freqLabel(selectedFreq)}", fontSize = 14.sp, color = MaterialTheme.colorScheme.secondary, fontWeight = FontWeight.Medium)
                    Text(FrequencyPredictor.freqLabel(upper), fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)

            // ── Ancho de banda ───────────────────────────────────────────────
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Ancho de banda", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface)
                Surface(color = NotchGreenSoft, shape = RoundedCornerShape(6.dp)) {
                    Text(
                        "${String.format("%.2f", widthOctaves)} oct",
                        fontSize = 14.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }
            if (widthEditable) {
                Spacer(Modifier.height(8.dp))

                // HU-08 CA5: "una opción de ingreso manual del ancho". La HU
                // pide que sea en Hz, pero el filtro real (NotchProcessor,
                // NotchCurveGraph, notch global) trabaja en octavas de punta a
                // punta — pasar esto a Hz habría significado tocar el motor
                // de audio entero. Se dejó en octavas a pedido explícito
                // (ver conversación con el equipo); avisar a quien redactó la
                // HU que el "[Hz]" de la CA5 no es viable tal cual está.
                var widthText by remember(widthEditable) { mutableStateOf(String.format("%.2f", widthOctaves)) }
                LaunchedEffect(widthOctaves) {
                    if (widthText.replace(',', '.').toFloatOrNull() != widthOctaves) widthText = String.format("%.2f", widthOctaves)
                }
                val validWidth=widthText.replace(',', '.').toFloatOrNull()?.let { it in 0.1f..3f } == true
                LaunchedEffect(validWidth) { onWidthInputValidity(validWidth) }

                OutlinedTextField(
                    value = widthText,
                    onValueChange = { input ->
                        if (input.isEmpty() || input.matches(Regex("^\\d{0,1}([.,]\\d{0,2})?$"))) {
                            widthText = input
                            input.replace(',', '.').toFloatOrNull()?.takeIf { it in 0.1f..3f }?.let(onWidthChange)
                        }
                    },
                    label = { Text("Escribir ancho en octavas") },
                    suffix = { Text("oct") },
                    isError = !validWidth,
                    supportingText = { Text("Entre 0,1 y 3 octavas") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("therapy_width_input")
                )

                Spacer(Modifier.height(10.dp))

                SyncedRulerPicker(
                    value         = widthOctaves,
                    onValueChange = onWidthChange,
                    config        = RulerConfig(
                        // min = 0f (no 0.1f): las líneas mayores/medias se ubican
                        // a partir de "min", no de un múltiplo absoluto. Con
                        // min = 0.1f las mayores caían en 0.6, 1.1, 1.6... En
                        // cambio con min = 0f caen justo en 0.5, 1.0, 1.5, 2.0...
                        // El piso real de 0.1 oct lo sigue garantizando
                        // NotchViewModel.setWidthOctaves (coerceIn(0.1f, 3f)),
                        // así que no se puede aplicar un ancho menor a 0.1 aunque
                        // la regla permita deslizar visualmente hasta 0.
                        inputType = InputType.Custom(
                            min            = 0f,
                            max            = 3f,
                            step           = 0.1f,
                            unitLabel      = "oct",
                            majorEvery     = 5,  // línea mayor cada 0.5 oct
                            mediumEvery    = 1,
                            valueFormatter = { String.format("%.2f", it) }
                        ),
                        indicatorColor = NotchGreen.toArgb(),
                        // Ya mostramos "X.XX oct" arriba en el badge verde; apagamos
                        // la etiqueta interna para que no se pise con las líneas.
                        showValueLabel = false
                    ),
                    modifier      = Modifier.fillMaxWidth().height(130.dp).testTag("width_ruler")
                )

                Spacer(Modifier.height(10.dp))

                // HU-08 CA6: guarda este ancho como preferido del paciente,
                // sobrescribiendo el que hubiera antes.
                Text("Usa Guardar ajustes, visible al pie de la pantalla.",style=MaterialTheme.typography.bodySmall,color=GraphInk)
            }

            Spacer(Modifier.height(10.dp))

            // ── Intensidad ───────────────────────────────────────────────────
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment     = Alignment.CenterVertically
            ) {
                Text("Intensidad", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface)
                Surface(color = Teal100, shape = RoundedCornerShape(6.dp)) {
                    Text(
                        "${volumeDb.roundToInt()} dB",
                        fontSize = 14.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }
            SyncedRulerPicker(
                value         = volumeDb,
                onValueChange = onVolumeChange,
                config        = RulerConfig(
                    inputType = InputType.Custom(
                        min            = -40f,
                        max            = 0f,
                        step           = 1f,
                        unitLabel      = "dB",
                        majorEvery     = 10,
                        mediumEvery    = 5,
                        // Igual que "${volumeDb.roundToInt()} dB" del Slider original.
                        valueFormatter = { it.roundToInt().toString() }
                    ),
                    indicatorColor = Teal700.toArgb(),
                    // Ya mostramos "X dB" arriba en el badge; apagamos la etiqueta
                    // interna para que no se pise con las líneas.
                    showValueLabel = false
                ),
                modifier      = Modifier.fillMaxWidth().height(130.dp).testTag("volume_ruler")
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Silencio (−40 dB)", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Máximo (0 dB)", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** Límite inferior/superior del notch en Hz, dado el ancho total en octavas. */
private fun notchEdgeHz(fcHz: Int, widthOctaves: Float, lower: Boolean): Int {
    val half = widthOctaves / 2.0
    val factor = 2.0.pow(if (lower) -half else half)
    return (fcHz * factor).roundToInt()
}

/**
 * Curva del filtro notch en escala logarítmica de frecuencia (100 Hz–16 kHz),
 * representación orientativa de la banda seleccionada. No es una medición
 * de la respuesta acústica del teléfono ni de los auriculares.
 *
 * Incluye grilla y etiquetas (eje de frecuencia en Hz/kHz, eje de atenuación
 * "pasa" / "bloqueada", y la fc marcada con su valor) para que el paciente
 * entienda qué está mirando sin tener que adivinarlo.
 */
@Composable
private fun NotchCurveGraph(fcHz: Int, widthOctaves: Float, modifier: Modifier = Modifier) {
    val graphText = MaterialTheme.colorScheme.onSurfaceVariant
    val fMin = 100f
    val fMax = 16000f
    val logMin = log2(fMin)
    val logMax = log2(fMax)

    // Marcas del eje X: décadas + la marca de 16k para cerrar el rango.
    val xTicks = listOf(100f, 1000f, 10000f)
    fun xTickLabel(f: Float) = if (f >= 1000f) "${(f / 1000).roundToInt()}k" else "${f.roundToInt()}"

    Canvas(
        modifier = modifier
            // Más alto que antes: deja espacio real para las etiquetas de
            // ambos ejes sin que se pisen con la curva.
            .height(150.dp)
    ) {
        val w = size.width
        val h = size.height

        val leftPad   = 34f   // espacio para etiquetas del eje Y
        val rightPad  = 8f
        val topPad    = 22f   // espacio para la etiqueta de fc arriba de la curva
        val bottomPad = 22f   // espacio para las etiquetas del eje X
        val plotW = w - leftPad - rightPad
        val plotH = h - topPad - bottomPad

        fun xForFreq(f: Float): Float {
            val t = ((log2(f) - logMin) / (logMax - logMin)).coerceIn(0f, 1f)
            return leftPad + t * plotW
        }

        // gain 0f = sin atenuar (arriba), 1f = atenuación máxima del notch (abajo)
        fun attenuationAt(f: Float): Float {
            return com.tinnomore.util.GlobalNotchDesign.attenuation(f.toDouble(), fcHz, widthOctaves).toFloat()
        }

        val labelPaint = android.graphics.Paint().apply {
            isAntiAlias = true
            textSize = 11.sp.toPx()
            color = android.graphics.Color.parseColor("#9E9E9E")
        }
        val fcLabelPaint = android.graphics.Paint().apply {
            isAntiAlias = true
            textSize = 12.sp.toPx()
            color = graphText.toArgb()
            isFakeBoldText = true
            textAlign = android.graphics.Paint.Align.CENTER
        }

        // ── Grilla horizontal: 0% (sin filtrar) y 100% (bloqueada) ──────────────
        val gridColor = Color(0xFFE0E0E0)
        listOf(0f, 0.5f, 1f).forEach { frac ->
            val y = topPad + frac * plotH
            drawLine(
                color = gridColor,
                start = Offset(leftPad, y),
                end   = Offset(leftPad + plotW, y),
                strokeWidth = 1.5f,
                pathEffect = if (frac == 0.5f) PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f) else null
            )
        }
        drawContext.canvas.nativeCanvas.apply {
            labelPaint.textAlign = android.graphics.Paint.Align.LEFT
            drawText("pasa", 0f, topPad + 4f, labelPaint)
            drawText("atenuada", 0f, topPad + plotH + 4f, labelPaint)
        }

        // ── Grilla vertical: décadas de frecuencia ───────────────────────────────
        xTicks.forEach { f ->
            val x = xForFreq(f)
            drawLine(
                color = gridColor,
                start = Offset(x, topPad),
                end   = Offset(x, topPad + plotH),
                strokeWidth = 1.5f
            )
        }
        drawContext.canvas.nativeCanvas.apply {
            labelPaint.textAlign = android.graphics.Paint.Align.CENTER
            xTicks.forEach { f ->
                drawText(xTickLabel(f), xForFreq(f), h - 4f, labelPaint)
            }
        }

        // ── Curva de atenuación ──────────────────────────────────────────────────
        val steps = 96
        val points = (0..steps).map { i ->
            val f = 2f.pow(logMin + (logMax - logMin) * i / steps)
            val atten = attenuationAt(f)
            val y = topPad + atten * plotH
            Offset(xForFreq(f), y)
        }

        val fillPath = Path().apply {
            moveTo(points.first().x, topPad + plotH)
            points.forEach { lineTo(it.x, it.y) }
            lineTo(points.last().x, topPad + plotH)
            close()
        }
        drawPath(
            path = fillPath,
            brush = Brush.verticalGradient(
                colors = listOf(NotchGreen.copy(alpha = 0.35f), NotchGreen.copy(alpha = 0.03f)),
                startY = topPad,
                endY = topPad + plotH
            )
        )

        val linePath = Path().apply {
            moveTo(points.first().x, points.first().y)
            points.drop(1).forEach { lineTo(it.x, it.y) }
        }
        drawPath(
            path = linePath,
            color = graphText,
            style = Stroke(width = 5f, cap = StrokeCap.Round)
        )

        // ── Marca de fc: línea punteada + etiqueta con el valor exacto ──────────
        val fcX = xForFreq(fcHz.toFloat())
        drawLine(
            color = graphText,
            start = Offset(fcX, topPad),
            end   = Offset(fcX, topPad + plotH),
            strokeWidth = 3f,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 10f), 0f)
        )
        drawCircle(
            color = graphText,
            radius = 8f,
            center = Offset(fcX, topPad + plotH)
        )
        drawContext.canvas.nativeCanvas.drawText(
            FrequencyPredictor.freqLabel(fcHz),
            fcX.coerceIn(leftPad + 24f, leftPad + plotW - 24f),
            topPad - 8f,
            fcLabelPaint
        )
    }
}

// ─────────────────────────────────────────────────────────────────────────────
//  PlayButton
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun PlayButton(
    isPlaying: Boolean,
    isLoading: Boolean,
    noiseType: NoiseType,
    onToggle: () -> Unit
) {
    val containerColor = when {
        com.tinnomore.ui.theme.isTinDarkTheme() -> if(isPlaying) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.secondaryContainer
        isLoading -> Color(0xFF6B7F8E)
        isPlaying -> Color(0xFF7A6355)
        else      -> Teal700
    }
    Button(
        onClick  = onToggle,
        enabled  = !isLoading,
        modifier = Modifier.fillMaxWidth().heightIn(min=56.dp),
        shape    = RoundedCornerShape(14.dp),
        colors   = ButtonDefaults.buttonColors(containerColor = containerColor, contentColor = Color.White)
    ) {
        if (isLoading) {
            CircularProgressIndicator(color = Color.White, modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(10.dp))
            Text("Procesando ruido ${noiseType.label.lowercase()}…", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        } else {
            Icon(
                if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                contentDescription = null,
                modifier = Modifier.size(24.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                if (isPlaying) "Pausar" else "Iniciar terapia",
                fontSize = 15.sp, fontWeight = FontWeight.SemiBold
            )
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
//  PlayingBadge
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun PlayingBadge(
    fcHz: Int,
    noiseType: NoiseType,
    volumeDb: Float,
    notchEnabled: Boolean = true,
    earMode: NotchProcessor.NotchEarMode = NotchProcessor.NotchEarMode.BOTH
) {
    val infiniteTransition = rememberInfiniteTransition(label = "pulse")
    val alpha by infiniteTransition.animateFloat(
        initialValue = 0.4f, targetValue = 1f, label = "alpha",
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse)
    )
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.secondaryContainer)
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(Color(0xFF3F7D6F).copy(alpha = alpha))
        )
        Spacer(Modifier.width(8.dp))
        val notchInfo = when {
            !notchEnabled -> "sin filtro"
            earMode == NotchProcessor.NotchEarMode.DISABLE_LEFT  -> "filtro en oído derecho"
            earMode == NotchProcessor.NotchEarMode.DISABLE_RIGHT -> "filtro en oído izquierdo"
            else -> "Filtro en ${FrequencyPredictor.freqLabel(fcHz)}"
        }
        Text(
            "Ruido ${noiseType.label} • $notchInfo • ${volumeDb.roundToInt()} dB",
            fontSize   = 14.sp,
            color      = Color(0xFF3F7D6F),
            fontWeight = FontWeight.Medium
        )
    }
}

// ─── Notch global (todo el audio del dispositivo) ──────────────────────────

@Composable
internal fun GlobalNotchCard(
    enabled: Boolean,
    isSupported: Boolean,
    unsupportedMsg: String?,
    centerHz: Int,
    widthOctaves: Float,
    depthDb: Float,
    onToggle: (Boolean) -> Unit
) {
    val context=androidx.compose.ui.platform.LocalContext.current
    val audio=remember(context){context.getSystemService(android.media.AudioManager::class.java)}
    fun currentRate()=audio.getProperty(android.media.AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull()?.takeIf{it in 8000..192000}?:48000
    var rate by remember {mutableIntStateOf(currentRate())}
    DisposableEffect(audio) {
        val listener=object:android.media.AudioDeviceCallback(){
            override fun onAudioDevicesAdded(devices:Array<out android.media.AudioDeviceInfo>){rate=currentRate()}
            override fun onAudioDevicesRemoved(devices:Array<out android.media.AudioDeviceInfo>){rate=currentRate()}
        }
        audio.registerAudioDeviceCallback(listener,android.os.Handler(android.os.Looper.getMainLooper()))
        onDispose{audio.unregisterAudioDeviceCallback(listener)}
    }
    val issue=remember(centerHz,widthOctaves,depthDb,rate){
        runCatching{com.tinnomore.util.GlobalNotchDesign.create(centerHz,depthDb,widthOctaves,rate)}.exceptionOrNull()?.message
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (enabled) NotchGreenDark else MaterialTheme.colorScheme.surfaceVariant
        ),
        elevation = CardDefaults.cardElevation(0.dp)
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "Filtro en Segundo Plano",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                        color = if (enabled) Color.White else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        if (isSupported)
                            "Compatibilidad experimental con otras apps. Android y la salida de audio pueden impedir que el efecto se aplique."
                        else
                            unsupportedMsg ?: "No disponible en este dispositivo.",
                        fontSize = 14.sp,
                        color = if (enabled) Color.White.copy(alpha = 0.75f) else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = enabled,
                    onCheckedChange = onToggle,
                    enabled = isSupported && (enabled || issue==null),
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = NotchGreen
                    )
                )
            }

            Spacer(Modifier.height(12.dp))
            Text("Banda seleccionada: ${notchEdgeHz(centerHz,widthOctaves,true)}–${notchEdgeHz(centerHz,widthOctaves,false)} Hz",
                style=MaterialTheme.typography.bodyMedium,color=if(enabled) Color.White else MaterialTheme.colorScheme.onSurfaceVariant)
            issue?.let { Text(it,modifier=Modifier.padding(top=8.dp),color=if(enabled)Color.White else MaterialTheme.colorScheme.error) }
            Text("Desactiva otros ecualizadores antes de usar este filtro. Android no siempre avisa si se combinan efectos.",
                modifier=Modifier.padding(top=8.dp),style=MaterialTheme.typography.bodyMedium,
                color=if(enabled)Color.White else MaterialTheme.colorScheme.onSurfaceVariant)

            if (enabled) {
                Spacer(Modifier.height(6.dp))
                Text(
                    "Efecto solicitado al dispositivo. Su aplicación a Spotify u otra app requiere comprobarse en este teléfono.",
                    fontSize = 14.sp,
                    color = Color.White
                )
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
//  QuickAccessRow — accesos a Historial (HU-21) y Perfiles (HU-22)
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun QuickAccessRow(
    historyExpanded: Boolean,
    onHistoryToggle: () -> Unit,
    profilesExpanded: Boolean,
    onProfilesToggle: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        QuickAccessChip(
            modifier = Modifier.weight(1f),
            icon = Icons.Filled.History,
            label = "Historial",
            expanded = historyExpanded,
            onClick = onHistoryToggle
        )
        QuickAccessChip(
            modifier = Modifier.weight(1f),
            icon = Icons.Filled.Add,
            label = "Perfiles",
            expanded = profilesExpanded,
            onClick = onProfilesToggle
        )
    }
}

@Composable
internal fun QuickAccessChip(
    modifier: Modifier = Modifier,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    expanded: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (expanded) Teal700 else Teal50)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = if (expanded) Color.White else MaterialTheme.colorScheme.secondary, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = if (expanded) Color.White else MaterialTheme.colorScheme.secondary)
        Spacer(Modifier.width(4.dp))
        Icon(
            if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
            contentDescription = null,
            tint = if (expanded) Color.White else MaterialTheme.colorScheme.secondary,
            modifier = Modifier.size(16.dp)
        )
    }
}

// ─────────────────────────────────────────────────────────────────────────────
//  HistoryCard — HU-21 CA1: últimas 5 terapias con opción de activar
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun HistoryCard(sessions: List<TherapySession>, onActivate: (TherapySession) -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(1.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("Últimas terapias", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.height(8.dp))
            if (sessions.isEmpty()) {
                Text("Aún no has completado ninguna terapia.", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                sessions.forEachIndexed { i, s ->
                    if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "${FrequencyPredictor.freqLabel(s.notchFrequency)} · ${s.intensityDb.roundToInt()} dB",
                                fontSize = 14.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                "${sessionDurationLabel(s.durationSeconds)} · ${sessionDateLabel(s.timestamp)}",
                                fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        TextButton(onClick = { onActivate(s) }) { Text("Activar", color = MaterialTheme.colorScheme.secondary, fontWeight = FontWeight.SemiBold) }
                    }
                }
            }
        }
    }
}

private fun sessionDurationLabel(seconds: Int): String {
    val m = seconds / 60
    val s = seconds % 60
    return if (m > 0) "${m} min ${s}s" else "${s}s"
}

private fun sessionDateLabel(timestampMs: Long): String {
    val fmt = java.text.SimpleDateFormat("dd/MM HH:mm", java.util.Locale.getDefault())
    return fmt.format(java.util.Date(timestampMs))
}

// ─────────────────────────────────────────────────────────────────────────────
//  ProfilesCard — HU-22 CA1: perfiles guardados + opción de añadir
// ─────────────────────────────────────────────────────────────────────────────

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ProfilesCard(
    profiles: List<TherapyProfile>,
    onActivate: (TherapyProfile) -> Unit,
    onAddNew: () -> Unit,
    onEdit: (TherapyProfile) -> Unit,
    onDelete: (TherapyProfile) -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(1.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Perfiles guardados", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface)
                TextButton(onClick = onAddNew) {
                    Icon(Icons.Filled.Add, contentDescription = null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Nuevo", color = MaterialTheme.colorScheme.secondary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                }
            }
            Spacer(Modifier.height(2.dp))
            if (profiles.isEmpty()) {
                Text("No tienes perfiles guardados todavía.", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Text("Mantén presionado un perfil para editarlo o eliminarlo.", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    profiles.forEach { p ->
                        var showMenu by remember(p.id) { mutableStateOf(false) }
                        val color = runCatching { Color(android.graphics.Color.parseColor(p.colorHex)) }.getOrDefault(Teal700)
                        Box {
                            Column(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(color.copy(alpha = 0.12f))
                                    .combinedClickable(
                                        onClick = { onActivate(p) },
                                        onLongClick = { showMenu = true }
                                    )
                                    .padding(12.dp)
                                    .widthIn(min = 84.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Icon(profileIcon(p.iconKey), contentDescription = null, tint = color, modifier = Modifier.size(26.dp))
                                Spacer(Modifier.height(4.dp))
                                Text(p.name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
                                Text(FrequencyPredictor.freqLabel(p.notchFrequency), fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                                DropdownMenuItem(
                                    text = { Text("Editar") },
                                    onClick = { showMenu = false; onEdit(p) }
                                )
                                DropdownMenuItem(
                                    text = { Text("Eliminar", color = Red400) },
                                    onClick = { showMenu = false; onDelete(p) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
//  CreateProfileDialog — HU-22 CA2/CA3 (también se reutiliza para editar)
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun CreateProfileDialog(
    currentFcHz: Int,
    initialName: String = "",
    initialIconKey: String = profileIconChoices.first().first,
    initialColorHex: String = profileColorChoices.first(),
    showUpdateAudioOption: Boolean = false,
    onDismiss: () -> Unit,
    onSave: (name: String, iconKey: String, colorHex: String, updateAudio: Boolean) -> Unit
) {
    var name by remember { mutableStateOf(initialName) }
    var selectedIcon by remember { mutableStateOf(initialIconKey) }
    var selectedColor by remember { mutableStateOf(initialColorHex) }
    var updateAudio by remember { mutableStateOf(false) }
    val isEditing = initialName.isNotEmpty()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isEditing) "Editar perfil" else "Nuevo perfil de terapia") },
        text = {
            Column {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Nombre del perfil") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(14.dp))
                Text("Ícono", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    profileIconChoices.forEach { (key, icon) ->
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(if (selectedIcon == key) Teal100 else Teal50)
                                .clickable { selectedIcon = key },
                            contentAlignment = Alignment.Center
                        ) { Icon(icon, contentDescription = when (key) { "moon" -> "Luna"; "wave" -> "Ola"; "leaf" -> "Hoja"; "star" -> "Estrella"; "heart" -> "Corazón"; else -> "Cama" }, tint = Color(0xFF2E4257), modifier = Modifier.size(20.dp)) }
                    }
                }
                Spacer(Modifier.height(14.dp))
                Text("Color", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    profileColorChoices.forEach { hex ->
                        val c = Color(android.graphics.Color.parseColor(hex))
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(c)
                                .border(
                                    width = if (selectedColor == hex) 3.dp else 0.dp,
                                    color = Color.Black.copy(alpha = 0.3f),
                                    shape = CircleShape
                                )
                                .clickable { selectedColor = hex }
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (isEditing) "Frecuencia guardada: " else "Frecuencia a guardar: ", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(FrequencyPredictor.freqLabel(currentFcHz), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.secondary)
                }
                if (showUpdateAudioOption) {
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = updateAudio, onCheckedChange = { updateAudio = it })
                        Text(
                            "Actualizar también con la frecuencia, ancho e intensidad actuales de la pantalla",
                            fontSize = 14.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.clickable { updateAudio = !updateAudio }
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { if (name.isNotBlank()) onSave(name.trim(), selectedIcon, selectedColor, updateAudio) },
                enabled = name.isNotBlank()
            ) { Text("Guardar") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancelar") }
        }
    )
}

// ─────────────────────────────────────────────────────────────────────────────
//  SpectrogramToggleCard + SpectrogramCard — HU-20
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun SpectrogramToggleCard(enabled: Boolean, onToggle: (Boolean) -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = if (enabled) NotchGreenSoft else MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(1.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Filled.BarChart, contentDescription = null, tint = NotchGreenDark)
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text("Espectrograma en vivo", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface)
                Text("Muestra el audio de la terapia reaccionando en tiempo real", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(
                checked = enabled,
                onCheckedChange = onToggle,
                colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = NotchGreen)
            )
        }
    }
}

@Composable
private fun SpectrogramCard(
    fcHz: Int,
    widthOctaves: Float,
    notchEnabled: Boolean,
    isPaused: Boolean,
    sampleWindow: () -> FloatArray?
) {
    val bandCount = 28
    val fMin = 100f
    val fMax = 12000f
    val bandFreqs = remember { GoertzelSpectrum.logBands(fMin, fMax, bandCount) }
    var magnitudes by remember { mutableStateOf(FloatArray(bandCount)) }

    LaunchedEffect(isPaused) {
        while (true) {
            if (!isPaused) {
                val window = sampleWindow()
                if (window != null) {
                    magnitudes = GoertzelSpectrum.magnitudes(window, NotchProcessor.SAMPLE_RATE, bandFreqs)
                }
            }
            delay(90)
        }
    }

    val animatedMagnitudes = magnitudes.map { target ->
        val anim = remember { Animatable(0f) }
        LaunchedEffect(target) { anim.animateTo(target, animationSpec = tween(120)) }
        anim
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = InkSoft),
        elevation = CardDefaults.cardElevation(1.dp)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(110.dp)
            ) {
                val w = size.width
                val h = size.height
                val barCount = bandFreqs.size
                val gap = 3f
                val barWidth = (w - gap * (barCount - 1)) / barCount

                val logMin = log2(fMin)
                val logMax = log2(fMax)
                val halfWidth = (widthOctaves / 2f).coerceIn(0.05f, 1.5f)

                for (i in 0 until barCount) {
                    val freq = bandFreqs[i]
                    val mag = animatedMagnitudes[i].value.coerceIn(0.02f, 1f)
                    val barH = mag * h
                    val x = i * (barWidth + gap)

                    // HU-20 CA3: resalta el rango de frecuencia que está siendo inhibido
                    val octavesFromCenter = abs(log2(freq / fcHz))
                    val isInhibited = notchEnabled && octavesFromCenter <= halfWidth

                    val barColor = if (isInhibited) Amber500 else NotchGreen
                    drawRect(
                        color = barColor,
                        topLeft = Offset(x, h - barH),
                        size = androidx.compose.ui.geometry.Size(barWidth, barH)
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(Amber500))
                    Spacer(Modifier.width(4.dp))
                    Text("Frecuencia inhibida (${FrequencyPredictor.freqLabel(fcHz)})", fontSize = 14.sp, color = Color.White.copy(alpha = 0.8f))
                }
                Text("${fMin.roundToInt()} Hz – ${(fMax / 1000).roundToInt()} kHz", fontSize = 14.sp, color = Color.White.copy(alpha = 0.5f))
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
//  SessionTimerControls — HU-21 CA3: temporizador + pausar/reanudar/detener
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun SessionTimerControls(
    elapsedSeconds: Int,
    isPaused: Boolean,
    onPauseResume: () -> Unit,
    onStop: () -> Unit
) {
    val minutes = elapsedSeconds / 60
    val seconds = elapsedSeconds % 60
    val timeLabel = String.format("%02d:%02d", minutes, seconds)

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = if(com.tinnomore.ui.theme.isTinDarkTheme()) MaterialTheme.colorScheme.secondaryContainer else Teal700),
        elevation = CardDefaults.cardElevation(2.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                if (isPaused) "Pausado" else "Terapia en curso",
                fontSize = 14.sp,
                color = Color.White.copy(alpha = 0.8f),
                fontWeight = FontWeight.Medium
            )
            Spacer(Modifier.height(2.dp))
            Text(timeLabel, fontSize = 34.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                FilledIconButton(
                    onClick = onPauseResume,
                    modifier = Modifier.size(52.dp),
                    colors = IconButtonDefaults.filledIconButtonColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Icon(
                        if (isPaused) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                        contentDescription = if (isPaused) "Reanudar" else "Pausar",
                        tint = MaterialTheme.colorScheme.secondary
                    )
                }
                FilledIconButton(
                    onClick = onStop,
                    modifier = Modifier.size(52.dp),
                    colors = IconButtonDefaults.filledIconButtonColors(containerColor = Red400)
                ) {
                    Icon(Icons.Filled.Stop, contentDescription = "Detener", tint = Color.White)
                }
            }
        }
    }
}
