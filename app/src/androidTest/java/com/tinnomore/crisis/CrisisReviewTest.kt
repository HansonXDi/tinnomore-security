package com.tinnomore.crisis

import android.content.Context
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.*
import androidx.work.testing.TestListenableWorkerBuilder
import com.tinnomore.data.db.AppDatabase
import com.tinnomore.data.remote.*
import com.tinnomore.ui.theme.TinNoMoreTheme
import kotlinx.coroutines.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File

/** One targeted rehearsal on the isolated QA package. It never uses the public API. */
@RunWith(AndroidJUnit4::class)
class CrisisReviewTest {
    @get:Rule val compose=createComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()
    private lateinit var api: ApiRuntime
    private lateinit var server: MockWebServer
    private lateinit var repository: CrisisRepository
    private lateinit var review: CrisisReview
    private lateinit var models: JSONObject
    private var pid=0L
    private val uid="66666666-6666-4666-8666-666666666666"
    @Before fun setup()=runBlocking {
        check(context.packageName.endsWith(".apiqa"))
        WorkManager.getInstance(context).cancelAllWork().result.get()
        context.getSharedPreferences("crisis_sprint_review",Context.MODE_PRIVATE).edit().clear().commit()
        server=MockWebServer(); server.start()
        api=ApiRuntime(context,Room.inMemoryDatabaseBuilder(context,AppDatabase::class.java).build(),ApiClient(server.url("/").toString()),false)
        ApiRuntime.instance=api
        pid=api.cacheUser(json("userid" to uid,"nombre" to "Cuenta sintética review","tipo" to "paciente")).id
        api.credentials.save(ApiSession(pid,uid,"local-synthetic-token",System.currentTimeMillis()+600000,api.client.baseUrl))
        api.sessionManager.saveSession(pid)
        val db=CrisisDatabase.get(context); db.clearAllTables()
        repository=CrisisRepository(context,db,{ java.time.ZonedDateTime.now() },{ CrisisSnapshot(JSONObject()) },{})
        review=CrisisReview(context,{})
        models=JSONObject(InstrumentationRegistry.getInstrumentation().context.assets.open("review_models.json").bufferedReader().use { it.readText() })
        repository.cacheModel(pid,models.getJSONObject("before"),"Modelo recuperado del servidor local de pruebas")
    }
    @After fun cleanup()=runBlocking {
        WorkManager.getInstance(context).cancelAllWork().result.get()
        context.getSharedPreferences("crisis_sprint_review",Context.MODE_PRIVATE).edit().clear().commit()
        repository.db.clearAllTables()
        api.credentials.clear(); api.sessionManager.clearSession(); ApiRuntime.instance=null
        api.db.close(); server.shutdown()
    }
    private fun screenshot(name: String) {
        compose.waitForIdle()
        // Semantics can be idle before Android commits the rendered frame.
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        android.os.SystemClock.sleep(350)
        File(context.getExternalFilesDir(null),"review-$name.png").outputStream().use {
            InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
                .compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)
        }
    }
    @Test fun optInSyntheticDetectionFeedbackAndRealWorkerReceipt() {
        var showingQuestion by mutableStateOf(false)
        var goHome=false
        var id=""
        compose.setContent { TinNoMoreTheme {
            val scope=rememberCoroutineScope()
            if(showingQuestion) CrisisQuestion(false,null,demonstration=true) { label ->
                scope.launch {
                    if(label==null) repository.dao.dismiss(pid,id) else repository.answer(pid,id,label)
                    showingQuestion=false
                }
            } else CrisisReviewScreen(pid,repository,{}, { goHome=true })
        } }
        compose.onNodeWithText("Activar en cuenta de pruebas").performClick()
        compose.onNode(isToggleable()).performClick()
        compose.onNodeWithText("Activar presentación").performClick()
        compose.waitUntil(5000) { review.active(pid) }
        screenshot("ca1")
        compose.onNodeWithText("CA4").performClick()
        compose.onNodeWithText("4 · Patrón y alerta al abrir Inicio").assertIsDisplayed()
        screenshot("ca4")
        compose.onNodeWithText("Preparar alerta y volver a Inicio").performScrollTo().performClick()
        compose.waitUntil(5000) { goHome }
        val baseline=runBlocking { repository.dao.state(pid)!!.baselineJson }
        val row=runBlocking { review.captureArmed(pid,repository)!! }
        id=row.eventId
        assertTrue(row.alertPending); assertEquals(10.0,row.anomalyScore!!,1e-9)
        assertEquals(baseline,runBlocking { repository.dao.state(pid)!!.baselineJson })
        assertNull(runBlocking { review.captureArmed(pid,repository) }) // armed input consumed only once
        compose.runOnIdle { showingQuestion=true }
        compose.onNodeWithText("Demostración · métricas simuladas · API real").assertExists()
        screenshot("pregunta")
        compose.onNodeWithText("Sí").performClick()
        compose.waitUntil(5000) { !showingQuestion }
        val answered=runBlocking { repository.dao.event(id)!! }
        assertEquals(1,answered.feedbackLabel); assertFalse(answered.feedbackSynced)
        server.enqueue(MockResponse().setBody(JSONObject().put("accepted_event_ids",JSONArray(listOf(id))).put("model",models.getJSONObject("before")).toString()))
        server.enqueue(MockResponse().setBody(JSONObject().put("feedback_id",answered.feedbackId).put("applied",true).put("model",models.getJSONObject("after")).toString()))
        server.enqueue(MockResponse().setBody("[]"))
        val result=runBlocking {
            TestListenableWorkerBuilder<CrisisSyncWorker>(context).setWorkerFactory(object: WorkerFactory() {
                override fun createWorker(appContext: Context,workerClassName: String,workerParameters: WorkerParameters): ListenableWorker =
                    CrisisSyncWorker(appContext,workerParameters) { ctx -> CrisisSessionClient(ctx,{ _,endpoint,payload,token ->
                        runBlocking { JSONObject(api.client.request("POST","crisis/$endpoint",com.google.gson.JsonParser.parseString(payload.toString()).asJsonObject,token).toString()) }
                    }) }
            }).setInputData(workDataOf("patientId" to pid)).build().doWork()
        }
        assertEquals(ListenableWorker.Result.success(),result)
        assertTrue(runBlocking { repository.dao.event(id)!!.feedbackSynced })
        val proof=review.receipt(pid)!!
        assertEquals(0,proof.getJSONObject("before").getInt("version"))
        assertEquals(1,proof.getJSONObject("after").getInt("version"))
        assertTrue(proof.getBoolean("applied"))
        assertEquals(listOf("/crisis/sync","/crisis/feedback","/api/v1/pacientes/$uid/crisis?limit=100&offset=0"),
            (1..3).map { server.takeRequest().path })
        compose.onNodeWithText("CA3").performClick()
        compose.onNodeWithText("Versión antes / después: 0 → 1").performScrollTo().assertExists()
        screenshot("modelo")
        compose.onNodeWithText("Comprobar que no entrena dos veces").performScrollTo().assertIsDisplayed()
        screenshot("modelo-detalle")
        runBlocking { review.disable(pid,repository) }
        assertFalse(review.active(pid))
        assertTrue(runBlocking { repository.dao.event(id)!!.feedbackSynced })
        assertEquals(baseline,runBlocking { repository.dao.state(pid)!!.baselineJson })
        api.credentials.save(ApiSession(pid+1,"77777777-7777-4777-8777-777777777777","another-synthetic-token",System.currentTimeMillis()+600000,api.client.baseUrl))
        assertFalse(review.active(pid))
    }
}
