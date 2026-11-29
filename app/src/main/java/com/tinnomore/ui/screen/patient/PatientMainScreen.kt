package com.tinnomore.ui.screen.patient

import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tinnomore.data.db.entity.User
import com.tinnomore.util.NotchProcessor
import com.tinnomore.viewmodel.NotchViewModel

// ─── Pestañas del paciente ────────────────────────────────────────────────────

enum class PatientTab {
    HOME, AUDIOMETRY, NOTCH, SYMPTOMS
}

private data class TabInfo(
    val tab: PatientTab,
    val icon: ImageVector,
    val label: String
)

private val LEFT_TABS = listOf(
    TabInfo(PatientTab.HOME,      Icons.Default.Home,           "Inicio"),
    TabInfo(PatientTab.AUDIOMETRY, Icons.Default.HearingDisabled, "Audición")
)

private val RIGHT_TABS = listOf(
    TabInfo(PatientTab.NOTCH,    Icons.Default.MusicNote, "Terapias"),
    TabInfo(PatientTab.SYMPTOMS, Icons.Default.EditNote,  "Síntomas")
)

// ─── Pantalla principal del paciente ─────────────────────────────────────────

/**
 * v0.2: reemplaza PatientHomeScreen.
 * Contiene una barra de navegación inferior con 5 elementos:
 *   Síntomas · Audición · (CRISIS) · Notch · Ajustes
 *
 * El botón de Crisis (centro) es circular, rojo y más grande.
 * Al pulsarlo navega hacia CrisisScreen vía (onCrisisClick).
 */
@Composable
fun PatientMainScreen(
    user: User?,
    onCrisisClick: () -> Unit,
    onLogout: () -> Unit,
    initialNoiseType: NotchProcessor.NoiseType? = null,
    openTherapy: Boolean = false,
    onProfile: () -> Unit = {},
    onHistory: () -> Unit = {},
    onSettings: () -> Unit = {}
) {
    val patientId = user?.id ?: 0L
    var selectedTab by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(PatientTab.HOME) }

    // Hoisteado acá (en vez de dejar que NotchTherapyScreen lo cree con su
    // propio viewModel() por defecto) para poder mostrar el mini-reproductor
    // persistente más abajo usando exactamente la misma instancia/estado.
    val notchVm: NotchViewModel = viewModel()
    LaunchedEffect(patientId) { if(patientId>0) notchVm.setPatient(patientId) }
    val notchIsPlaying by notchVm.isPlaying.collectAsState()

    // Cuando una pantalla hija (p. ej. el test de audiometría guiado) pide
    // modo inmersivo, ocultamos nuestra propia barra inferior personalizada.
    var immersiveMode by remember { mutableStateOf(false) }

    // El mini-reproductor de terapia se oculta en modo inmersivo (la
    // audiometría guiada ocupa toda la pantalla) aunque la terapia siga
    // técnicamente activa de fondo.
    val showMiniPlayer = notchIsPlaying && !immersiveMode

    // Si venimos de CrisisScreen con una recomendación, cambiar a Notch y pasar el tipo
    LaunchedEffect(initialNoiseType,openTherapy) {
        if (initialNoiseType != null || openTherapy) {
            selectedTab = PatientTab.NOTCH
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            // Reserva el espacio de la barra de navegación del sistema para
            // que nuestra barra inferior personalizada nunca quede tapada
            // por ella (el resto de la pantalla sigue en edge-to-edge, así
            // las topbars pueden extender su color bajo la barra de estado).
            // En modo inmersivo (p. ej. el test de audiometría guiado) la
            // barra de sistema está oculta, así que no reservamos ese espacio.
            .then(if (immersiveMode) Modifier else Modifier.navigationBarsPadding())
    ) {

        // ── Contenido de la pestaña activa ────────────────────────────────
        // Padding inferior para que el contenido no quede tapado por la barra
        // (y, si hay una terapia activa, tampoco por el mini-reproductor).
        Box(
            modifier = Modifier.fillMaxWidth().weight(1f)
        ) {
            AnimatedContent(
                targetState = selectedTab,
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "tab_content"
            ) { tab ->
                CompositionLocalProvider(com.tinnomore.sprint3.LocalScreenHelp provides when(tab) {
                    PatientTab.HOME -> "general"
                    PatientTab.AUDIOMETRY -> "audiometry"
                    PatientTab.NOTCH -> "therapy"
                    PatientTab.SYMPTOMS -> "symptoms"
                }) {
                when (tab) {
                    PatientTab.HOME       -> PatientHomeScreen(
                        user             = user,
                        onCrisisClick    = onCrisisClick,
                        onSymptomsClick  = { selectedTab = PatientTab.SYMPTOMS },
                        onAudiometryClick = { selectedTab = PatientTab.AUDIOMETRY },
                        onLogout         = onLogout,
                        onProfile        = onProfile,
                        onHistory        = onHistory,
                        onSettings       = onSettings
                    )
                    PatientTab.SYMPTOMS   -> PatientRecordsScreen(patientId = patientId)
                    PatientTab.AUDIOMETRY -> AudiometryScreen(
                        patientId = patientId,
                        onBack = {},
                        notchVm = notchVm,
                        onImmersiveModeChange = { immersiveMode = it }
                    )
                    PatientTab.NOTCH      -> NotchTherapyScreen(
                        patientId = patientId,
                        initialNoiseType = initialNoiseType,
                        notchVm = notchVm
                    )
                }
            }
        }

        }
        // ── Mini-reproductor persistente de terapia (estilo reproductor de
        //    música): anclado justo encima de la barra inferior, visible en
        //    cualquier pestaña mientras la terapia siga activa (reproduciendo
        //    o en pausa) — sólo desaparece cuando se detiene de verdad.
        // Se llama siempre (no dentro de un `if`) para que su propia
        // AnimatedVisibility pueda animar la salida al detener la terapia.
        com.tinnomore.crisis.CrisisOpeningObserver(patientId,showPrompt=!immersiveMode)
        NotchTherapyMiniPlayer(
            patientId = patientId,
            visible = !immersiveMode,
            modifier = Modifier.fillMaxWidth()
        )

        // ── Barra de navegación inferior personalizada ────────────────────
        // Oculta durante el modo inmersivo (test de audiometría guiado).
        if (!immersiveMode) {
            PatientBottomBar(
                modifier     = Modifier.fillMaxWidth(),
                selectedTab  = selectedTab,
                onTabSelect  = { selectedTab = it },
                onCrisisClick = onCrisisClick
            )
        }
    }
}

// ─── Barra inferior personalizada ────────────────────────────────────────────

/** Content measures its own height so large text never covers the screen above. */
@Composable
private fun PatientBottomBar(
    modifier: Modifier = Modifier,
    selectedTab: PatientTab,
    onTabSelect: (PatientTab) -> Unit,
    onCrisisClick: () -> Unit
) {
    // 0.5.8 (MD3): elevación tonal en lugar de sombra.
    Surface(modifier.fillMaxWidth(),tonalElevation=3.dp) {
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min),verticalAlignment=Alignment.CenterVertically) {
            LEFT_TABS.forEach { info ->
                BottomNavItem(Modifier.weight(1f),info.icon,info.label,selectedTab==info.tab) { onTabSelect(info.tab) }
            }
            Column(Modifier.weight(1f).fillMaxHeight().clickable(role=Role.Button,onClickLabel="Abrir modo crisis",onClick=onCrisisClick).padding(vertical=8.dp),
                horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center) {
                Surface(shape=CircleShape,color=Color(0xFFB3261E)) {
                    Box(Modifier.size(48.dp),contentAlignment=Alignment.Center) {
                        Icon(Icons.Default.Warning,null,tint=Color.White,modifier=Modifier.size(28.dp))
                    }
                }
                Text("Crisis",color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.labelMedium,
                    fontWeight=FontWeight.Bold,modifier=Modifier.padding(top=4.dp))
            }
            RIGHT_TABS.forEach { info ->
                BottomNavItem(Modifier.weight(1f),info.icon,info.label,selectedTab==info.tab) { onTabSelect(info.tab) }
            }
        }
    }
}

@Composable
private fun BottomNavItem(modifier: Modifier,icon: ImageVector,label: String,selected: Boolean,onClick: ()->Unit) {
    val color=if(selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    // 0.5.8 (MD3/TalkBack): se anuncia como pestaña y si está seleccionada.
    Column(modifier.fillMaxHeight().heightIn(min=80.dp).selectable(selected=selected,role=Role.Tab,onClick=onClick).padding(horizontal=2.dp,vertical=8.dp),
        horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center) {
        Surface(shape=CircleShape,color=if(selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent) {
            Icon(icon,null,tint=color,modifier=Modifier.padding(horizontal=12.dp,vertical=4.dp).size(24.dp))
        }
        Text(label,color=color,style=MaterialTheme.typography.labelMedium,
            textAlign=androidx.compose.ui.text.style.TextAlign.Center,
            fontWeight=if(selected) FontWeight.Bold else FontWeight.Medium,modifier=Modifier.padding(top=4.dp))
    }
}
