package com.tinnomore.ui.screen.patient

import com.tinnomore.ui.components.AppTopBar


import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.TrendingDown
import androidx.compose.material.icons.automirrored.filled.TrendingFlat
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tinnomore.data.db.entity.SymptomEntry
import com.tinnomore.data.db.entity.User
import com.tinnomore.viewmodel.SymptomUiState
import com.tinnomore.viewmodel.SymptomViewModel
import java.text.SimpleDateFormat
import java.util.*

// ─── Colores ──────────────────────────────────────────────────────────────────
// 0.5.9 (MD3): colores de marca del tema en vez de tonos sueltos.
private val HomePrimary = com.tinnomore.ui.theme.BrandAzulHondo
private val HomeTeal    = com.tinnomore.ui.theme.BrandSalviaTexto

// ─── Pantalla principal del paciente ─────────────────────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PatientHomeScreen(
    user: User?,
    onCrisisClick: () -> Unit,
    onSymptomsClick: () -> Unit,
    onAudiometryClick: () -> Unit,
    onLogout: () -> Unit,
    vm: SymptomViewModel = viewModel(),
    onProfile: () -> Unit = {},
    onHistory: () -> Unit = {},
    onSettings: () -> Unit = {}
) {
    val patientId = user?.id ?: 0L
    val uiState by vm.uiState.collectAsState()

    LaunchedEffect(patientId) { vm.loadSymptoms(patientId) }

    PatientHomeContent(user,uiState,onSymptomsClick,onAudiometryClick,onLogout,onProfile,onHistory,onSettings)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PatientHomeContent(user: User?,uiState: SymptomUiState,
    onSymptomsClick: () -> Unit,onAudiometryClick: () -> Unit,onLogout: () -> Unit,
    onProfile: () -> Unit,onHistory: () -> Unit,onSettings: () -> Unit) {

    Scaffold(
        topBar = {
            AppTopBar(
                title = { Text("TinNoMore") },
                actions = {
                    IconButton(onClick=onSettings) { Icon(Icons.Default.Settings,"Ajustes",tint=Color.White) }
                    IconButton(onClick = onLogout) {
                        Icon(Icons.Default.Logout, "Cerrar sesión", tint = Color.White)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor    = HomePrimary,
                    titleContentColor = Color.White
                )
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 20.dp)
        ) {

            // ── Saludo ─────────────────────────────────────────────────────
            val firstName = user?.name?.split(" ")?.firstOrNull() ?: "Paciente"
            val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
            val greeting = when {
                hour < 12 -> "¡Buenos días"
                hour < 20 -> "¡Buenas tardes"
                else      -> "¡Buenas noches"
            }
            Text(
                text       = "$greeting, $firstName!",
                style      = MaterialTheme.typography.headlineLarge,
                color      = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text     = "¿Cómo te encuentras hoy?",
                style    = MaterialTheme.typography.bodyLarge,
                color    = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 24.dp)
            )

            HomeCardPair(
                first={ FeatureCard(it,Icons.Default.Person,"Mi Perfil","Tu progreso y tus datos",HomePrimary,onProfile) },
                second={ FeatureCard(it,Icons.Default.History,"Historial","Terapias y crisis",HomeTeal,onHistory) }
            )
            Spacer(Modifier.height(16.dp))

            // ── Resumen últimos 7 días ────────────────────────────────────
            SevenDaySummaryCard(uiState = uiState)

            Spacer(modifier = Modifier.height(16.dp))

            // ── Accesos rápidos ────────────────────────────────────────────
            HomeCardPair(first={ cardModifier ->
                FeatureCard(
                    modifier  = cardModifier,
                    icon      = Icons.Default.EditNote,
                    title     = "Síntomas",
                    subtitle  = "Registra tu estado diario",
                    color     = HomePrimary,
                    onClick   = onSymptomsClick
                )
            },second={ cardModifier ->
                FeatureCard(
                    modifier  = cardModifier,
                    icon      = Icons.Default.HearingDisabled,
                    title     = "Audiometría",
                    subtitle  = "Configura tu terapia",
                    color     = HomeTeal,
                    onClick   = onAudiometryClick
                )
            })

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

// ─── Tarjeta resumen 7 días ───────────────────────────────────────────────────

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun SevenDaySummaryCard(uiState: SymptomUiState) {
    val sevenDaysAgo = System.currentTimeMillis() - 7 * 24 * 3_600_000L

    Card(
        modifier  = Modifier.fillMaxWidth(),
        elevation = CardDefaults.cardElevation(3.dp),
        colors    = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {

            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Default.BarChart,
                    contentDescription = null,
                    tint     = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    "Últimos 7 días",
                    style = MaterialTheme.typography.titleMedium
                )
            }

            Spacer(Modifier.height(12.dp))

            when (uiState) {
                is SymptomUiState.Loading -> {
                    Box(Modifier.fillMaxWidth().height(80.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(modifier = Modifier.size(28.dp))
                    }
                }

                is SymptomUiState.Success -> {
                    val recent = uiState.symptoms.filter { it.timestamp >= sevenDaysAgo }

                    if (recent.isEmpty()) {
                        Box(
                            Modifier.fillMaxWidth().height(72.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                "Sin registros en los últimos 7 días",
                                color    = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 14.sp
                            )
                        }
                    } else {
                        val avgIntensity = recent.map { it.intensity }.average()
                        val maxIntensity = recent.maxOf { it.intensity }
                        val avgSleep     = recent.mapNotNull { it.sleepImpact }.let {
                            if (it.isEmpty()) null else it.average()
                        }
                        val avgConc      = recent.mapNotNull { it.concentrationImpact }.let {
                            if (it.isEmpty()) null else it.average()
                        }

                        // Stats row
                        FlowRow(
                            modifier              = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp,Alignment.CenterHorizontally),
                            verticalArrangement   = Arrangement.spacedBy(12.dp)
                        ) {
                            StatPill(
                                label = "Registros",
                                value = "${recent.size}",
                                icon  = Icons.Default.EditNote,
                                color = MaterialTheme.colorScheme.primary
                            )
                            StatPill(
                                label = "Intensidad media",
                                value = "%.1f".format(avgIntensity),
                                icon  = Icons.Default.ShowChart,
                                color = intensityColor(avgIntensity.toFloat())
                            )
                            StatPill(
                                label = "Pico",
                                value = "$maxIntensity",
                                icon  = Icons.Default.Warning,
                                color = intensityColor(maxIntensity.toFloat())
                            )
                        }

                        Spacer(Modifier.height(12.dp))

                        // Mini bar chart (last 7 calendar days)
                        WeekBarChart(symptoms = recent)

                        // 0.5.9: evolución frente a la semana anterior (días 8 a 14).
                        val fourteenDaysAgo = sevenDaysAgo - 7 * 24 * 3_600_000L
                        val previous = uiState.symptoms.filter { it.timestamp in fourteenDaysAgo until sevenDaysAgo }
                        if (previous.isNotEmpty()) {
                            Spacer(Modifier.height(12.dp))
                            WeekTrendRow(current = avgIntensity, previous = previous.map { it.intensity }.average())
                        }

                        // Optional sleep / concentration
                        if (avgSleep != null || avgConc != null) {
                            Spacer(Modifier.height(10.dp))
                            Column(
                                modifier              = Modifier.fillMaxWidth(),
                                verticalArrangement   = Arrangement.spacedBy(8.dp)
                            ) {
                                avgSleep?.let {
                                    ImpactChip(
                                        modifier = Modifier.fillMaxWidth(),
                                        label    = "Sueño",
                                        value    = "%.1f".format(it),
                                        icon     = Icons.Default.Bedtime
                                    )
                                }
                                avgConc?.let {
                                    ImpactChip(
                                        modifier = Modifier.fillMaxWidth(),
                                        label    = "Concentración",
                                        value    = "%.1f".format(it),
                                        icon     = Icons.Default.Psychology
                                    )
                                }
                            }
                        }
                    }
                }

                is SymptomUiState.Error -> {
                    Text(
                        "No se pudieron cargar los síntomas",
                        color    = MaterialTheme.colorScheme.error,
                        fontSize = 14.sp
                    )
                }
            }
        }
    }
}

// ─── Tendencia semanal (0.5.9) ───────────────────────────────────────────────

/** Compara la intensidad media de esta semana con la anterior; el texto no depende solo del color. */
@Composable
private fun WeekTrendRow(current: Double, previous: Double) {
    val delta = current - previous
    val (icon, text, color) = when {
        kotlin.math.abs(delta) < 0.3 -> Triple(Icons.AutoMirrored.Filled.TrendingFlat,
            "Igual que la semana anterior (%.1f)".format(previous), MaterialTheme.colorScheme.onSurfaceVariant)
        delta < 0 -> Triple(Icons.AutoMirrored.Filled.TrendingDown,
            "Bajó %.1f puntos respecto de la semana anterior".format(-delta), MaterialTheme.colorScheme.secondary)
        else -> Triple(Icons.AutoMirrored.Filled.TrendingUp,
            "Subió %.1f puntos respecto de la semana anterior".format(delta), Color(0xFFB86E2C))
    }
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}

// ─── Mini gráfico de barras por día ──────────────────────────────────────────

@Composable
private fun WeekBarChart(symptoms: List<SymptomEntry>) {
    val today = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0);      set(Calendar.MILLISECOND, 0)
    }

    // Build last 7 days: (dayLabel, avgIntensity or null)
    val days = (6 downTo 0).map { daysBack ->
        val cal = today.clone() as Calendar
        cal.add(Calendar.DAY_OF_YEAR, -daysBack)
        val start = cal.timeInMillis
        val end   = start + 24 * 3_600_000L - 1

        val dayFmt = SimpleDateFormat("EE", Locale("es")).format(cal.time)
            .replaceFirstChar { it.uppercase() }.take(2)

        val entries = symptoms.filter { it.timestamp in start..end }
        val avg     = if (entries.isEmpty()) null else entries.map { it.intensity }.average().toFloat()
        Pair(dayFmt, avg)
    }

    val maxBar = 10f
    val barMaxHeight = 52.dp

    Row(
        modifier              = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment     = Alignment.Bottom
    ) {
        days.forEach { (label, avg) ->
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Bottom,
                modifier = Modifier.weight(1f)
            ) {
                if (avg != null) {
                    val fraction = (avg / maxBar).coerceIn(0f, 1f)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.55f)
                            .height(barMaxHeight * fraction)
                            .clip(RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp))
                            .background(intensityColor(avg))
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.55f)
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                    )
                }
                Spacer(Modifier.height(3.dp))
                Text(label, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

// ─── Componentes pequeños ─────────────────────────────────────────────────────

@Composable
private fun StatPill(label: String, value: String, icon: ImageVector, color: Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(18.dp))
        Text(value, style = MaterialTheme.typography.titleLarge, color = color)
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ImpactChip(modifier: Modifier, label: String, value: String, icon: ImageVector) {
    Surface(
        modifier = modifier,
        color    = MaterialTheme.colorScheme.secondaryContainer,
        shape    = MaterialTheme.shapes.small
    ) {
        Row(
            modifier          = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("$label: $value/10", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
        }
    }
}

private fun intensityColor(intensity: Float): Color = when {
    intensity <= 3f -> Color(0xFF3F7D6F)
    intensity <= 6f -> Color(0xFFB86E2C)
    else            -> Color(0xFFB3544C)
}

// ─── FeatureCard ─────────────────────────────────────────────────────────────

/** Keep paired heights equal without capping text; enlarged text gets the full row. */
@Composable
private fun HomeCardPair(first: @Composable (Modifier) -> Unit,second: @Composable (Modifier) -> Unit) {
    val fontScale=LocalDensity.current.fontScale
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if(maxWidth<300.dp || fontScale>=1.3f) {
            Column(verticalArrangement=Arrangement.spacedBy(12.dp)) {
                first(Modifier.fillMaxWidth())
                second(Modifier.fillMaxWidth())
            }
        } else {
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min),horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                first(Modifier.weight(1f).fillMaxHeight())
                second(Modifier.weight(1f).fillMaxHeight())
            }
        }
    }
}

@Composable
fun FeatureCard(
    modifier: Modifier,
    icon: ImageVector,
    title: String,
    subtitle: String,
    color: Color,
    onClick: () -> Unit
) {
    Card(
        onClick   = onClick,
        modifier  = modifier.heightIn(min=136.dp),
        colors    = CardDefaults.cardColors(containerColor = if(com.tinnomore.ui.theme.isTinDarkTheme()) {
            if(color == HomeTeal) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.primaryContainer
        } else color),
        elevation = CardDefaults.cardElevation(4.dp)
    ) {
        Column(
            modifier            = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center
        ) {
            Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(28.dp))
            Spacer(modifier = Modifier.height(8.dp))
            Text(title,color=Color.White,fontWeight=FontWeight.Bold,style=MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Text(subtitle,color=Color.White.copy(alpha=0.95f),style=MaterialTheme.typography.bodyMedium)
        }
    }
}
