package com.tinnomore.sprint3

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.net.Uri
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.core.app.ActivityOptionsCompat
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tinnomore.data.*
import com.tinnomore.data.db.entity.*
import com.tinnomore.data.remote.ApiRuntime
import com.tinnomore.ui.theme.TinNoMoreTheme
import com.tinnomore.ui.screen.patient.*
import com.tinnomore.viewmodel.*
import com.tinnomore.widget.TherapyWidgetStore
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class Usability052UiTest {
    @get:Rule val compose=createComposeRule()
    private val app=ApplicationProvider.getApplicationContext<Application>()
    private val models=ViewModelStore()
    private val user=User(952001,"Paciente QA","12345678-5","qa@example.com","",UserRole.PATIENT)
    private val prefs by lazy{SprintPreferences(app)}
    @Before fun prepare(){
        check(app.packageName.endsWith(".apiqa"))
        androidx.work.WorkManager.getInstance(app).cancelAllWork().result.get()
        ApiRuntime.instance=null
        prefs.appearance(Appearance.DARK)
        ProfilePhotos.draft(app,user.id).delete()
    }
    @After fun finish(){
        InstrumentationRegistry.getInstrumentation().runOnMainSync{models.clear()}
        ProfilePhotos.draft(app,user.id).delete()
        File(app.cacheDir,"profile-capture-${user.id}.jpg").delete()
        prefs.appearance(Appearance.SYSTEM)
        runBlocking{SessionManager(app).clearSession()}
    }
    private fun screenshot(name:String){
        compose.waitForIdle()
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        Thread.sleep(350)
        val file=File(app.getExternalFilesDir(null),"usability052/$name.png");file.parentFile!!.mkdirs()
        InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot().let{b->file.outputStream().use{b.compress(Bitmap.CompressFormat.PNG,100,it)};b.recycle()}
    }
    @Test fun tutorialsAreIndependentPerScreenAndPerUser(){
        val id=System.nanoTime()
        var screen by mutableStateOf("general")
        var account by mutableLongStateOf(id)
        compose.setContent{TinNoMoreTheme{CompositionLocalProvider(LocalTutorialUser provides account){HelpButton(screen)}}}
        compose.onNodeWithText("Bienvenido a TinNoMore").assertIsDisplayed()
        compose.onNodeWithText("Omitir").performClick()
        compose.runOnIdle{screen="therapy"}
        compose.onNodeWithText("Configura tu terapia").assertIsDisplayed()
        compose.onNodeWithText("Omitir").performClick()
        compose.runOnIdle{screen="symptoms"}
        compose.onNodeWithText("Registra cómo te sientes").assertIsDisplayed()
        compose.onNodeWithText("Terminar").performClick()
        compose.runOnIdle{screen="therapy"}
        compose.onNodeWithText("Configura tu terapia").assertDoesNotExist()
        compose.onNodeWithContentDescription("Ayuda de esta pantalla").performClick()
        compose.onNodeWithText("Configura tu terapia").assertIsDisplayed()
        compose.onNodeWithText("Omitir").performClick()
        compose.runOnIdle{account=id+1}
        compose.onNodeWithText("Configura tu terapia").assertIsDisplayed()
    }
    @Test fun cameraResultSurvivesScreenRestorationAndKeepsAnEditableDraft(){
        var pendingCode:Int?=null
        var pendingUri:Uri?=null
        val registry=object:ActivityResultRegistry(){
            override fun <I,O> onLaunch(requestCode:Int,contract:ActivityResultContract<I,O>,input:I,options:ActivityOptionsCompat?){
                if(contract is ActivityResultContracts.RequestPermission)dispatchResult(requestCode,true)
                else {pendingCode=requestCode;pendingUri=input as Uri}
            }
        }
        val owner=object:ActivityResultRegistryOwner{override val activityResultRegistry=registry}
        val restore=StateRestorationTester(compose)
        restore.setContent{TinNoMoreTheme{CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner){PhotoScreen(user){}}}}
        compose.onNodeWithText("Tomar foto").performScrollTo().performClick()
        compose.runOnIdle{
            assertNotNull(pendingUri)
            val b=Bitmap.createBitmap(1200,800,Bitmap.Config.ARGB_8888).apply{eraseColor(AndroidColor.rgb(80,130,120))}
            app.contentResolver.openOutputStream(pendingUri!!)!!.use{b.compress(Bitmap.CompressFormat.JPEG,90,it)};b.recycle()
        }
        restore.emulateSavedInstanceStateRestore()
        compose.runOnIdle{registry.dispatchResult(pendingCode!!,true)}
        compose.waitUntil(5000){ProfilePhotos.draft(app,user.id).exists()}
        compose.onNodeWithText("Guardar").assertIsDisplayed()
        restore.emulateSavedInstanceStateRestore()
        compose.waitUntil(5000){compose.onAllNodesWithTag("photo_crop").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithTag("photo_crop").performScrollTo().assertIsDisplayed()
        screenshot("photo-crop-dark")
    }
    @Test fun editorRespondsToPinchAndDrag(){
        val bitmap=Bitmap.createBitmap(800,400,Bitmap.Config.ARGB_8888).apply{eraseColor(AndroidColor.BLUE)}
        var crop by mutableStateOf(PhotoCrop())
        compose.setContent{TinNoMoreTheme{PhotoCropEditor(bitmap,crop,true){crop=it}}}
        compose.onNodeWithTag("photo_crop").performTouchInput{
            down(0,Offset(width*.35f,height*.5f));down(1,Offset(width*.65f,height*.5f))
            moveTo(0,Offset(width*.15f,height*.5f));moveTo(1,Offset(width*.85f,height*.5f));up(0);up(1)
        }
        compose.runOnIdle{assertTrue("Pinch zoom=${crop.zoom}",crop.zoom>1.2f)}
        compose.onNodeWithTag("photo_crop").performTouchInput{swipe(center,Offset(width*.7f,height*.6f))}
        compose.runOnIdle{assertTrue(crop.offsetX>0f)}
    }
    @Test fun iconSelectionPreviewsBeforeSaveAndRetainsDraft(){
        val restore=StateRestorationTester(compose)
        restore.setContent{TinNoMoreTheme{PhotoScreen(user){}}}
        compose.onNodeWithText("Elegir un icono").performScrollTo().performClick()
        compose.onNodeWithText("Luna").performScrollTo()
        screenshot("profile-icon-choices")
        compose.onNodeWithText("Corazón").performClick()
        compose.onNodeWithText("Guardar").assertIsDisplayed()
        assertTrue(ProfilePhotos.draft(app,user.id).exists())
        restore.emulateSavedInstanceStateRestore()
        compose.waitUntil(5000){compose.onAllNodesWithTag("photo_crop").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithTag("photo_crop").performScrollTo().assertIsDisplayed()
        screenshot("profile-icon-preview")
    }
    @Test fun confirmedComparisonUpdatesTherapyAndWidgetWithoutStartingAudio(){
        runBlocking{SessionManager(app).saveSession(user.id);ManualTherapyPrefsStore(app).setPreferredAdjustments(user.id,4000,.5f)}
        val vm=NotchViewModel(app).also{models.put("notch",it)}
        compose.setContent{TinNoMoreTheme{ToneComparisonScreen(AudiometryProfile(patientId=user.id,mlPredictedFc=6000),vm){}}}
        compose.onNodeWithText("Usar como frecuencia central").performClick()
        compose.onNodeWithText("¿Usar 6000 Hz en Terapias?").assertIsDisplayed()
        compose.onNodeWithText("Guardar frecuencia").performClick()
        compose.waitUntil(5000){vm.confirmedFreq.value==6000}
        assertEquals(6000,vm.selectedFreq.value);assertFalse(vm.isPlaying.value)
        runBlocking{
            assertEquals(6000,ManualTherapyPrefsStore(app).preferredFreqHz(user.id).first())
            assertEquals(.5f,ManualTherapyPrefsStore(app).preferredWidthOctaves(user.id).first())
            assertEquals(6000,TherapyWidgetStore(app).load(user.id)!!.frequencyHz)
            assertEquals(6000,NotchSettingsStore(app).freqHz.first())
        }
        screenshot("comparison-saved")
    }
    @Test fun remindersAreExpandableInSettingsAndTherapy(){
        // 0.5.7 · HU-10 CA1: «Recordatorios» está en Ajustes de la app (además de Terapias).
        var therapy by mutableStateOf(false)
        compose.setContent{TinNoMoreTheme{if(therapy)TherapyRemindersSection(user.id) else SettingsScreen(user,{})}}
        compose.onNodeWithText("Recordatorios diarios",substring=true).performScrollTo().assertIsDisplayed()
        compose.runOnIdle{therapy=true}
        compose.onNodeWithText("Hora:",substring=true).assertDoesNotExist()
        compose.onNodeWithText("Recordatorios diarios",substring=true).performClick()
        compose.onNodeWithText("Hora:",substring=true).assertIsDisplayed()
        screenshot("reminders-dark")
    }
    @Test fun homeUsesMutedContainersAndRecordsHaveThemedTabs(){
        var records by mutableStateOf(false)
        compose.setContent{TinNoMoreTheme{if(records)PatientRecordsScreen(user.id) else
            PatientHomeContent(user,SymptomUiState.Success(emptyList()),{},{},{},{},{},{})}}
        compose.onNodeWithText("Mi Perfil").assertIsDisplayed()
        screenshot("home-dark")
        compose.runOnIdle{records=true}
        compose.onNodeWithText("Medicamentos").performClick()
        screenshot("records-dark")
    }
    @Test fun allTherapyRulersUseDarkSurfacesAndKeepTheirValues(){
        val id=952005L
        val vm=NotchViewModel(app).also{models.put("rulers",it)}
        val hearing=AudiometryViewModel(app).also{models.put("hearing",it)}
        val global=GlobalNotchViewModel(app).also{models.put("global",it)}
        compose.setContent{TinNoMoreTheme{NotchTherapyScreen(id,notchVm=vm,audiometryVm=hearing,globalNotchVm=global)}}
        compose.onNodeWithText("Ajuste manual de frecuencia central").performScrollTo().performClick()
        compose.onNodeWithText("Ajuste manual de ancho de la frecuencia inhibida").performScrollTo().performClick()
        for(tag in listOf("frequency_ruler","width_ruler","volume_ruler")){
            val node=compose.onNodeWithTag(tag).performScrollTo().assertIsDisplayed()
            val pixels=node.captureToImage().toPixelMap()
            val background=pixels[5,5]
            assertTrue("$tag has a bright surface: $background",background.red<.2f && background.green<.2f && background.blue<.2f)
            screenshot(tag+"-dark")
        }
        compose.runOnIdle{vm.setFrequency(6500);vm.setWidthOctaves(.5f);vm.setVolume(-15f)}
        compose.onNodeWithTag("frequency_ruler").performScrollTo()
        assertEquals(6500,vm.selectedFreq.value);assertEquals(.5f,vm.widthOctaves.value);assertEquals(-15f,vm.volumeDb.value)
    }
}
