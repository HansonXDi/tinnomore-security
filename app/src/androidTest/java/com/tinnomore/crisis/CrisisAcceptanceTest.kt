package com.tinnomore.crisis

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.ListenableWorker
import androidx.work.WorkManager
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.workDataOf
import com.tinnomore.data.db.AppDatabase
import com.tinnomore.data.remote.*
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.util.UUID

/** Real worker, HTTP transport, Room and Android notifications in the isolated QA package. */
@RunWith(AndroidJUnit4::class)
class CrisisAcceptanceTest {
    private val context=ApplicationProvider.getApplicationContext<Context>()
    private lateinit var api: ApiRuntime
    private lateinit var server: MockWebServer
    private lateinit var db: CrisisDatabase
    private val manager get()=context.getSystemService(NotificationManager::class.java)
    private var pid=0L
    private val uid="44444444-4444-4444-8444-444444444444"
    private val eid=UUID.randomUUID().toString()
    private val fid=UUID.randomUUID().toString()
    private fun model(version: Int)=JSONObject().put("schema_version",1).put("version",version).put("ready",false)
        .put("feature_names",JSONArray(listOf("hour_sin","hour_cos")+CrisisMath.metrics+CrisisMath.metrics.map { "${it}_missing" }))
        .put("coef",JSONArray(List(10) { 0.0 })).put("intercept",0.0)
    private fun receipt(version: Int,ids: List<String>)=JSONObject().put("accepted_event_ids",JSONArray(ids)).put("model",model(version))
    private suspend fun work(olderServer: Boolean=false)=TestListenableWorkerBuilder<CrisisSyncWorker>(context)
        .setWorkerFactory(object: WorkerFactory() {
            override fun createWorker(appContext: Context,workerClassName: String,workerParameters: WorkerParameters): ListenableWorker =
                CrisisSyncWorker(appContext,workerParameters) { ctx ->
                    // Local HTTP transport only in tests. Production still enforces HTTPS.
                    CrisisSessionClient(ctx,{ _,endpoint,payload,token ->
                        if(olderServer) throw CrisisHttpException(422,requiresUpgrade=true)
                        runBlocking { JSONObject(api.client.request("POST","crisis/$endpoint",
                            com.google.gson.JsonParser.parseString(payload.toString()).asJsonObject,token).toString()) }
                    })
                }
        })
        .setInputData(workDataOf("patientId" to pid)).build().doWork()
    private fun notices()=manager.activeNotifications.filter { it.tag.startsWith("crisis_${pid}_") }.associateBy { it.tag.removePrefix("crisis_${pid}_") }
    private fun clearNoticeReceipts() {
        context.getSharedPreferences("crisis_notice_receipts",Context.MODE_PRIVATE).edit()
            .remove("sync_$pid").remove("model_$pid").commit()
    }
    @Before fun setup() = runBlocking {
        check(context.packageName.endsWith(".apiqa"))
        WorkManager.getInstance(context).cancelAllWork().result.get()
        InstrumentationRegistry.getInstrumentation().uiAutomation.grantRuntimePermission(context.packageName,Manifest.permission.POST_NOTIFICATIONS)
        manager.cancelAll()
        server=MockWebServer(); server.start()
        api=ApiRuntime(context,Room.inMemoryDatabaseBuilder(context,AppDatabase::class.java).build(),ApiClient(server.url("/").toString()),false)
        ApiRuntime.instance=api
        pid=api.cacheUser(json("userid" to uid,"nombre" to "HU02 Synthetic","tipo" to "paciente")).id
        api.credentials.save(ApiSession(pid,uid,"synthetic-token",System.currentTimeMillis()+600000,api.client.baseUrl))
        api.sessionManager.saveSession(pid)
        db=CrisisDatabase.get(context)
        db.clearAllTables()
        clearNoticeReceipts()
        val payload=JSONObject().put("event_id",eid).put("captured_at_ms",1791244800000L)
            .put("utc_offset_minutes",-180).put("minute_of_day",480).put("kind","observation")
            .put("metrics",JSONObject().put("noise_dbfs",-25).put("heart_rate_bpm",125)).put("alerted",true)
        db.dao().insert(CrisisEvent(eid,pid,1791244800000L,payload.toString(),alertPending=true))
    }
    @After fun teardown() = runBlocking {
        WorkManager.getInstance(context).cancelAllWork().result.get()
        manager.cancelAll(); clearNoticeReceipts(); db.clearAllTables()
        api.credentials.clear(); api.sessionManager.clearSession(); ApiRuntime.instance=null
        api.db.close(); server.shutdown()
    }

    @Test fun ackAndTrainingNotifyEvenWhenHistoryFailsAndRetryDoesNotDuplicate() = runBlocking {
        db.dao().answer(pid,eid,fid,1)
        server.enqueue(MockResponse().setBody(receipt(0,listOf(eid)).toString()))
        server.enqueue(MockResponse().setBody(JSONObject().put("feedback_id",fid).put("applied",true).put("model",model(1)).toString()))
        server.enqueue(MockResponse().setResponseCode(503).setBody("{}"))
        val result=work()
        assertEquals(db.dao().state(pid)?.status,ListenableWorker.Result.retry(),result)
        val event=db.dao().event(eid)!!
        assertTrue(event.synced); assertTrue(event.feedbackSynced); assertNotNull(event.serverConfirmedAtMs)
        assertEquals(1,db.dao().state(pid)!!.modelVersion)
        val delivered=notices()
        assertEquals(setOf("sync","model_$fid"),delivered.keys)
        assertTrue(delivered["model_$fid"]!!.notification.extras.getCharSequence("android.text").toString().contains("reentrenar"))
        server.enqueue(MockResponse().setBody(receipt(1,emptyList()).toString()))
        server.enqueue(MockResponse().setBody("[]"))
        assertEquals(ListenableWorker.Result.success(),work())
        assertEquals(delivered.mapValues { it.value.postTime },notices().mapValues { it.value.postTime })
        val paths=(1..5).map { server.takeRequest().path }
        assertEquals(1,paths.count { it=="/crisis/feedback" })
        assertEquals(2,paths.count { it=="/crisis/sync" })
    }

    @Test fun invalidAcknowledgementCannotClaimSuccessfulSync() = runBlocking {
        server.enqueue(MockResponse().setBody(receipt(0,listOf(UUID.randomUUID().toString())).toString()))
        assertEquals(ListenableWorker.Result.retry(),work())
        assertFalse(db.dao().event(eid)!!.synced)
        assertNull(db.dao().state(pid)!!.lastConfirmedAtMs)
        assertTrue(notices().isEmpty())
    }

    @Test fun deniedDeliverySurvivesNotifierRecreationAndNeverLeaksAcrossPatients() = runBlocking {
        db.dao().saveState(CrisisPatientState(pid,modelVersion=3,lastConfirmedAtMs=123L))
        db.dao().recordFeedbackReceipt(CrisisFeedbackReceipt("first",pid,2,10))
        db.dao().recordFeedbackReceipt(CrisisFeedbackReceipt("second",pid,3,20))
        var active: Long?=pid+1
        var allowed=false
        val posted=mutableListOf<String>()
        fun notifier()=CrisisNotifications(context,db,{ active },{ _,kind,_ -> if(allowed) { posted+=kind; true } else false })
        notifier().flush(pid)
        assertTrue(posted.isEmpty())
        active=pid
        notifier().flush(pid) // permission/channel denied: do not discard pending notices
        allowed=true
        notifier().flush(pid)
        notifier().flush(pid) // restored instance, same receipts: no duplicates
        assertEquals(listOf("sync","model_first","model_second"),posted)
        // Merely downloading a newer model must not claim that this phone sent a new answer.
        db.dao().saveState(db.dao().state(pid)!!.copy(modelVersion=4))
        notifier().flush(pid)
        assertEquals(listOf("sync","model_first","model_second"),posted)
        // A server retry/duplicate cannot recreate a consumed notice, including after process recreation.
        db.dao().recordFeedbackReceipt(CrisisFeedbackReceipt("first",pid,4,30))
        notifier().flush(pid)
        assertEquals(3,posted.size)
        assertTrue(db.dao().pendingFeedbackNotices(pid).isEmpty())
    }

    @Test fun twoFeedbacksInOneWorkerProduceSeparateTrainingNotifications() = runBlocking {
        val secondId=UUID.randomUUID().toString(); val secondFid=UUID.randomUUID().toString()
        val first=db.dao().event(eid)!!
        val secondPayload=JSONObject(first.payloadJson).put("event_id",secondId)
        db.dao().insert(first.copy(eventId=secondId,capturedAtMs=first.capturedAtMs+1,payloadJson=secondPayload.toString()))
        db.dao().answer(pid,eid,fid,1); db.dao().answer(pid,secondId,secondFid,0)
        server.enqueue(MockResponse().setBody(receipt(0,listOf(eid,secondId)).toString()))
        server.enqueue(MockResponse().setBody(JSONObject().put("feedback_id",fid).put("applied",true).put("model",model(1)).toString()))
        server.enqueue(MockResponse().setBody(JSONObject().put("feedback_id",secondFid).put("applied",true).put("model",model(2)).toString()))
        server.enqueue(MockResponse().setBody("[]"))
        assertEquals(ListenableWorker.Result.success(),work())
        assertEquals(setOf("model_$fid","model_$secondFid"),notices().keys.filter { it.startsWith("model_") }.toSet())
        assertTrue(db.dao().pendingFeedbackNotices(pid).isEmpty())
        assertTrue(db.dao().event(eid)!!.feedbackSynced)
        assertTrue(db.dao().event(secondId)!!.feedbackSynced)
        val before=notices().mapValues { it.value.postTime }
        CrisisNotifications(context).flush(pid)
        assertEquals(before,notices().mapValues { it.value.postTime })
    }
    @Test fun newManualCaptureSendsOnePositiveFeedbackAndPublishesItsOwnNotice() = runBlocking {
        db.clearAllTables()
        val repository=CrisisRepository(context,db,{ java.time.ZonedDateTime.now() },{ CrisisSnapshot(JSONObject()) },{})
        val row=repository.capture(pid,true,8,enteredMetrics=CrisisEnteredMetrics(110.0,145.0,90.0,8,75.0))!!
        val fixture=JSONObject(InstrumentationRegistry.getInstrumentation().context.assets.open("manual_models.json").bufferedReader().use { it.readText() })
        server.enqueue(MockResponse().setBody(JSONObject().put("accepted_event_ids",JSONArray(listOf(row.eventId))).put("model",fixture.getJSONObject("before")).toString()))
        server.enqueue(MockResponse().setBody(JSONObject().put("feedback_id",row.feedbackId).put("applied",true).put("model",fixture.getJSONObject("after")).toString()))
        server.enqueue(MockResponse().setBody("[]"))
        assertEquals(ListenableWorker.Result.success(),work())
        val sync=JSONObject(server.takeRequest().body.readUtf8())
        assertEquals(2,sync.getInt("schema_version"))
        assertEquals("manual",sync.getJSONArray("events").getJSONObject(0).getString("kind"))
        assertFalse(sync.getJSONArray("events").getJSONObject(0).getBoolean("alerted"))
        val feedback=JSONObject(server.takeRequest().body.readUtf8())
        assertEquals(row.feedbackId,feedback.getString("feedback_id")); assertEquals(1,feedback.getInt("label"))
        assertTrue(db.dao().event(row.eventId)!!.feedbackSynced)
        assertEquals(2,JSONObject(db.dao().state(pid)!!.modelJson!!).getInt("schema_version"))
        assertTrue(notices().containsKey("model_${row.feedbackId}"))
    }
    @Test fun olderServerLeavesManualDataAndFeedbackPendingForUpgrade() = runBlocking {
        db.clearAllTables()
        val repository=CrisisRepository(context,db,{ java.time.ZonedDateTime.now() },{ CrisisSnapshot(JSONObject()) },{})
        val row=repository.capture(pid,true,7)!!
        assertEquals(ListenableWorker.Result.retry(),work(olderServer=true))
        val saved=db.dao().event(row.eventId)!!
        assertNull(saved.error); assertFalse(saved.synced); assertTrue(saved.feedbackPending)
        assertEquals(row.feedbackId,saved.feedbackId); assertTrue(notices().isEmpty())
        assertTrue(db.dao().state(pid)!!.status.contains("actualización"))
    }
}
