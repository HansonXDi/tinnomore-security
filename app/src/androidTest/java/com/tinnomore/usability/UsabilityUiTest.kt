package com.tinnomore.usability

import android.app.Application
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso.closeSoftKeyboard
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkManager
import com.tinnomore.data.ManualTherapyPrefsStore
import com.tinnomore.crisis.*
import com.tinnomore.ui.components.DiscreteRatingSlider
import com.tinnomore.ui.screen.patient.NotchTherapyScreen
import com.tinnomore.ui.theme.TinNoMoreTheme
import com.tinnomore.viewmodel.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.assertEquals
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class UsabilityUiTest {
    @get:Rule val compose=createComposeRule()
    private val app=ApplicationProvider.getApplicationContext<Application>()
    private val models=ViewModelStore()
    @Before fun prepare() {
        check(app.packageName.endsWith(".apiqa"))
        WorkManager.getInstance(app).cancelAllWork().result.get()
    }
    @After fun clear() { InstrumentationRegistry.getInstrumentation().runOnMainSync { models.clear() } }
    @Test fun ratingNineWorksBySliderAndAccessibleButtons() {
        compose.setContent {
            TinNoMoreTheme {
                var value by remember { mutableIntStateOf(5) }
                DiscreteRatingSlider(value,{ value=it },"Intensidad")
            }
        }
        for(tick in 0..10) {
            compose.onNodeWithContentDescription("Intensidad").performSemanticsAction(SemanticsActions.SetProgress) { it(tick.toFloat()) }
            compose.onNodeWithText("$tick / 10").assertIsDisplayed()
        }
        compose.onNodeWithContentDescription("Disminuir Intensidad").performClick()
        compose.onNodeWithText("9 / 10").assertIsDisplayed()
        screenshot("slider-nueve-v042.png")
        compose.onNodeWithContentDescription("Aumentar Intensidad").performClick()
        compose.onNodeWithText("10 / 10").assertIsDisplayed()
    }
    @Test fun therapySaveRemainsVisibleAndPersistsExactFrequencyWithDoubleFontSize() {
        val patient=System.nanoTime().ushr(1)
        val notch=NotchViewModel(app).also { models.put("notch",it) }
        val hearing=AudiometryViewModel(app).also { models.put("hearing",it) }
        val global=GlobalNotchViewModel(app).also { models.put("global",it) }
        compose.setContent {
            val density=LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density,2f)) {
                TinNoMoreTheme { NotchTherapyScreen(patient,audiometryVm=hearing,notchVm=notch,globalNotchVm=global) }
            }
        }
        compose.onNodeWithText("Ajuste manual de frecuencia central").performScrollTo().performClick()
        compose.onNodeWithTag("save_therapy_adjustments").assertIsDisplayed()
        compose.onNodeWithTag("therapy_frequency_input").performScrollTo().performTextReplacement("9000")
        closeSoftKeyboard()
        compose.onNodeWithTag("save_therapy_adjustments").assertIsDisplayed().assertIsEnabled()
        screenshot("terapia-guardar-v042.png")
        compose.onNodeWithTag("save_therapy_adjustments").performClick()
        compose.waitUntil(10000) { notch.confirmedFreq.value==9000 }
        assertEquals(9000,runBlocking { ManualTherapyPrefsStore(app).preferredFreqHz(patient).first() })
        compose.onNodeWithTag("therapy_frequency_input").performTextReplacement("9")
        closeSoftKeyboard()
        compose.onNodeWithTag("save_therapy_adjustments").assertIsNotEnabled()
        assertEquals(9000,runBlocking { ManualTherapyPrefsStore(app).preferredFreqHz(patient).first() })
    }
    @Test fun crisisHistoryDisplaysActualReceiptAndVerificationSeparately() {
        val patient=System.nanoTime().ushr(1)
        val eid=java.util.UUID.randomUUID().toString()
        val now=System.currentTimeMillis()
        val dao=CrisisDatabase.get(app).dao()
        runBlocking {
            dao.insert(CrisisEvent(eid,patient,now,"""{"kind":"manual","intensity":9,"metrics":{}}""",synced=true,
                kind="manual",durationMinutes=20,sleepImpact="Leve",serverConfirmedAtMs=now-5000,serverVerifiedAtMs=now))
            dao.saveState(CrisisPatientState(patient,lastConfirmedAtMs=now-5000,lastVerifiedAtMs=now,status="Historial consultado en el servidor."))
        }
        compose.setContent { TinNoMoreTheme { CrisisQuickScreen(patient,{}, {}) } }
        compose.onNodeWithText("Historial").performScrollTo().performClick()
        compose.onNodeWithText("Estado de envío").assertIsDisplayed()
        compose.onNodeWithText("Ver comprobante técnico").performScrollTo().performClick()
        compose.onNodeWithText("Identificador del registro\n$eid").performScrollTo().assertIsDisplayed()
        screenshot("crisis-comprobante-v042.png")
    }
    private fun screenshot(name: String) {
        File(app.getExternalFilesDir(null),name).outputStream().use { output ->
            InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
                .compress(android.graphics.Bitmap.CompressFormat.PNG,100,output)
        }
    }
}
