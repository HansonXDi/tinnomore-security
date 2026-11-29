package com.tinnomore.ui.screen.patient

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tinnomore.crisis.CrisisDatabase
import com.tinnomore.data.db.AppDatabase
import com.tinnomore.progress.PatientProgress
import com.tinnomore.progress.PatientProgressRepository
import com.tinnomore.progress.ProgressDates
import com.tinnomore.progress.ProgressPeriod
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal data class ProgressUiState(val progress: PatientProgress? = null, val error: String? = null)

@OptIn(ExperimentalCoroutinesApi::class)
@Composable
internal fun rememberProgressState(patientId: Long, period: ProgressPeriod? = null, retry: Int = 0): State<ProgressUiState> {
    val context = LocalContext.current.applicationContext
    val repository = remember(context) {
        val db = AppDatabase.getDatabase(context)
        PatientProgressRepository(db.therapySessionDao(), CrisisDatabase.get(context).dao(),
            db.crisisRecordDao(), db.symptomDao())
    }
    val updates = remember(repository, patientId, period, retry) {
        // Recomputed on lifecycle restart and every minute while visible, including midnight/DST.
        flow {
            while (true) {
                val now = System.currentTimeMillis()
                emit(if (period == null) ProgressDates.history(now) else ProgressDates.period(period, now))
                delay(60_000)
            }
        }.flatMapLatest { repository.watch(patientId, it) }
            .map { ProgressUiState(progress = it) }
            .catch { emit(ProgressUiState(error = "No se pudieron cargar tus registros. Intenta nuevamente.")) }
    }
    return updates.collectAsStateWithLifecycle(initialValue = ProgressUiState())
}

internal fun progressDate(timestamp: Long): String = DateTimeFormatter
    .ofPattern("d MMM yyyy · HH:mm", Locale.forLanguageTag("es-CL"))
    .format(Instant.ofEpochMilli(timestamp).atZone(ZoneId.systemDefault()))

internal fun elapsedTherapy(seconds: Long): String {
    val value = seconds.coerceAtLeast(0)
    val hours = value / 3600
    val minutes = value % 3600 / 60
    val remainingSeconds = value % 60
    return when {
        hours > 0 -> "$hours h $minutes min"
        minutes > 0 -> "$minutes min $remainingSeconds s"
        else -> "$remainingSeconds s"
    }
}
