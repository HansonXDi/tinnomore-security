package com.tinnomore.ui.screen.patient

import android.content.Context
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tinnomore.crisis.CrisisEvent
import com.tinnomore.data.db.entity.SymptomEntry
import com.tinnomore.data.db.entity.TherapySession
import com.tinnomore.data.db.entity.User
import com.tinnomore.data.db.entity.UserRole
import com.tinnomore.progress.PatientProgress
import com.tinnomore.progress.ProgressDates
import com.tinnomore.progress.ProgressPeriod
import com.tinnomore.ui.theme.TinNoMoreTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Locale

@RunWith(AndroidJUnit4::class)
class PatientProgressUiTest {
    @get:Rule val compose = createComposeRule()

    private fun screenshot(name: String) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        File(context.getExternalFilesDir(null), name).outputStream().use {
            compose.onRoot().captureToImage().asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    @Test fun expandingCrisisShowsSpecificMetricsAndMissingLegacyDataHonestly() {
        val now = System.currentTimeMillis()
        val progress = PatientProgress.fromRecords(1, ProgressDates.history(now),
            listOf(TherapySession(1, 1, now - 1000, 4000, .2f, 125)),
            listOf(CrisisEvent("saved", 1, now, """{"intensity":6,"metrics":{"noise_dbfs":-32.5}}""",
                kind = "manual", durationMinutes = 25, sleepImpact = "Moderado"),
                CrisisEvent("legacy", 1, now - 500, "{}", kind = "manual")))
        compose.setContent { TinNoMoreTheme { PatientHistoryContent(progress, null, {}, {}) } }
        compose.onNodeWithTag("history_crisis_saved").performClick()
        compose.onNodeWithText("Ruido relativo: ${String.format(Locale.getDefault(), "%.1f dBFS", -32.5)}").assertExists()
        compose.onNodeWithText("Duración: 25 min").assertIsDisplayed()
        compose.onNodeWithText("Impacto en el sueño: Moderado").assertIsDisplayed()
        screenshot("hu07-history.png")
        compose.onNodeWithTag("patient_history").performScrollToNode(hasTestTag("history_crisis_legacy"))
        compose.onNodeWithTag("history_crisis_legacy").performClick()
        compose.onNodeWithText("Duración: No registrado").assertExists()
        compose.onNodeWithText("Impacto en el sueño: No registrado").assertExists()
    }

    @Test fun weeklyMonthlySelectionUpdatesSummaryAndSupportsSingleIntensityPoint() {
        val now = System.currentTimeMillis()
        val older = now - 12L * 86_400_000
        val user = User(1, "Paciente de prueba", "12.345.678-5", "paciente@example.com", "", UserRole.PATIENT)
        compose.setContent {
            var period by remember { mutableStateOf(ProgressPeriod.WEEK) }
            val progress = PatientProgress.fromRecords(1, ProgressDates.period(period, now),
                listOf(TherapySession(1, 1, older, 4000, .2f, 1800)),
                listOf(CrisisEvent("saved", 1, older, "{}", kind = "manual")),
                symptoms = listOf(SymptomEntry(1, 1, older, 7, null, null, null)))
            TinNoMoreTheme {
                PatientProfileContent(user, period, { period = it }, progress, null, {}, {}, {}, {}, {})
            }
        }
        compose.onNodeWithTag("patient_profile").performScrollToNode(hasTestTag("intensity_empty"))
        compose.onNodeWithTag("intensity_empty").assertIsDisplayed()
        compose.onNodeWithTag("patient_profile").performScrollToNode(hasTestTag("period_MONTH"))
        compose.onNodeWithTag("period_MONTH").performClick().assertIsSelected()
        compose.onNodeWithTag("intensity_empty").assertDoesNotExist()
        compose.onNodeWithTag("patient_profile").performScrollToNode(hasTestTag("crisis_count"))
        compose.onNode(hasText("1") and hasAnyAncestor(hasTestTag("crisis_count"))).assertExists()
        compose.onNodeWithTag("patient_profile").performScrollToNode(hasTestTag("intensity_chart"))
        compose.onNodeWithTag("intensity_chart").assertIsDisplayed()
        screenshot("hu24-profile.png")
    }
}
