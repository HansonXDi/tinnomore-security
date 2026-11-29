package com.tinnomore.remote

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkManager
import androidx.work.testing.TestListenableWorkerBuilder
import com.google.gson.JsonParser
import com.tinnomore.data.db.AppDatabase
import com.tinnomore.data.db.entity.*
import com.tinnomore.data.remote.*
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ApiIntegrationTest {
    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var server: MockWebServer
    private lateinit var api: ApiRuntime
    private val uuid="11111111-1111-4111-8111-111111111111"
    private val recordUuid="22222222-2222-4222-8222-222222222222"
    private fun me()="""{"userid":"$uuid","nombre":"Paciente sintético","rut":"12345678-5","correo":"test@example.com","tipo":"paciente"}"""

    @Before fun setup() = runBlocking {
        context=ApplicationProvider.getApplicationContext()
        check(context.packageName.endsWith(".apiqa")) { "Run only the isolated apiQa variant" }
        WorkManager.getInstance(context).cancelAllWork().result.get()
        db=Room.inMemoryDatabaseBuilder(context,AppDatabase::class.java).build()
        server=MockWebServer(); server.start()
        api=ApiRuntime(context,db,ApiClient(server.url("/").toString()),false)
        api.credentials.clear(); api.sessionManager.clearSession()
    }
    @After fun teardown() = runBlocking {
        api.credentials.clear(); api.sessionManager.clearSession(); db.close(); server.shutdown()
    }
    private suspend fun signedIn(): User {
        val user=api.cacheUser(JsonParser.parseString(me()).asJsonObject)
        api.credentials.save(ApiSession(user.id,uuid,"test-token",System.currentTimeMillis()+600000,api.client.baseUrl))
        api.sessionManager.saveSession(user.id)
        return user
    }
    /** 0.5.10: al vencer el token (15 min en el servidor actual) el paciente no vuelve al login. */
    @Test fun expiredPatientTokenKeepsLocalSessionAndAsksToReconnect() = runBlocking {
        val user=signedIn()
        api.credentials.save(api.credentials.read()!!.copy(expiresAt=System.currentTimeMillis()-1))
        assertEquals(user.id,api.restore()!!.id)
        assertEquals(user.id,api.sessionManager.savedUserId.first())
        assertTrue(api.needsReauth.value)
        server.enqueue(MockResponse().setBody("""{"access_token":"new-token","expires_in":900}"""))
        server.enqueue(MockResponse().setBody(me()))
        assertEquals(user.id,api.login("test@example.com","SyntheticPassword!1").id)
        assertFalse(api.needsReauth.value)
        assertEquals("new-token",api.credentials.read()!!.token)
    }

    @Test fun loginNeverMergesAnOldLocalUserWithSameEmail() = runBlocking {
        val old=db.userDao().insert(User(name="Local",rut="12345678-5",email="test@example.com",password="legacy",role=UserRole.PATIENT))
        server.enqueue(MockResponse().setBody("""{"access_token":"test-token","expires_in":900}"""))
        server.enqueue(MockResponse().setBody(me()))
        val user=api.login("test@example.com","SyntheticPassword!1")
        assertNotEquals(old,user.id)
        assertEquals("legacy",db.userDao().getUserById(old)!!.password)
        assertEquals(uuid,api.remote(user.id))
        assertEquals("!REMOTE_ACCOUNT!",user.password)
        assertEquals("test-token",api.credentials.read()!!.token)
    }
    @Test fun repeatedSyncSendsOnePostThenOnlyPutsForEdits() = runBlocking {
        val user=signedIn()
        val row=SymptomEntry(patientId=user.id,timestamp=0,intensity=3,durationMinutes=5,sleepImpact=1,concentrationImpact=2)
        val id=db.symptomDao().insert(row)
        server.enqueue(MockResponse().setResponseCode(201).setBody("""{"sintoma_id":"$recordUuid"}"""))
        val sync=ClinicalSync(api)
        sync.push(api.active()); sync.push(api.active())
        assertEquals(1,server.requestCount)
        assertEquals("POST",server.takeRequest().method)
        db.symptomDao().update(row.copy(id=id,intensity=8))
        server.enqueue(MockResponse().setBody("""{"sintoma_id":"$recordUuid"}"""))
        sync.push(api.active())
        val update=server.takeRequest()
        assertEquals("PUT",update.method)
        assertTrue(update.path!!.endsWith(recordUuid))
        assertEquals(8,JsonParser.parseString(update.body.readUtf8()).asJsonObject["intensidad"].asInt)
    }
    @Test fun restrictedDirectoryCannotReusePersonalFieldsFromAnAdminCache() = runBlocking {
        val full=api.cacheUser(JsonParser.parseString(me()).asJsonObject)
        val limited=api.cacheUser(json("userid" to uuid,"nombre" to full.name),UserRole.PATIENT)
        assertEquals(full.id,limited.id)
        assertEquals("",limited.email)
        assertEquals("",limited.rut)
    }
    @Test fun loginAndRestoreRemoveSpecialistGrantsUntilRevalidated() = runBlocking {
        val patient=api.cacheUser(JsonParser.parseString(me()).asJsonObject)
        val specialistUuid="33333333-3333-4333-8333-333333333333"
        val specialistJson="""{"userid":"$specialistUuid","nombre":"Especialista sintético","rut":"87654321-0","correo":"specialist@example.com","tipo":"especialista"}"""
        val specialist=api.cacheUser(JsonParser.parseString(specialistJson).asJsonObject)
        val assignments=db.patientSpecialistAssignmentDao()
        val grant=PatientSpecialistAssignment(patientId=patient.id,specialistId=specialist.id)
        assignments.insert(grant)
        assertTrue(assignments.watchAccess(specialist.id,patient.id).first())
        server.enqueue(MockResponse().setBody("""{"access_token":"specialist-token","expires_in":900}"""))
        server.enqueue(MockResponse().setBody(specialistJson))
        assertEquals(specialist.id,api.login("specialist@example.com","SyntheticPassword!1").id)
        assertFalse(assignments.watchAccess(specialist.id,patient.id).first())

        // Simulate a saved grant from the previous process. /users/me alone cannot
        // establish whether the patient has since withdrawn that relationship.
        assignments.insert(grant)
        api.sessionManager.clearSession()
        server.enqueue(MockResponse().setBody(specialistJson))
        assertEquals(specialist.id,api.restore()!!.id)
        assertFalse(assignments.watchAccess(specialist.id,patient.id).first())
        assertEquals(specialist.id,api.sessionManager.savedUserId.first())
    }
    @Test fun crashDuringPostDoesNotResendOrDiscardLocalData() = runBlocking {
        val user=signedIn()
        val row=SymptomEntry(patientId=user.id,intensity=3,durationMinutes=5,sleepImpact=1,concentrationImpact=2)
        val id=db.symptomDao().insert(row)
        api.cache.record(ApiRecordLink("sintomas",id,user.id,attemptedPayload=RecordCodec.encode(row).toString(),sending=true))
        ClinicalSync(api).push(api.active())
        assertEquals(0,server.requestCount)
        assertNotNull(db.symptomDao().getById(id))
        assertTrue(api.cache.record("sintomas",id)!!.error!!.contains("duplicados"))
    }
    @Test fun revocationBetweenDirectoryAndRecordsClosesCachedSpecialistAccess() = runBlocking {
        val patient=api.cacheUser(JsonParser.parseString(me()).asJsonObject)
        val specialistUuid="33333333-3333-4333-8333-333333333333"
        val specialistJson="""{"userid":"$specialistUuid","nombre":"Especialista","correo":"specialist@example.com","rut":"87654321-0","tipo":"especialista"}"""
        val specialist=api.cacheUser(JsonParser.parseString(specialistJson).asJsonObject)
        api.credentials.save(ApiSession(specialist.id,specialistUuid,"specialist-token",System.currentTimeMillis()+600000,api.client.baseUrl))
        api.sessionManager.saveSession(specialist.id)
        server.dispatcher=object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path=="/api/v1/users/me" -> MockResponse().setBody(specialistJson)
                request.path!!.startsWith("/api/v1/pacientes?") -> MockResponse().setBody("[${me()}]")
                request.path!!.startsWith("/api/v1/especialistas?") -> MockResponse().setBody("[]")
                request.path!!.startsWith("/api/v1/asignaciones?") -> MockResponse().setBody("""[{"asignacion_id":"qa-accepted","solicitado_por":"qa-patient","estado":"accepted","paciente_id":"$uuid","especialista_id":"$specialistUuid","fecha_inicio":"2020-01-01","fecha_fin":null}]""")
                else -> MockResponse().setResponseCode(403)
            }
        }
        val original=ApiRuntime.instance
        try {
            ApiRuntime.instance=api
            TestListenableWorkerBuilder<ApiSyncWorker>(context).build().doWork()
            assertFalse(db.patientSpecialistAssignmentDao().watchAccess(specialist.id,patient.id).first())
            assertTrue(api.status.value.contains("no permite"))
        } finally { ApiRuntime.instance=original }
    }
    @Test fun uncertainPostPausesOnlyItsResourcePullAndKeepsOneLocalCopy() = runBlocking {
        val user=signedIn()
        val row=SymptomEntry(patientId=user.id,timestamp=0,intensity=3,durationMinutes=5,sleepImpact=1,concentrationImpact=2)
        val id=db.symptomDao().insert(row)
        val sent=RecordCodec.encode(row)
        api.cache.record(ApiRecordLink("sintomas",id,user.id,attemptedPayload=sent.toString(),sending=true))
        val committed=sent.deepCopy().apply { addProperty("sintoma_id",recordUuid); addProperty("userid",uuid) }
        server.dispatcher=object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = MockResponse().setBody(
                if(request.path!!.contains("/sintomas?")) "[$committed]" else "[]")
        }
        val sync=ClinicalSync(api)
        sync.push(api.active())
        sync.pull(api.active(),user.id)
        assertEquals(4,server.requestCount)
        repeat(4) { assertFalse(server.takeRequest().path!!.contains("/sintomas?")) }
        assertEquals(1,sync.rows("sintomas",user.id).size)
        assertTrue(api.cache.record("sintomas",id)!!.sending)
        assertTrue(api.cache.problems(user.id)>0)
    }
    @Test fun serverRetentionRejectionPreservesLocalMedication() = runBlocking {
        val user=signedIn()
        val id=db.medicationDao().insert(MedicationEntry(patientId=user.id,name="Test",dose="1 mg",notes=null,frequency="Diaria"))
        api.cache.record(ApiRecordLink("tratamientos",id,user.id,remoteId=recordUuid))
        server.enqueue(MockResponse().setResponseCode(403))
        try { ClinicalSync(api).delete("tratamientos",id,user.id); fail() } catch(e: ApiException) { assertEquals(403,e.status) }
        assertNotNull(api.cache.record("tratamientos",id))
        assertEquals(1,ClinicalSync(api).rows("tratamientos",user.id).size)
    }
    @Test fun migrateOriginalVersionSixWithoutLosingRows() {
        val name="api-migration-test.db"
        context.deleteDatabase(name)
        val raw=context.openOrCreateDatabase(name,Context.MODE_PRIVATE,null)
        val assets=InstrumentationRegistry.getInstrumentation().context.assets
        val schema=assets.open("com.tinnomore.data.db.AppDatabase/6.json").bufferedReader().use { JsonParser.parseReader(it).asJsonObject["database"].asJsonObject }
        schema["entities"].asJsonArray.forEach { entity ->
            val o=entity.asJsonObject
            raw.execSQL(o["createSql"].asString.replace("\${TABLE_NAME}",o["tableName"].asString))
            o["indices"]?.asJsonArray?.forEach { raw.execSQL(it.asJsonObject["createSql"].asString.replace("\${TABLE_NAME}",o["tableName"].asString)) }
        }
        raw.execSQL("INSERT INTO users(id,name,rut,email,password,role) VALUES(73,'Legacy','12345678-5','legacy@example.com','legacy','PATIENT')")
        raw.version=6; raw.close()
        val migrated=Room.databaseBuilder(context,AppDatabase::class.java,name).addMigrations(API_MIGRATION).build()
        runBlocking { assertEquals("Legacy",migrated.userDao().getUserById(73)!!.name); assertNull(migrated.apiCacheDao().user(73)) }
        migrated.close(); context.deleteDatabase(name)
    }
}
