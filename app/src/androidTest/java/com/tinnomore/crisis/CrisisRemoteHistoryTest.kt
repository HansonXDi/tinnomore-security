package com.tinnomore.crisis

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.WorkManager
import com.tinnomore.data.db.AppDatabase
import com.tinnomore.data.remote.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CrisisRemoteHistoryTest {
    private lateinit var api: ApiRuntime
    private lateinit var db: CrisisDatabase
    private lateinit var server: MockWebServer
    private var pid=0L
    private val eid="77777777-7777-4777-8777-777777777777"
    private val uid="88888888-8888-4888-8888-888888888888"
    private fun payload()=JSONObject().put("event_id",eid).put("captured_at_ms",123456789L)
        .put("utc_offset_minutes",-180).put("minute_of_day",720).put("kind","observation")
        .put("metrics",JSONObject().put("noise_dbfs",-31.0)).put("alerted",true)
        .put("intensity",JSONObject.NULL).put("latitude_approx",JSONObject.NULL).put("longitude_approx",JSONObject.NULL)
    private fun response()="["+payload().put("is_crisis",true).put("duration_minutes",45).put("sleep_impact","Moderado")+"]"
    @Before fun setup() = runBlocking {
        val context=ApplicationProvider.getApplicationContext<Context>()
        check(context.packageName.endsWith(".apiqa"))
        WorkManager.getInstance(context).cancelAllWork().result.get()
        server=MockWebServer(); server.start()
        api=ApiRuntime(context,Room.inMemoryDatabaseBuilder(context,AppDatabase::class.java).build(),ApiClient(server.url("/").toString()),false)
        db=Room.inMemoryDatabaseBuilder(context,CrisisDatabase::class.java).build()
        pid=api.cacheUser(json("userid" to uid,"nombre" to "Synthetic","tipo" to "paciente")).id
        api.credentials.save(ApiSession(pid,uid,"test-token",System.currentTimeMillis()+600000,api.client.baseUrl))
        api.sessionManager.saveSession(pid)
    }
    @After fun teardown() = runBlocking {
        api.credentials.clear(); api.sessionManager.clearSession(); api.db.close(); db.close(); server.shutdown()
    }
    @Test fun anotherPhoneRecoversConfirmedCrisisWithoutAlertsTrainingOrDuplicateUploads() = runBlocking {
        val history=CrisisRemoteHistory(api,db)
        repeat(2) { server.enqueue(MockResponse().setBody(response())); history.pull(api.active(),pid) }
        val rows=db.dao().crisisHistory(pid,100).first()
        assertEquals(1,rows.size)
        val event=rows.single()
        assertTrue(event.synced); assertFalse(event.alertPending); assertFalse(event.feedbackPending)
        assertEquals(45,event.durationMinutes); assertEquals("Moderado",event.sleepImpact)
        assertTrue(db.dao().pending(pid).isEmpty()); assertTrue(db.dao().feedback(pid).isEmpty())
        assertNotNull(event.serverVerifiedAtMs)
        assertNull(event.serverConfirmedAtMs) // A GET is distinct from this phone's POST receipt.
        val state=db.dao().state(pid)!!
        assertNotNull(state.lastVerifiedAtMs)
        assertEquals(0L,state.lastObservationAt); assertEquals(-1,state.modelVersion)
        assertEquals(CrisisMath.emptyBaseline().toString(),state.baselineJson)
        val request=server.takeRequest()
        assertEquals("/api/v1/pacientes/$uid/crisis?limit=100&offset=0",request.path)
        assertEquals("Bearer test-token",request.getHeader("Authorization"))
        assertFalse(JSONObject(event.payloadJson).has("is_crisis"))
    }
    @Test fun downloadPreservesUnacknowledgedEventAndPendingLocalFeedback() = runBlocking {
        val local=CrisisEvent(eid,pid,123456789L,payload().toString(),durationMinutes=8,sleepImpact="Leve",alertPending=true)
        db.dao().insert(local)
        server.enqueue(MockResponse().setBody(response()))
        CrisisRemoteHistory(api,db).pull(api.active(),pid)
        assertEquals(local,db.dao().event(eid))
        val feedback=local.copy(synced=true,feedbackId="99999999-9999-4999-8999-999999999999",feedbackPending=true,feedbackLabel=0,alertPending=false)
        db.dao().update(feedback)
        server.enqueue(MockResponse().setBody(response()))
        CrisisRemoteHistory(api,db).pull(api.active(),pid)
        assertEquals(feedback,db.dao().event(eid)!!.copy(serverVerifiedAtMs=null))
        assertNotNull(db.dao().event(eid)!!.serverVerifiedAtMs)
    }
    @Test fun collidingRemoteEventCannotMoveAnotherPatientsRecord() = runBlocking {
        val local=CrisisEvent(eid,pid+1,123456789L,payload().toString(),synced=true)
        db.dao().insert(local)
        server.enqueue(MockResponse().setBody(response()))
        try { CrisisRemoteHistory(api,db).pull(api.active(),pid); fail() } catch(_: IllegalArgumentException) { }
        assertEquals(local,db.dao().event(eid))
        assertTrue(db.dao().crisisHistory(pid,100).first().isEmpty())
    }
    @Test fun detailsTravelSeparatelyFromImmutableModelFeatures() {
        val original=payload().toString()
        val row=CrisisEvent(eid,1,123456789L,original,durationMinutes=45,sleepImpact="Moderado")
        val request=crisisSyncRequest(listOf(row))
        assertEquals(original,request.getJSONArray("events").getJSONObject(0).toString())
        assertEquals("Moderado",request.getJSONArray("details").getJSONObject(0).getString("sleep_impact"))
        assertEquals(eid,request.getJSONArray("details").getJSONObject(0).getString("event_id"))
        assertEquals(0,crisisSyncRequest(emptyList()).getJSONArray("events").length())
    }
}
