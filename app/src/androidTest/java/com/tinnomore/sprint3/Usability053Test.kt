package com.tinnomore.sprint3

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.*
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.core.app.ActivityOptionsCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModelStore
import androidx.navigation.NavHostController
import androidx.navigation.compose.*
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tinnomore.data.*
import com.tinnomore.data.db.AppDatabase
import com.tinnomore.data.db.entity.*
import com.tinnomore.data.remote.ApiRuntime
import com.tinnomore.service.TherapyPlaybackService
import com.tinnomore.ui.navigation.helpComposable
import com.tinnomore.ui.screen.patient.NotchTherapyMiniPlayer
import com.tinnomore.ui.theme.TinNoMoreTheme
import com.tinnomore.viewmodel.NotchViewModel
import com.tinnomore.widget.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

@RunWith(AndroidJUnit4::class)
class Usability053Test {
    @get:Rule val compose=createComposeRule()
    private val app=ApplicationProvider.getApplicationContext<Application>()
    private val db=AppDatabase.getDatabase(app)
    private val models=ViewModelStore()
    private lateinit var user:User
    private val owned=mutableListOf<File>()
    private val prefs by lazy { SprintPreferences(app) }
    @Before fun setup()=runBlocking {
        check(app.packageName.endsWith(".apiqa"))
        androidx.work.WorkManager.getInstance(app).cancelAllWork().result.get()
        ApiRuntime.instance=null
        val seed=System.nanoTime()
        val candidate=User(name="Prueba 053",rut="qa-$seed",email="qa-$seed@example.com",password="",role=UserRole.PATIENT)
        user=candidate.copy(id=db.userDao().insert(candidate))
        SessionManager(app).saveSession(user.id)
        prefs.appearance(Appearance.DARK)
    }
    @After fun cleanup()=runBlocking {
        withContext(Dispatchers.Main){TherapyPlaybackService.stopForLogout(app);models.clear()}
        delay(200)
        SessionManager(app).clearSession()
        ProfilePhotos.draft(app,user.id).delete()
        owned.forEach{it.delete()}
        db.userDao().delete(user)
        prefs.appearance(Appearance.SYSTEM)
    }
    private fun screenshot(name:String) {
        compose.waitForIdle()
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        Thread.sleep(400) // Android window transitions run outside the Compose test clock.
        val f=File(app.getExternalFilesDir(null),"usability053/$name.png");f.parentFile!!.mkdirs()
        InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot().let{image->f.outputStream().use{image.compress(Bitmap.CompressFormat.PNG,100,it)};image.recycle()}
    }
    private fun wave(seconds:Int=12):File {
        val rate=8000;val count=rate*seconds;val data=ByteBuffer.allocate(44+count*2).order(ByteOrder.LITTLE_ENDIAN)
        data.put("RIFF".toByteArray()).putInt(36+count*2).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
            .putInt(rate).putInt(rate*2).putShort(2).putShort(16).put("data".toByteArray()).putInt(count*2)
        repeat(count){data.putShort(if(it%2==0) 2 else -2)}
        return File(app.cacheDir,"Canción de prueba-Notch-1000Hz-12345678.wav").also{it.writeBytes(data.array());owned.add(it)}
    }
    private suspend fun playback(predicate:(TherapyPlaybackSnapshot)->Boolean)=withTimeout(15000){TherapyPlaybackState.state.first(predicate)}

    @Test fun loginAndPhotoOnlyOpenHelpWhenQuestionIsPressed() {
        var screen by mutableStateOf("login")
        val restore=StateRestorationTester(compose)
        restore.setContent{TinNoMoreTheme{CompositionLocalProvider(LocalTutorialUser provides user.id){HelpButton(screen)}}}
        for((key,title) in listOf("login" to "Accede a tu cuenta","photo" to "Cambia tu foto")){
            compose.runOnIdle{screen=key}
            compose.onNodeWithText(title).assertDoesNotExist()
            compose.onNodeWithContentDescription("Ayuda de esta pantalla").performClick()
            compose.onNodeWithText(title).assertIsDisplayed()
            compose.onNodeWithText("Omitir").assertDoesNotExist()
            compose.onNodeWithText("Terminar").performClick()
            restore.emulateSavedInstanceStateRestore()
            compose.onNodeWithText(title).assertDoesNotExist()
        }
    }
    @Test fun omitExistsOnlyBeforeTheFinalStep() {
        compose.setContent{TinNoMoreTheme{TutorialDialog("therapy"){}}}
        compose.onNodeWithText("Omitir").assertIsDisplayed()
        compose.onNodeWithText("Siguiente").performClick()
        compose.onNodeWithText("Omitir").assertIsDisplayed()
        compose.onNodeWithText("Siguiente").performClick()
        compose.onNodeWithText("Omitir").assertDoesNotExist()
        compose.onNodeWithText("Terminar").assertIsDisplayed()
    }
    @Test fun profileHelpDoesNotRepeatAcrossNavigationOrRestoration() {
        lateinit var nav:NavHostController
        val restore=StateRestorationTester(compose)
        restore.setContent{TinNoMoreTheme{CompositionLocalProvider(LocalTutorialUser provides user.id){
            nav=rememberNavController()
            NavHost(nav,startDestination="profile"){
                helpComposable("profile"){HelpButton()}
                helpComposable("edit_profile"){HelpButton()}
                helpComposable("photo"){HelpButton()}
            }
        }}}
        compose.waitUntil(5000){compose.onAllNodesWithText("Tu perfil y reportes").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithText("Terminar").performClick()
        compose.runOnIdle{nav.navigate("edit_profile")}
        compose.waitUntil(5000){compose.onAllNodesWithText("Actualiza tus datos").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithText("Terminar").performClick()
        compose.runOnIdle{nav.popBackStack()}
        compose.onNodeWithText("Tu perfil y reportes").assertDoesNotExist()
        compose.runOnIdle{nav.navigate("photo")}
        compose.onNodeWithText("Cambia tu foto").assertDoesNotExist()
        compose.runOnIdle{nav.popBackStack()}
        restore.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("Tu perfil y reportes").assertDoesNotExist()
        compose.onNodeWithContentDescription("Ayuda de esta pantalla").performClick()
        compose.onNodeWithText("Tu perfil y reportes").assertIsDisplayed()
    }
    @Test fun cropOnlyOffersSaveAndDiscard() {
        val draft=ProfilePhotos.draft(app,user.id);draft.parentFile!!.mkdirs()
        draft.outputStream().use{ProfileIcon.HEART.bitmap().compress(Bitmap.CompressFormat.JPEG,90,it)}
        compose.setContent{TinNoMoreTheme{CompositionLocalProvider(LocalTutorialUser provides user.id){PhotoScreen(user){}}}}
        compose.waitUntil(5000){compose.onAllNodesWithTag("photo_crop").fetchSemanticsNodes().isNotEmpty()}
        for(text in listOf("Alejar","Acercar","Tomar foto","Elegir de la galería","Elegir un icono","Borrar foto y usar inicial")) compose.onNodeWithText(text).assertDoesNotExist()
        compose.onNodeWithText("Guardar").assertIsDisplayed()
        compose.onNodeWithText("Cancelar").assertIsDisplayed()
        screenshot("crop-only-save-discard")
        compose.onNodeWithText("Cancelar").performClick()
        compose.onNodeWithText("Tomar foto").assertIsDisplayed()
        assertFalse(draft.exists())
    }
    @Test fun successfulFrequencySaveReturnsToHearingAfterAcknowledgement() {
        var returned by mutableStateOf(false)
        val vm=NotchViewModel(app).also{models.put("notch",it)}
        compose.setContent{TinNoMoreTheme{if(returned)Text("Pantalla de Audición") else ToneComparisonScreen(AudiometryProfile(patientId=user.id,mlPredictedFc=6000),vm){returned=true}}}
        compose.onNodeWithText("Usar como frecuencia central").performClick()
        compose.onNodeWithText("Guardar frecuencia").performClick()
        compose.waitUntil(5000){compose.onAllNodesWithText("Frecuencia guardada").fetchSemanticsNodes().isNotEmpty()}
        screenshot("frequency-saved")
        compose.onNodeWithText("Volver a Audición").performClick()
        compose.onNodeWithText("Pantalla de Audición").assertIsDisplayed()
        assertEquals(6000,vm.confirmedFreq.value);assertFalse(TherapyPlaybackState.state.value.playing)
    }
    @Test fun selectionShowsOriginalNameAndSavedAudioUsesNamedSuffix() {
        val input=File(app.cacheDir,"Mi música original.wav").also{wave(3).copyTo(it,true);owned.add(it)}
        val uri=FileProvider.getUriForFile(app,"${app.packageName}.provider",input)
        val registry=object:ActivityResultRegistry(){override fun <I,O> onLaunch(code:Int,contract:ActivityResultContract<I,O>,input:I,options:ActivityOptionsCompat?){dispatchResult(code,uri)}}
        val owner=object:ActivityResultRegistryOwner{override val activityResultRegistry=registry}
        compose.setContent{TinNoMoreTheme{CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner){CustomAudioScreen(user.id,1000,1f){}}}}
        compose.onNodeWithText("Seleccionar MP3 o WAV").performClick()
        compose.waitUntil(5000){compose.onAllNodesWithTag("selected_audio_name").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithTag("selected_audio_name").assertTextEquals("Archivo seleccionado: Mi música original.wav")
        // 0.5.7 · HU-16 CA1: el filtro se aplica solo al elegir el archivo.
        compose.waitUntil(15000){compose.onAllNodesWithText("Escuchar audio modificado").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithText("Guardar").performScrollTo().performClick()
        compose.waitUntil(5000){compose.onAllNodesWithText("Audio guardado").fetchSemanticsNodes().isNotEmpty()}
        val saved=File(app.filesDir,"custom_audio/${user.id}").listFiles()!!.single{it.extension=="wav"}
        owned.add(saved)
        assertTrue(saved.name.matches(Regex("Mi música original-Notch-1000Hz-[0-9a-f]{8}\\.wav")))
        screenshot("named-custom-audio")
    }
    @Test fun sharedPlayerSurvivesScreenExitAndHandlesPauseResumeAndStop()=runBlocking {
        var editor by mutableStateOf(true)
        compose.setContent{TinNoMoreTheme{Column{
            if(editor) Text("Editor de audio") else Text("Otra pantalla")
            NotchTherapyMiniPlayer(user.id,Modifier.fillMaxWidth())
        }}}
        val originalConfig=TherapyAudioConfig(user.id,4000,.5f,-18f)
        TherapyWidgetStore(app).save(originalConfig)
        val input=wave()
        TherapyPlaybackService.playCustom(app,user.id,input,1000)
        val started=playback{it.playing&&it.customTitle!=null}
        assertEquals(0f,started.config!!.volumeDb)
        // The editor may discard its working file without interrupting the service-owned copy.
        input.delete();compose.runOnIdle{editor=false}
        compose.onNodeWithTag("therapy_mini_player").assertIsDisplayed()
        compose.onNodeWithText("Canción de prueba-Notch-1000Hz-12345678").assertIsDisplayed()
        compose.onNodeWithContentDescription("Pausar").performClick()
        val paused=playback{it.paused};delay(1300)
        assertEquals(paused.elapsedSeconds,TherapyPlaybackState.state.value.elapsedSeconds)
        screenshot("shared-player-on-another-screen")
        compose.onNodeWithContentDescription("Reanudar").performClick()
        playback{it.playing&&!it.paused}
        assertEquals(originalConfig,TherapyWidgetStore(app).load(user.id))
        compose.onNodeWithContentDescription("Detener").performClick()
        playback{!it.playing&&!it.generating}
        assertTrue(File(app.cacheDir,"custom_playback").listFiles().orEmpty().isEmpty())
        assertTrue(db.therapySessionDao().getRecentForPatient(user.id).first().isEmpty())
    }
    @Test fun customAudioEndsOnceAndLogoutStopsIt()=runBlocking {
        compose.setContent{Text("Playback QA")}
        TherapyPlaybackService.playCustom(app,user.id,wave(2),1000)
        playback{it.playing};playback{!it.playing&&!it.generating}
        TherapyPlaybackService.playCustom(app,user.id,wave(),1000)
        playback{it.playing}
        SessionManager(app).clearSession()
        playback{!it.playing&&!it.generating}
        assertTrue(File(app.cacheDir,"custom_playback").listFiles().orEmpty().isEmpty())
        try {TherapyPlaybackService.playCustom(app,user.id,wave(),1000);fail("Cannot start for signed-out patient")}catch(_:IllegalArgumentException){}
    }
}
