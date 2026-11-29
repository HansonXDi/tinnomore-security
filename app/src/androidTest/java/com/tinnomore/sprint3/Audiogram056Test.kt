package com.tinnomore.sprint3

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tinnomore.data.SessionManager
import com.tinnomore.data.db.AppDatabase
import com.tinnomore.data.db.entity.User
import com.tinnomore.data.db.entity.UserRole
import com.tinnomore.data.remote.ApiRuntime
import com.tinnomore.ui.theme.TinNoMoreTheme
import com.tinnomore.viewmodel.AudiometryViewModel
import com.tinnomore.viewmodel.ServerAnalysisState
import kotlinx.coroutines.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File
import java.io.RandomAccessFile
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class Audiogram056Test {
    @get:Rule val compose=createComposeRule()
    private val app=ApplicationProvider.getApplicationContext<Application>()
    private val db=AppDatabase.getDatabase(app)
    private lateinit var user:User
    private val owned=mutableListOf<File>()
    private val expected=listOf(10,15,20,30,60,40)
    private val axes=AudiogramCalibration(62f/624,32f/649,606f/624,572f/649,250,8000,-10,100)
    @Before fun setup()=runBlocking {
        check(app.packageName.endsWith(".apiqa"));ApiRuntime.instance=null
        androidx.work.WorkManager.getInstance(app).cancelAllWork().result.get()
        val id=System.nanoTime();val candidate=User(name="Prueba de audiometría",rut="qa-$id",email="qa-$id@example.com",password="",role=UserRole.PATIENT)
        user=candidate.copy(id=db.userDao().insert(candidate));SessionManager(app).saveSession(user.id)
    }
    @After fun cleanup()=runBlocking {SessionManager(app).clearSession();owned.forEach{it.delete()};db.userDao().delete(user);ApiRuntime.instance=null}
    private fun asset(name:String):File=File(app.cacheDir,"qa056-$name").also {f->owned+=f;InstrumentationRegistry.getInstrumentation().context.assets.open("hu14/$name").use{input->f.outputStream().use{input.copyTo(it)}}}
    private fun screenshot(name:String) {
        compose.waitForIdle();Thread.sleep(300)
        val f=File(app.getExternalFilesDir(null),"revision056/$name.png");f.parentFile!!.mkdirs()
        InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot().let{b->f.outputStream().use{b.compress(Bitmap.CompressFormat.PNG,100,it)};b.recycle()}
    }
    @Test fun guidedReadingHandlesColoursConnectionsAndActualDbScale()=runBlocking<Unit> {
        for((name,ear,bottom) in listOf(Triple("azul-oscuro-formato-calibrado","LEFT",100),Triple("azul-brillante-mismo-formato","LEFT",100),Triple("rojo-mismo-formato","RIGHT",100),Triple("azul-con-linea-continua","LEFT",100),Triple("eje-real-hasta-120db","LEFT",120))) {
            val result=AudiogramImporter.read(app,Uri.fromFile(asset("$name.png")),ear,axes.copy(bottomDb=bottom))
            assertEquals(6,result.values.size)
            expected.zip(result.values.values).forEach{(a,b)->assertTrue("$name: $a vs $b",abs(a-b)<=2)}
        }
        assertNull(db.audiometryDao().getLatestForPatient(user.id))
    }
    @Test fun readsOriginalPlotInSuppliedNotebookFigure()=runBlocking<Unit> {
        val result=AudiogramImporter.read(app,Uri.fromFile(asset("ejemplo-cuaderno.png")),"LEFT",AudiogramCalibration(65f/1325,79f/395,310f/1325,343f/395,125,8000,-10,120))
        assertEquals(6,result.values.size)
        listOf(20,15,10,15,15,35).zip(result.values.values).forEach{(a,b)->assertTrue("Notebook $a vs $b",abs(a-b)<=4)}
    }
    /** 0.5.7 · Lectura automática (OCR ML Kit + cuadrícula), sin ubicar ejes a mano. */
    @Test fun automaticReadingWithoutCalibration057()=runBlocking<Unit> {
        for((name,ear) in listOf("azul-oscuro-formato-calibrado" to "LEFT","rojo-mismo-formato" to "RIGHT","eje-real-hasta-120db" to "LEFT","azul-con-linea-continua" to "LEFT")) {
            val result=AudiogramImporter.read(app,Uri.fromFile(asset("$name.png")),ear)
            assertEquals("$name: ${result.values}",6,result.values.size)
            expected.zip(AudiogramAxes.frequencies.map{result.values[it]!!}).forEach{(a,b)->assertEquals("$name",a,b)}
            assertNotNull(result.projection);assertNotNull(result.previewPath)
        }
        assertNull(db.audiometryDao().getLatestForPatient(user.id))
    }
    /** 0.5.7 · Otros formatos: WebP y PDF se decodifican y se leen igual que PNG. */
    @Test fun webpAndPdfAreAccepted057()=runBlocking<Unit> {
        val png=AudiogramImporter.load(app,Uri.fromFile(asset("azul-con-linea-continua.png")))
        val webp=File(app.cacheDir,"qa057.webp").also{owned+=it}
        webp.outputStream().use{png.compress(Bitmap.CompressFormat.WEBP_LOSSLESS,100,it)}
        val pdf=File(app.cacheDir,"qa057.pdf").also{owned+=it}
        android.graphics.pdf.PdfDocument().apply {
            val page=startPage(android.graphics.pdf.PdfDocument.PageInfo.Builder(png.width,png.height,1).create())
            page.canvas.drawBitmap(png,0f,0f,null);finishPage(page)
            pdf.outputStream().use{writeTo(it)};close()
        }
        png.recycle()
        for(f in listOf(webp,pdf)) {
            val result=AudiogramImporter.read(app,Uri.fromFile(f),"LEFT")
            expected.zip(AudiogramAxes.frequencies.map{result.values[it]!!}).forEach{(a,b)->assertTrue("${f.name}: $a vs $b",abs(a-b)<=5)}
        }
    }
    @Test fun rejectsUnrelatedImageEvenWithManuallyProvidedAxes()=runBlocking<Unit> {
        try{AudiogramImporter.read(app,Uri.fromFile(asset("marcas-azules-sin-ejes.png")),"LEFT",axes);fail("No grid")}
        catch(e:IllegalArgumentException){assertTrue(e.message!!.contains("cuadrícula"))}
        val file=File(app.cacheDir,"qa056-large.jpg").also{owned+=it};RandomAccessFile(file,"rw").use{it.setLength(21L*1024*1024)}
        try{AudiogramImporter.load(app,Uri.fromFile(file));fail("Too large")}
        catch(e:IllegalArgumentException){assertTrue(e.message!!.contains("20 MB"))}
    }
    @Test fun rejectsSeverelyBlurredGrid()=runBlocking<Unit> {
        val original=AudiogramImporter.load(app,Uri.fromFile(asset("azul-con-linea-continua.png")))
        val small=Bitmap.createScaledBitmap(original,8,8,true)
        val blurred=Bitmap.createScaledBitmap(small,original.width,original.height,true)
        try{AudiogramImporter.extractCalibrated(blurred,"LEFT",axes);fail("Unreadable grid")}
        catch(e:IllegalArgumentException){assertTrue(e.message!!.contains("cuadrícula"))}
        finally{original.recycle();small.recycle();blurred.recycle()}
    }
    @Test fun previewRequiresMissingValuesAndExplicitReview() {
        var confirmed:Map<Int,Int>?=null
        val preview=ImportedAudiogram("LEFT",mapOf(250 to 10,500 to 15,1000 to 20,2000 to 30),"Completa los puntos no reconocidos.")
        compose.setContent{TinNoMoreTheme{AudiogramPreviewDialog(preview,{}, {confirmed=it})}}
        compose.onNodeWithTag("confirm_import").assertIsNotEnabled()
        compose.onNodeWithTag("threshold_4000").performScrollTo().performTextReplacement("60")
        compose.onNodeWithTag("threshold_8000").performScrollTo().performTextReplacement("40")
        compose.onNodeWithTag("confirm_import").assertIsNotEnabled()
        compose.onNodeWithTag("review_values").performScrollTo().performClick()
        compose.onNodeWithTag("confirm_import").assertIsEnabled().performClick()
        compose.runOnIdle{assertEquals(6,confirmed!!.size);assertEquals(60,confirmed!![4000])}
    }
    @Test fun calibrationLetsUserPlaceAndChangeAxes()=runBlocking<Unit> {
        // 0.5.7: recuadro propuesto (cuadrícula detectada) + escala elegida con chips; sin valores por defecto.
        val uri=Uri.fromFile(asset("azul-con-linea-continua.png"));var chosen:AudiogramCalibration?=null
        compose.setContent{TinNoMoreTheme{AudiogramCalibrationDialog(uri,"LEFT",{}, {chosen=it})}}
        compose.waitUntil(10000){compose.onAllNodesWithTag("axis_canvas").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithTag("read_calibrated").assertIsNotEnabled()
        // Mover el recuadro arrastrando desde el centro y devolverlo: el gesto no debe romper el estado.
        compose.onNodeWithTag("axis_canvas").performScrollTo().performTouchInput{swipe(center,center+Offset(30f,20f));swipe(center+Offset(30f,20f),center)}
        compose.onNodeWithTag("scale_firstHz_250").performScrollTo().performClick()
        compose.onNodeWithTag("scale_lastHz_8000").performScrollTo().performClick()
        compose.onNodeWithTag("scale_topDb_-10").performScrollTo().performClick()
        compose.onNodeWithTag("read_calibrated").assertIsNotEnabled()
        compose.onNodeWithTag("scale_bottomDb_100").performScrollTo().performClick()
        screenshot("escala-ejes")
        compose.onNodeWithTag("axis_canvas").performScrollTo()
        screenshot("ubicacion-ejes")
        compose.onNodeWithTag("read_calibrated").assertIsEnabled().performClick()
        compose.runOnIdle{assertNotNull(chosen);assertEquals(250,chosen!!.firstHz);assertEquals(100,chosen!!.bottomDb)}
        val result=AudiogramImporter.read(app,uri,"LEFT",chosen!!)
        expected.zip(result.values.values).forEach{(a,b)->assertTrue("$a vs $b",abs(a-b)<=5)}
    }
    @Test fun importedImageIsPreviewedWithoutSavingProfile()=runBlocking<Unit> {
        val uri=Uri.fromFile(asset("azul-con-linea-continua.png"))
        lateinit var vm:AudiometryViewModel
        compose.runOnIdle{vm=AudiometryViewModel(app);vm.selectEar("LEFT");vm.setSelectedImage(uri);vm.analyzeImageAudiogram(app,uri,user.id,axes)}
        compose.waitUntil(10000){vm.importPreview.value!=null || vm.imageAnalysisState.value is ServerAnalysisState.Error}
        val result=vm.importPreview.value;assertNotNull(vm.imageAnalysisState.value.toString(),result)
        assertTrue(vm.thresholds.value.values.all{it==20});assertNull(db.audiometryDao().getLatestForPatient(user.id))
        compose.setContent{TinNoMoreTheme{AudiogramPreviewDialog(result!!,vm::dismissImport,vm::confirmImport,uri)}}
        screenshot("vista-previa")
        // Pixel rounding yielded 41 dB at this last point; the reviewer can correct it to the known 40.
        compose.onNodeWithTag("threshold_8000").performScrollTo().performTextReplacement("40")
        compose.onNodeWithTag("review_values").performScrollTo().performClick()
        compose.onNodeWithTag("confirm_import").performClick()
        assertEquals(expected,vm.thresholds.value.values.toList());assertNull(db.audiometryDao().getLatestForPatient(user.id))
        compose.runOnIdle{vm.setSelectedImage(null)}
        assertNull(vm.importPreview.value);assertEquals(ServerAnalysisState.Idle,vm.imageAnalysisState.value)
    }
}
