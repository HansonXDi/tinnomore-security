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
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File
import java.time.ZonedDateTime

/** UI receipt states use the actual Room flow; transport/ACK validity is covered by CrisisAcceptanceTest. */
@RunWith(AndroidJUnit4::class)
class CrisisSaveFlowTest {
    @get:Rule val compose=createComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()
    private lateinit var repository: CrisisRepository
    private val pid=7049L
    private var sensorMetrics=JSONObject()
    private var healthMetrics=JSONObject()
    private var healthReads=0
    @Before fun setup() {
        check(context.packageName.endsWith(".apiqa"))
        repository=CrisisRepository(context,Room.inMemoryDatabaseBuilder(context,CrisisDatabase::class.java).build(),
            { ZonedDateTime.now() },{ enabled -> CrisisSnapshot(if(enabled) JSONObject(sensorMetrics.toString()) else JSONObject()) },{},
            { healthReads++; JSONObject(healthMetrics.toString()) })
        repository.enableSensors(pid,false); repository.enableHealth(pid,false)
    }
    @After fun cleanup() { repository.enableSensors(pid,false); repository.enableHealth(pid,false); repository.enableHealth(pid+1,false); repository.db.close() }
    private fun save() {
        compose.onNodeWithTag("crisis_content").performScrollToNode(hasTestTag("save_crisis"))
        compose.onNodeWithTag("save_crisis").performScrollTo().assertIsDisplayed().assertIsEnabled().performClick()
    }
    private fun shot(name: String) {
        compose.waitForIdle()
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        android.os.SystemClock.sleep(350)
        File(context.getExternalFilesDir(null),"save-$name.png").outputStream().use {
            InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot().compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)
        }
    }
    @Test fun connectedSaveWaitsForItsOwnAckThenShowsSent() {
        val gate=CompletableDeferred<Unit>()
        val trained=CompletableDeferred<Unit>()
        compose.setContent { TinNoMoreTheme { CrisisQuickContent(pid,{},{},repository,sendNow={ patient,id ->
            // A different event's ACK is not proof for the one just captured.
            repository.dao.insert(CrisisEvent("unrelated",patient,1,"{}"))
            repository.acknowledged(patient,listOf("unrelated"))
            gate.await()
            repository.acknowledged(patient,listOf(id))
            trained.await()
            repository.feedbackAcknowledged(patient,repository.dao.event(id)!!.feedbackId!!,1)
        }) } }
        compose.onNodeWithTag("crisis_content").performScrollToNode(hasTestTag("crisis_scale_help"))
        compose.onNodeWithText("1 · Muy leve: puedes seguir",substring=true).assertDoesNotExist()
        shot("escala")
        compose.onNodeWithTag("crisis_scale_help").performClick()
        compose.onNodeWithText("1 · Muy leve: puedes seguir",substring=true).assertExists()
        compose.onNodeWithTag("crisis_scale_help").performClick()
        save()
        compose.waitUntil(5000) { compose.onAllNodesWithText("Enviando crisis…").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Guardado y enviado").assertDoesNotExist()
        gate.complete(Unit)
        compose.waitUntil(5000) { compose.onAllNodesWithText("Actualizando tu modelo personal…").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Modelo personal actualizado:",substring=true).assertDoesNotExist()
        shot("reentrenando-manual")
        trained.complete(Unit)
        compose.waitUntil(5000) { compose.onAllNodesWithText("Guardado y enviado").fetchSemanticsNodes().isNotEmpty() }
        shot("enviado")
        val row=runBlocking { repository.dao.crisisHistory(pid,20).first().single() }
        assertTrue(row.synced); assertNotNull(row.serverConfirmedAtMs)
        assertEquals(1,row.feedbackLabel); assertTrue(row.feedbackSynced)
    }
    @Test fun unreachableSaveKeepsRecordAndExplainsPendingSynchronization() {
        compose.setContent { TinNoMoreTheme { CrisisQuickContent(pid,{},{},repository,sendNow={ _,_ ->
            throw java.io.IOException("Network unavailable")
        }) } }
        save()
        compose.waitUntil(5000) { compose.onAllNodesWithText("Guardado local").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("esperará sincronización",substring=true).assertIsDisplayed()
        compose.onNodeWithText("API",substring=true).assertDoesNotExist()
        shot("pendiente")
        val row=runBlocking { repository.dao.crisisHistory(pid,20).first().single() }
        assertFalse(row.synced); assertNull(row.serverConfirmedAtMs)
        // A late acknowledgement updates the still-open dialog without making a second record.
        runBlocking { repository.acknowledged(pid,listOf(row.eventId)) }
        compose.waitUntil(5000) { compose.onAllNodesWithText("Guardado y enviado").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(1,runBlocking { repository.dao.crisisHistory(pid,20).first().size })
    }
    @Test fun immediateAttemptTimeoutNeverAcknowledgesAndOfflineStillQueues() = runBlocking {
        val row=repository.capture(pid,true,7)!!
        val queued=mutableListOf<Long>()
        CrisisImmediateSend(repository,{ queued+=it },{ true },50).attempt(pid,row.eventId)
        assertFalse(repository.dao.event(row.eventId)!!.synced)
        CrisisImmediateSend(repository,{ queued+=it },{ false },50).attempt(pid,row.eventId)
        assertEquals(listOf(pid,pid),queued)
        assertEquals(1,repository.dao.pending(pid).size)
    }
    @Test fun questionExplainsTrainingBeforeAnswering() {
        compose.setContent { TinNoMoreTheme { CrisisQuestion(false,null) {} } }
        compose.onNodeWithText("Tu respuesta Sí o No se enviará para reentrenar tu modelo personal y ajustar las próximas alertas. Te avisaremos cuando se actualice.").assertExists()
        compose.onNodeWithText("Sí").assertIsDisplayed()
        compose.onNodeWithText("No").assertIsDisplayed()
        shot("respuesta")
    }
    private fun answerPopup(label: Int) {
        val id="popup-$label"
        runBlocking { repository.dao.insert(CrisisEvent(id,pid,1,"{}",synced=true,alertPending=true)) }
        val gate=CompletableDeferred<Unit>()
        var answered by mutableStateOf(false)
        compose.setContent { TinNoMoreTheme {
            val scope=rememberCoroutineScope()
            if(!answered) CrisisQuestion(false,null) { choice -> scope.launch {
                repository.answer(pid,id,choice!!); answered=true
            } } else CrisisSaveReceipt(pid,id,repository,{},feedbackOnly=true,send={
                gate.await(); repository.feedbackAcknowledged(pid,repository.dao.event(id)!!.feedbackId!!,1)
            })
        } }
        compose.onNodeWithText(if(label==1) "Sí" else "No").performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText("Actualizando tu modelo personal…").fetchSemanticsNodes().isNotEmpty() }
        shot("reentrenando-$label")
        gate.complete(Unit)
        compose.waitUntil(5000) { compose.onAllNodesWithText("Modelo personal actualizado").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(label,runBlocking { repository.dao.event(id)!!.feedbackLabel })
    }
    @Test fun yesAnswerShowsTrainingPopupAndConfirmedCompletion() = answerPopup(1)
    @Test fun noAnswerShowsTrainingPopupAndConfirmedCompletion() = answerPopup(0)
    @Test fun stressSitsWithDurationAndSleepWhileDeviceValuesAreAutomatic() {
        sensorMetrics=JSONObject().put("noise_dbfs",-42.0).put("heart_rate_bpm",78.0)
        healthMetrics=JSONObject().put("heart_rate_bpm",90.0).put("systolic_mmhg",125.0).put("diastolic_mmhg",75.0)
        repository.enableSensors(pid,true); repository.enableHealth(pid,true)
        compose.setContent { TinNoMoreTheme { CrisisQuickContent(pid,{},{},repository,sendNow={ _,_ -> }) } }
        compose.onNodeWithTag("crisis_content").performScrollToNode(hasTestTag("crisis_optional_details"))
        compose.onNodeWithTag("crisis_optional_details").performClick()
        for(tag in listOf("crisis_heart","crisis_systolic","crisis_diastolic","crisis_noise","crisis_extra_metrics"))
            compose.onNodeWithTag(tag).assertDoesNotExist()
        compose.onNodeWithTag("crisis_duration").performScrollTo().performTextInput("20")
        compose.onNodeWithText("Moderado",useUnmergedTree=true).performScrollTo().performClick()
        compose.onNodeWithTag("crisis_stress").performScrollTo().performTextInput("8")
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        shot("detalles-opcionales")
        save()
        compose.waitUntil(5000) { compose.onAllNodesWithText("Guardado local").fetchSemanticsNodes().isNotEmpty() }
        val row=runBlocking { repository.dao.crisisHistory(pid,20).first().single() }
        val m=JSONObject(row.payloadJson).getJSONObject("metrics")
        assertEquals(125.0,m.getDouble("systolic_mmhg"),0.0)
        assertEquals(75.0,m.getDouble("diastolic_mmhg"),0.0)
        assertEquals(78.0,m.getDouble("heart_rate_bpm"),0.0) // Current local reading wins.
        assertEquals(8,m.getInt("stress_0_10")); assertFalse(m.has("ambient_noise_db_spl"))
        assertEquals(-42.0,m.getDouble("noise_dbfs"),0.0)
        assertEquals(20,row.durationMinutes); assertEquals("Moderado",row.sleepImpact)
        assertFalse(JSONObject(row.payloadJson).getBoolean("alerted"))
        assertTrue(row.feedbackPending); assertEquals(1,row.feedbackLabel)
    }
    @Test fun healthConsentIsExclusiveToTheConnectedPatientAndRevocable() = runBlocking {
        healthMetrics=JSONObject().put("heart_rate_bpm",90.0)
        repository.enableHealth(pid,true)
        val first=repository.capture(pid,true,6)!!
        assertEquals(90.0,JSONObject(first.payloadJson).getJSONObject("metrics").getDouble("heart_rate_bpm"),0.0)
        val unrelated=repository.capture(pid+1,true,6)!!
        assertEquals(0,JSONObject(unrelated.payloadJson).getJSONObject("metrics").length())
        assertEquals(1,healthReads)
        repository.enableHealth(pid+1,true)
        assertFalse(repository.healthEnabled(pid))
        repository.capture(pid,true,6)
        assertEquals(1,healthReads)
        repository.capture(pid+1,true,6)
        assertEquals(2,healthReads)
        repository.enableHealth(pid+1,false)
        val revoked=repository.capture(pid+1,true,6)!!
        assertEquals(0,JSONObject(revoked.payloadJson).getJSONObject("metrics").length())
        assertEquals(2,healthReads)
    }
    @Test fun unavailableOrUnpermittedHealthProviderReturnsNoInventedMeasurements() = runBlocking {
        // Isolated QA package is not granted Health Connect read permissions on the test device.
        val health=CrisisHealthConnect(context)
        assertTrue(health.grantedPermissions().isEmpty())
        assertEquals(0,health.readRecent().length())
    }
}
