package com.tinnomore.crisis

import android.content.Context
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tinnomore.ui.theme.TinNoMoreTheme
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File
import java.time.ZonedDateTime

/** Inject time and sensor readings; use the real repository, Room, policy and alert UI. */
@RunWith(AndroidJUnit4::class)
class CrisisScenarioTest {
    @get:Rule val compose=createComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()
    private lateinit var db: CrisisDatabase
    private lateinit var repository: CrisisRepository
    private var moment=ZonedDateTime.parse("2026-10-06T08:00:00-03:00")
    private var metrics=JSONObject().put("noise_dbfs",-60).put("heart_rate_bpm",75)
    private val patient=7043L
    @Before fun prepare() {
        check(context.packageName.endsWith(".apiqa"))
        db=Room.inMemoryDatabaseBuilder(context,CrisisDatabase::class.java).build()
        repository=CrisisRepository(context,db,{ moment },{ enabled ->
            CrisisSnapshot(if(enabled) JSONObject(metrics.toString()) else JSONObject())
        },{})
        repository.enableSensors(patient,true)
    }
    @After fun close() { repository.enableSensors(patient,false); db.close() }
    private fun baseline(): String {
        val result=CrisisMath.emptyBaseline()
        repeat(20) { CrisisMath.observe(result,JSONObject().put("noise_dbfs",-60).put("heart_rate_bpm",75)) }
        return result.toString()
    }
    private suspend fun warm() { db.dao().saveState(CrisisPatientState(patient,baselineJson=baseline())) }

    @Test fun fiveEpisodesPreserveFiveManualRecordsWhileAlertsAdaptAndRespectCooldown() = runBlocking {
        warm()
        metrics.put("heart_rate_bpm",125)
        val alerts=mutableListOf<Boolean>()
        val results=JSONArray()
        for(hour in listOf(8,10,12,16,20)) {
            moment=moment.withHour(hour)
            val observed=repository.capture(patient,false)!!
            alerts+=observed.alertPending
            results.put(JSONObject().put("hour",hour).put("score",observed.anomalyScore).put("alert",observed.alertPending))
            repository.capture(patient,true,9,15,"Alto")
        }
        assertEquals(listOf(true,false,false,false,false),alerts)
        val history=db.dao().crisisHistory(patient,20).first()
        assertEquals(5,history.size)
        assertTrue(history.all { it.kind=="manual" && it.durationMinutes==15 })
        assertEquals(10,db.dao().pending(patient).size)
        File(context.getExternalFilesDir(null),"crisis-dia-simulado-043.json").writeText(results.toString(2))
    }

    @Test fun noSensorsMeansNoAnomalyAndFifteenMinuteSpacingDoesNotLimitManualCapture() = runBlocking {
        warm()
        repository.enableSensors(patient,false)
        assertNull(repository.capture(patient,false)!!.anomalyScore)
        moment=moment.plusMinutes(1)
        assertNull(repository.capture(patient,false))
        repeat(5) { assertNotNull(repository.capture(patient,true,9)) }
        moment=moment.plusMinutes(14)
        assertNotNull(repository.capture(patient,false))
        assertEquals(5,db.dao().crisisHistory(patient,20).first().size)
    }

    @Test fun cooldownEndsAtSixHoursAndUnansweredAlertExpiresAfterFifteenMinutes() = runBlocking {
        warm()
        metrics.put("heart_rate_bpm",125)
        assertTrue(repository.capture(patient,false)!!.alertPending)
        moment=moment.plusHours(2)
        db.dao().saveState(db.dao().state(patient)!!.copy(baselineJson=baseline()))
        assertFalse(repository.capture(patient,false)!!.alertPending)
        moment=moment.plusHours(4)
        db.dao().saveState(db.dao().state(patient)!!.copy(baselineJson=baseline()))
        assertTrue(repository.capture(patient,false)!!.alertPending)
        assertNotNull(repository.activeAlert(patient))
        moment=moment.plusMinutes(15).plusSeconds(1)
        assertNull(repository.activeAlert(patient))
    }

    private suspend fun model(intercept: Double,ready: Boolean=true) {
        val names=listOf("hour_sin","hour_cos")+CrisisMath.metrics+CrisisMath.metrics.map { "${it}_missing" }
        repository.cacheModel(patient,JSONObject().put("schema_version",1).put("feature_names",JSONArray(names))
            .put("coef",JSONArray(List(10) { 0.0 })).put("intercept",intercept).put("version",25).put("ready",ready),"Modelo sintético")
    }

    @Test fun trainedModelTriggersQuestionWithoutAnomalyButNeverForManualCapture() = runBlocking {
        warm()
        model(10.0)
        assertFalse(repository.capture(patient,true,9)!!.alertPending)
        val observed=repository.capture(patient,false)!!
        assertTrue(observed.supervisedScore!!>0.99)
        assertEquals(0.0,observed.anomalyScore!!,0.0)
        assertTrue(observed.alertPending)
        assertEquals(observed.eventId,repository.activeAlert(patient)!!.eventId)
        moment=moment.plusMinutes(15)
        assertFalse(repository.capture(patient,false)!!.alertPending)
        moment=moment.plusHours(6)
        assertTrue(repository.capture(patient,false)!!.alertPending)
    }

    @Test fun trainedNegativeAndTieDoNotAlertButUnreadyModelFallsBackToAnomaly() = runBlocking {
        warm()
        metrics.put("heart_rate_bpm",125)
        for(intercept in listOf(-10.0,0.0)) {
            model(intercept)
            db.dao().saveState(db.dao().state(patient)!!.copy(baselineJson=baseline()))
            val observed=repository.capture(patient,false)!!
            assertTrue(observed.anomalyScore!!>=3.0)
            assertFalse(observed.alertPending)
            moment=moment.plusMinutes(15)
        }
        model(-10.0,ready=false)
        db.dao().saveState(db.dao().state(patient)!!.copy(baselineJson=baseline()))
        val fallback=repository.capture(patient,false)!!
        assertNull(fallback.supervisedScore)
        assertTrue(fallback.alertPending)
    }

    @Test fun quickFormCommitsMetricsOfflineThenShowsLocalConfirmation() {
        compose.setContent { TinNoMoreTheme { CrisisQuickContent(patient,{},{},repository,sendNow={ _,_ -> throw java.io.IOException("Offline test") }) } }
        compose.onNodeWithTag("crisis_content").performScrollToNode(hasTestTag("save_crisis"))
        compose.onNodeWithTag("save_crisis").performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText("Guardado local").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Guardado local").assertIsDisplayed()
        val row=runBlocking { db.dao().crisisHistory(patient,20).first().single() }
        val savedMetrics=JSONObject(row.payloadJson).getJSONObject("metrics")
        assertEquals(-60.0,savedMetrics.getDouble("noise_dbfs"),0.0)
        assertEquals(75.0,savedMetrics.getDouble("heart_rate_bpm"),0.0)
        assertFalse(row.synced)
        assertNull(row.serverConfirmedAtMs)
        compose.waitForIdle()
        android.os.SystemClock.sleep(350) // Allow the native dialog window fade to finish for the screenshot.
        File(context.getExternalFilesDir(null),"hu02-guardado-local-044.png").outputStream().use {
            InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot().compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)
        }
        compose.onNodeWithText("Ver mi registro").performClick()
        compose.onNodeWithText("Guardado local").assertDoesNotExist()
    }

    @Test fun inAppQuestionPersistsYesNoAndDismissalWithoutInventingLabels() {
        val rows=runBlocking {
            (0..2).map { index ->
                val id="synthetic-question-$index"
                db.dao().insert(CrisisEvent(id,patient,moment.toInstant().toEpochMilli(),"{}",alertPending=true))
                id
            }
        }
        var shown by mutableStateOf<String?>(rows[0])
        compose.setContent {
            TinNoMoreTheme {
                val scope=rememberCoroutineScope()
                shown?.let { id -> CrisisQuestion(false,null) { label ->
                    scope.launch {
                        if(label==null) repository.dao.dismiss(patient,id) else repository.answer(patient,id,label)
                        shown=null
                    }
                } }
            }
        }
        for((index,button) in listOf("Sí","No","Ahora no").withIndex()) {
            if(index>0) compose.runOnIdle { shown=rows[index] }
            compose.onNodeWithText("¿Estás experimentando una crisis?").assertIsDisplayed()
            if(index==0) {
                compose.waitForIdle()
                android.os.SystemClock.sleep(300)
                File(context.getExternalFilesDir(null),"crisis-pregunta-044.png").outputStream().use {
                InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
                    .compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)
                }
            }
            compose.onNodeWithText(button).performClick()
            compose.waitUntil(5000) { shown==null }
            val saved=runBlocking { db.dao().event(rows[index])!! }
            assertFalse(saved.alertPending)
            assertEquals(listOf(1,0,null)[index],saved.feedbackLabel)
            assertEquals(index<2,saved.feedbackPending)
        }
    }
}
