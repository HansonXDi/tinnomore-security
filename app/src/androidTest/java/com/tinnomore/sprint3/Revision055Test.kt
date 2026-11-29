package com.tinnomore.sprint3

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tinnomore.data.SessionManager
import com.tinnomore.data.db.AppDatabase
import com.tinnomore.data.db.entity.*
import com.tinnomore.data.remote.ApiRuntime
import com.tinnomore.progress.*
import com.tinnomore.service.TherapyPlaybackService
import com.tinnomore.ui.screen.patient.PatientProfileContent
import com.tinnomore.ui.screen.patient.GlobalNotchCard
import com.tinnomore.ui.theme.TinNoMoreTheme
import com.tinnomore.widget.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class Revision055Test {
    @get:Rule val compose=createComposeRule()
    private val app=ApplicationProvider.getApplicationContext<Application>()
    private val db=AppDatabase.getDatabase(app)
    private lateinit var user:User
    private val owned=mutableListOf<File>()
    private val models=androidx.lifecycle.ViewModelStore()
    @Before fun setup()=runBlocking {
        check(app.packageName.endsWith(".apiqa"))
        androidx.work.WorkManager.getInstance(app).cancelAllWork().result.get()
        ApiRuntime.instance=null
        val seed=System.nanoTime()
        val candidate=User(name="Prueba de interfaz",rut="qa-$seed",email="qa-$seed@example.com",password="",role=UserRole.PATIENT)
        user=candidate.copy(id=db.userDao().insert(candidate))
        SessionManager(app).saveSession(user.id)
        SprintPreferences(app).appearance(Appearance.SYSTEM)
    }
    @After fun cleanup()=runBlocking {
        withContext(Dispatchers.Main){TherapyPlaybackService.stopForLogout(app);models.clear()}
        delay(200)
        SessionManager(app).clearSession()
        owned.forEach{it.delete()}
        db.userDao().delete(user)
        ApiRuntime.instance=null
        SprintPreferences(app).appearance(Appearance.SYSTEM)
    }
    private fun screenshot(name:String) {
        compose.waitForIdle();InstrumentationRegistry.getInstrumentation().waitForIdleSync();Thread.sleep(350)
        val f=File(app.getExternalFilesDir(null),"revision055/$name.png");f.parentFile!!.mkdirs()
        InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot().let{b->f.outputStream().use{b.compress(Bitmap.CompressFormat.PNG,100,it)};b.recycle()}
    }
    private fun report(count:Int)=PatientReport(user,ReportPeriod(LocalDate.now().minusDays(1),LocalDate.now()),"Prueba local",
        (0 until count).map{SymptomEntry(patientId=user.id,timestamp=System.currentTimeMillis()-it*60000,intensity=5,durationMinutes=10,sleepImpact=2,concentrationImpact=3)})
    private fun owned(file:File):File {owned.add(file);file.parentFile?.mkdirs();return file}
    private fun wave():File {
        val rate=8000;val count=rate*30;val data=ByteBuffer.allocate(44+count*2).order(ByteOrder.LITTLE_ENDIAN)
        data.put("RIFF".toByteArray()).putInt(36+count*2).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
            .putInt(rate).putInt(rate*2).putShort(2).putShort(16).put("data".toByteArray()).putInt(count*2)
        repeat(count){data.putShort(if(it%2==0)2 else -2)}
        return owned(File(app.filesDir,"custom_audio/${user.id}/Mi canción-Notch-1000Hz-12345678.wav")).also{it.writeBytes(data.array())}
    }
    @Test fun pdfOpensAndNavigatesInsideApp()=runBlocking<Unit> {
        val file=owned(ReportFiles.create(app,report(85),true))
        var showing by mutableStateOf(true)
        compose.setContent{TinNoMoreTheme{if(showing)ReportViewer(file){showing=false}else Text("Visor cerrado")}}
        compose.waitUntil(10000){compose.onAllNodesWithTag("report_pdf").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithTag("report_page").assertTextContains("Página 1",substring=true)
        screenshot("reporte-pdf")
        compose.onNodeWithText("Siguiente").performClick()
        compose.onNodeWithTag("report_page").assertTextContains("Página 2",substring=true)
        compose.onNodeWithText("Acercar").performClick()
        compose.onNodeWithText("Cerrar").performClick()
        compose.onNodeWithText("Visor cerrado").assertIsDisplayed()
    }
    @Test fun csvHistoryOnlyShowsCurrentAccountsFiles()=runBlocking {
        val file=owned(ReportFiles.create(app,report(1),false))
        val other=owned(File(app.filesDir,"reports/${user.id+900000}/Ajeno.csv")).also{it.writeText("dato\nprivado")}
        assertEquals(listOf(file),ReportFiles.saved(app,user.id))
        try{ReportFiles.saved(app,user.id+900000);fail("Another account must be refused")}catch(_:IllegalArgumentException){}
        compose.setContent{TinNoMoreTheme{ReportHistoryDialog(user.id){}}}
        compose.waitUntil(5000){compose.onAllNodesWithText(ReportFiles.label(file)).fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithText("Ajeno",substring=true).assertDoesNotExist()
        compose.onNodeWithText(ReportFiles.label(file)).performClick()
        compose.waitUntil(5000){compose.onAllNodesWithTag("report_csv").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithText("nombre: ${user.name}").assertIsDisplayed()
        screenshot("reporte-csv")
        assertTrue(other.exists())
    }
    @Test fun libraryOptionsControlContrastWithoutInterruptingArticle() {
        compose.setContent{TinNoMoreTheme{LibraryScreen{}}}
        compose.onNodeWithText("Aprende a tu ritmo").assertIsDisplayed()
        screenshot("biblioteca")
        compose.onNodeWithText("Entender lo que escuchas").performClick()
        compose.onNodeWithText("Alto contraste").assertDoesNotExist()
        compose.onNodeWithTag("reading_options").performClick()
        compose.onNodeWithTag("reading_contrast").performClick()
        compose.onNodeWithTag("reading_contrast").assertIsOn()
        compose.onNodeWithText("A+").performClick()
        compose.onNodeWithText("Listo").performClick()
        compose.onNodeWithText("Entender lo que escuchas").assertIsDisplayed()
        screenshot("lectura-contraste")
        compose.onNodeWithTag("reading_options").performClick()
        compose.onNodeWithTag("reading_contrast").assertIsOn()
    }
    @Test fun deletingPlayingAudioStopsOnlyThatSavedCopyAndCancelKeepsIt()=runBlocking<Unit> {
        val file=wave()
        val original=owned(File(app.cacheDir,"original-sin-modificar-${user.id}.wav")).also{file.copyTo(it,overwrite=true)}
        TherapyWidgetStore(app).save(TherapyAudioConfig(user.id,1000))
        compose.setContent{TinNoMoreTheme{CustomAudioScreen(user.id,1000,1f){}}}
        compose.onNodeWithText("Borrar").performScrollTo().performClick()
        compose.onNodeWithText("Cancelar").performClick()
        assertTrue(file.exists())
        compose.onNodeWithText("Reproducir").performScrollTo().performClick()
        withTimeout(15000){TherapyPlaybackState.state.first{it.playing&&it.customTitle==file.nameWithoutExtension}}
        compose.onNodeWithText("Borrar").performScrollTo().performClick()
        screenshot("borrar-audio")
        compose.onNodeWithText("Borrar audio").performClick()
        compose.waitUntil(10000){!file.exists()}
        withTimeout(10000){TherapyPlaybackState.state.first{!it.playing&&!it.generating&&it.customTitle==null}}
        assertTrue(original.exists())
        compose.onNodeWithText("Aún no guardaste audios personalizados.").performScrollTo().assertIsDisplayed()
    }
    @Test fun deletingAudioRejectsOtherAccountsAndFilesOutsideLibrary()=runBlocking {
        val outside=owned(File(app.cacheDir,"outside-${user.id}.wav")).also{it.writeText("preserve")}
        try{CustomAudio.deleteSaved(app,user.id,outside);fail("Outside library")}catch(_:IllegalArgumentException){}
        val own=wave()
        try{CustomAudio.deleteSaved(app,user.id+1,own);fail("Another user")}catch(_:IllegalArgumentException){}
        assertTrue(outside.exists());assertTrue(own.exists())
    }
    @Test fun profileAndAvatarHaveSeparateActions() {
        var edit=0;var photo=0
        val progress=PatientProgress(ProgressWindow(System.currentTimeMillis()-86400000,System.currentTimeMillis()))
        compose.setContent{TinNoMoreTheme{PatientProfileContent(user,ProgressPeriod.WEEK,{},progress,null,{}, {},{edit++},{},{},{photo++})}}
        compose.onNodeWithTag("profile_photo").performClick()
        compose.runOnIdle{assertEquals(1,photo);assertEquals(0,edit)}
        compose.onNodeWithText(user.name).performClick()
        compose.runOnIdle{assertEquals(1,edit)}
        compose.onNodeWithTag("change_photo").performClick()
        compose.runOnIdle{assertEquals(2,photo);assertEquals(1,edit)}
    }
    @Test fun specialistNoticesHelpIsManual() {
        compose.setContent{TinNoMoreTheme{CompositionLocalProvider(LocalTutorialUser provides user.id){HelpButton("specialist_notices")}}}
        compose.onNodeWithText("Solicitudes de pacientes").assertDoesNotExist()
        compose.onNodeWithContentDescription("Ayuda de esta pantalla").performClick()
        compose.onNodeWithText("Solicitudes de pacientes").assertIsDisplayed()
        compose.onNodeWithText("Omitir").assertDoesNotExist()
    }
    @Test fun specialistSearchStaysAtTopAndProfileOpensEditor() {
        val vm=com.tinnomore.viewmodel.SpecialistViewModel(app)
        models.put("specialist",vm)
        var edits=0;var photos=0
        compose.setContent{TinNoMoreTheme{
            com.tinnomore.ui.screen.specialist.SpecialistHomeScreen(user.copy(role=UserRole.SPECIALIST),{},vm,onPhoto={photos++},onEdit={edits++})
        }}
        val search=compose.onNodeWithText("Buscar paciente por nombre, RUT o correo").fetchSemanticsNode().boundsInRoot
        val profile=compose.onNodeWithText(user.name).fetchSemanticsNode().boundsInRoot
        assertTrue(search.top<profile.top)
        compose.onNodeWithText(user.name).performClick()
        compose.runOnIdle{assertEquals(1,edits)}
        compose.onNodeWithText("Cambiar foto").performClick()
        compose.runOnIdle{assertEquals(1,photos)}
        screenshot("especialista")
    }
    @Test fun incompatibleBandIsExplainedBeforeEnablingAnd12000IsNotAnEdgeLimit() {
        var center by mutableIntStateOf(8000);var width by mutableFloatStateOf(3f);var toggles=0
        compose.setContent{TinNoMoreTheme{GlobalNotchCard(false,true,null,center,width,-24f){toggles++}}}
        compose.onNode(isToggleable()).assertIsNotEnabled()
        compose.onNodeWithText("supera el rango",substring=true).assertIsDisplayed()
        screenshot("limite-filtro")
        compose.runOnIdle{center=12000}
        compose.onNode(isToggleable()).assertIsNotEnabled()
        compose.runOnIdle{center=8000;width=1.5f}
        compose.onNode(isToggleable()).assertIsEnabled().performClick()
        compose.runOnIdle{assertEquals(1,toggles)}
    }
    @Test fun profilePhotosAcceptJpegPngAndRejectFormatAndOversizedInput()=runBlocking {
        for(format in listOf(Bitmap.CompressFormat.JPEG,Bitmap.CompressFormat.PNG)) {
            val file=owned(File(app.cacheDir,"photo-${user.id}-${format}.img"))
            Bitmap.createBitmap(100,80,Bitmap.Config.ARGB_8888).let{b->b.eraseColor(android.graphics.Color.BLUE);file.outputStream().use{b.compress(format,90,it)};b.recycle()}
            ProfilePhotos.load(app,Uri.fromFile(file)).let{assertEquals(100,it.width);it.recycle()}
        }
        val invalid=owned(File(app.cacheDir,"invalid-${user.id}.jpg")).also{it.writeText("not an image")}
        try{ProfilePhotos.load(app,Uri.fromFile(invalid));fail("Invalid file")}catch(e:IllegalArgumentException){assertTrue(e.message!!.contains("JPEG o PNG"))}
        val gif=owned(File(app.cacheDir,"unsupported-${user.id}.jpg")).also{it.writeBytes(android.util.Base64.decode("R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAIBRAA7",android.util.Base64.DEFAULT))}
        try{ProfilePhotos.load(app,Uri.fromFile(gif));fail("Renaming a GIF must not bypass format validation")}catch(e:IllegalArgumentException){assertTrue(e.message!!.contains("JPEG o PNG"))}
        val large=owned(File(app.cacheDir,"large-${user.id}.png"))
        RandomAccessFile(large,"rw").use{it.setLength(31L*1024*1024)}
        try{ProfilePhotos.load(app,Uri.fromFile(large));fail("Oversized file")}catch(e:IllegalArgumentException){assertTrue(e.message!!.contains("30 MB"))}
    }
}
