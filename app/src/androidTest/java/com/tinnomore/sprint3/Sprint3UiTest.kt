package com.tinnomore.sprint3

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkManager
import com.tinnomore.data.SessionManager
import com.tinnomore.data.AudiometryPromptStore
import com.tinnomore.data.db.AppDatabase
import com.tinnomore.data.db.entity.*
import com.tinnomore.data.remote.ApiRuntime
import com.tinnomore.ui.screen.patient.AudiometryScreen
import com.tinnomore.ui.screen.patient.SettingsScreen
import com.tinnomore.ui.screen.patient.NotchTherapyScreen
import com.tinnomore.ui.theme.TinNoMoreTheme
import com.tinnomore.viewmodel.*
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class Sprint3UiTest {
    @get:Rule val compose=createComposeRule()
    private val app=ApplicationProvider.getApplicationContext<Application>()
    private val models=ViewModelStore()
    private val prefs by lazy{SprintPreferences(app)}
    @Before fun prepare(){
        check(app.packageName.endsWith(".apiqa"))
        WorkManager.getInstance(app).cancelAllWork().result.get()
        ApiRuntime.instance=null
        prefs.appearance(Appearance.LIGHT)
    }
    @After fun finish(){InstrumentationRegistry.getInstrumentation().runOnMainSync{models.clear()};prefs.appearance(Appearance.SYSTEM);runBlocking{SessionManager(app).clearSession()}}
    private fun screenshot(name:String){
        compose.waitForIdle()
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        Thread.sleep(350) // Wait for the platform dialog/window fade before the visual artifact.
        val file=File(app.getExternalFilesDir(null),"sprint3-evidence/$name.png");file.parentFile!!.mkdirs()
        InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot().let{b->file.outputStream().use{b.compress(Bitmap.CompressFormat.PNG,100,it)};b.recycle()}
    }
    @Test fun appearanceChangesImmediatelyFromSettings(){
        val user=User(930001,"Paciente de prueba","12345678-5","qa@example.com","",UserRole.PATIENT)
        var color:Color?=null
        compose.setContent{TinNoMoreTheme {color=MaterialTheme.colorScheme.background;SettingsScreen(user,{},showBackButton=true)}}
        compose.onNodeWithText("Apariencia: Modo claro").performScrollTo().performClick()
        compose.onNodeWithText("Modo oscuro").performClick()
        compose.waitUntil(5000){color==Color.Black}
        compose.onNodeWithText("Apariencia: Modo oscuro").assertExists()
        screenshot("settings-dark")
        assertEquals(Appearance.DARK,SprintPreferences(app).appearance())
    }
    @Test fun libraryArticleHasReadableControlsAndContextualHelp(){
        compose.setContent{TinNoMoreTheme {LibraryScreen{}}}
        compose.onNodeWithText("Entender lo que escuchas").performClick()
        compose.onNodeWithText("A+").performClick()
        compose.onNodeWithText("Alto contraste").assertIsDisplayed()
        compose.onNodeWithText("A−").assertIsDisplayed()
        compose.onNodeWithContentDescription("Ayuda de esta pantalla").performClick()
        compose.onNodeWithText("Lectura a tu medida").assertIsDisplayed()
        compose.onNodeWithText("Terminar").performClick()
        screenshot("library-reader")
    }
    @Test fun skippedTutorialStaysCompletedOnReentry(){
        val id=System.nanoTime()
        var mounted by mutableStateOf(true)
        compose.setContent{TinNoMoreTheme{if(mounted)FirstUseTutorial(id)}}
        compose.onNodeWithText("Bienvenido a TinNoMore").assertIsDisplayed()
        compose.onNodeWithText("Omitir").performClick()
        assertTrue(SprintPreferences(app).tutorialDone(id))
        compose.runOnIdle{mounted=false};compose.waitForIdle();compose.runOnIdle{mounted=true}
        compose.onNodeWithText("Bienvenido a TinNoMore").assertDoesNotExist()
    }
    @Test fun comparisonRequiresAudiogramThenOffersPersistentOptOutAfterSave() {
        val id=runBlocking{AppDatabase.getDatabase(app).userDao().insert(User(name="QA comparación",rut="12345678-5",email="compare-${System.nanoTime()}@example.com",password="unused",role=UserRole.PATIENT))}
        runBlocking{SessionManager(app).saveSession(id);AudiometryPromptStore(app).markPrompted(id)}
        val vm=AudiometryViewModel(app).also{models.put("hearing",it)}
        val test=AudiometryTestViewModel(app).also{models.put("guided",it)}
        compose.setContent{TinNoMoreTheme{AudiometryScreen(id,{},vm=vm,testVm=test)}}
        compose.onNodeWithText("Comparar con mi tinnitus").performClick()
        compose.onNodeWithText("Necesitas ingresar una audiometría para generar el pitido").assertIsDisplayed()
        compose.onNodeWithText("Cerrar").performClick()
        compose.runOnIdle{vm.selectEar("LEFT");vm.saveAndPredict(id)}
        compose.waitUntil(15000){vm.savedEvent.value!=null}
        compose.onNodeWithText("¿Comparar con tu tinnitus?").assertIsDisplayed()
        screenshot("comparison-prompt")
        compose.onNodeWithText("No volver a preguntar").performClick()
        assertFalse(SprintPreferences(app).askComparison(id))
        compose.runOnIdle{vm.setThreshold(4000,45);vm.saveAndPredict(id)}
        compose.waitUntil(15000){vm.savedProfile.value?.channelData?.contains("45")==true}
        compose.onNodeWithText("¿Comparar con tu tinnitus?").assertDoesNotExist()
    }
    @Test fun therapyDarkKeepsControlsReadable(){
        val id=930002L
        prefs.appearance(Appearance.DARK)
        runBlocking{com.tinnomore.data.ManualTherapyPrefsStore(app).setPreferredAdjustments(id,4000,1f)}
        val vm=NotchViewModel(app).also{models.put("notch",it)}
        val hearing=AudiometryViewModel(app).also{models.put("hearing",it)}
        val global=GlobalNotchViewModel(app).also{models.put("global",it)}
        compose.setContent{TinNoMoreTheme{NotchTherapyScreen(id,audiometryVm=hearing,notchVm=vm,globalNotchVm=global)}}
        compose.onNodeWithText("Ajuste manual de frecuencia central").performScrollTo().performClick()
        compose.onNodeWithTag("therapy_frequency_input").performScrollTo()
        screenshot("therapy-dark")
        compose.onNodeWithTag("save_therapy_adjustments").assertIsDisplayed()
    }
    @Test fun comparisonStartsOnlyOnTapAndStopsAfterQuickRestart(){
        val profile=AudiometryProfile(patientId=930003,affectedEar="LEFT",mlPredictedFc=4000)
        compose.setContent{TinNoMoreTheme{ToneComparisonScreen(profile){}}}
        compose.onNodeWithText("Reproducir pitido").assertIsDisplayed().performClick()
        compose.onNodeWithText("Detener pitido").performClick()
        compose.onNodeWithText("Reproducir pitido").performClick()
        // Restart waits for the previous AudioTrack to release on the audio dispatcher.
        compose.waitUntil(3000){compose.onAllNodesWithText("Detener pitido").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithText("Detener pitido").assertIsDisplayed()
        screenshot("comparison-tone")
        compose.onNodeWithText("Detener pitido").performClick()
        compose.onNodeWithText("Reproducir pitido").assertIsDisplayed()
    }
}
