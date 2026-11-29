package com.tinnomore.remote

import com.tinnomore.data.remote.*
import com.tinnomore.data.db.entity.*
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class ApiContractTest {
    @Test fun loginUsesCorreoAndPasswordAndAuthenticatedCallsUseBearer() = runBlocking {
        val server=MockWebServer()
        server.start()
        try {
            val client=ApiClient(server.url("/").toString())
            server.enqueue(MockResponse().setBody("{\"access_token\":\"test-token\",\"expires_in\":900}"))
            client.request("POST","api/v1/auth/login",json("correo" to "paciente@example.com","password" to "synthetic-password"))
            val login=server.takeRequest()
            assertEquals("/api/v1/auth/login",login.path)
            assertNull(login.getHeader("Authorization"))
            assertEquals("paciente@example.com",com.google.gson.JsonParser.parseString(login.body.readUtf8()).asJsonObject["correo"].asString)
            server.enqueue(MockResponse().setBody("{}"))
            client.request("GET","api/v1/users/me",token="test-token")
            assertEquals("Bearer test-token",server.takeRequest().getHeader("Authorization"))
        } finally { server.shutdown() }
    }

    @Test fun listsLoadEveryPage() = runBlocking {
        val server=MockWebServer(); server.start()
        try {
            server.enqueue(MockResponse().setBody((0 until 100).joinToString(",","[","]") { "{\"n\":$it}" }))
            server.enqueue(MockResponse().setBody("[{\"n\":100}]"))
            assertEquals(101,ApiClient(server.url("/").toString()).pages("api/v1/users","token").size)
            assertEquals("/api/v1/users?limit=100&offset=0",server.takeRequest().path)
            assertEquals("/api/v1/users?limit=100&offset=100",server.takeRequest().path)
        } finally { server.shutdown() }
    }

    @Test fun deniedDeletesDoNotLookSuccessful() = runBlocking {
        val server=MockWebServer(); server.start()
        try {
            server.enqueue(MockResponse().setResponseCode(403).setBody("{\"detail\":\"retention policy\"}"))
            try { ApiClient(server.url("/").toString()).request("DELETE","record",token="token"); fail() }
            catch(e: ApiException) { assertEquals(403,e.status); assertTrue(e.message!!.contains("conservación")) }
        } finally { server.shutdown() }
    }

    @Test fun redirectsCannotSendBearerToAnotherHost() = runBlocking {
        val server=MockWebServer(); server.start()
        try {
            server.enqueue(MockResponse().setResponseCode(302).addHeader("Location","https://example.com/"))
            try { ApiClient(server.url("/").toString()).request("GET","api/v1/users/me",token="private"); fail() }
            catch(e: ApiException) { assertEquals(302,e.status) }
            assertEquals(1,server.requestCount)
        } finally { server.shutdown() }
    }

    @Test fun symptomKeepsAccentedWireNameAndExplicitZero() {
        val payload=RecordCodec.encode(SymptomEntry(patientId=1,timestamp=0,intensity=4,durationMinutes=0,sleepImpact=0,concentrationImpact=3))
        assertEquals(0,payload["impacto_sueño"].asInt)
        assertEquals("1970-01-01T00:00:00Z",payload["registrado"].asString)
        assertFalse(payload.has("patientId"))
    }
    @Test fun missingClinicalFieldsAreNeverFabricated() {
        try { RecordCodec.encode(SymptomEntry(patientId=1,intensity=4,durationMinutes=null,sleepImpact=null,concentrationImpact=null)); fail() }
        catch(_: IllegalArgumentException) { }
        try { RecordCodec.encode(MedicationEntry(patientId=1,name="Test",dose="1 mg",notes=null)); fail() }
        catch(_: IllegalArgumentException) { }
    }
    @Test fun audiometryUsesSixAliasesAndSpanishEar() {
        val row=AudiometryProfile(patientId=1,timestamp=0,affectedEar="RIGHT",channelData="250:10,500:20,1000:30,2000:40,4000:50,8000:60")
        val encoded=RecordCodec.encode(row)
        assertEquals("derecho",encoded["oido"].asString)
        assertEquals(30,encoded["1k"].asInt)
        assertEquals(row.channelData,(RecordCodec.decode("audiometrias",encoded,1) as AudiometryProfile).channelData)
    }
    @Test fun therapyKeepsExactLocalSecondsWhenServerMinutesAgree() {
        val row=TherapySession(patientId=1,timestamp=0,notchFrequency=4000,intensityDb=-6.4f,durationSeconds=119)
        val encoded=RecordCodec.encode(row)
        assertEquals(1,encoded["duracion_minutos"].asInt)
        assertEquals(-6,encoded["intensidad"].asInt)
        val restored=RecordCodec.decode("terapias",encoded,1,existing=row) as TherapySession
        assertEquals(119,restored.durationSeconds)
        assertEquals(-6.4f,restored.intensityDb,0.01f)
        encoded.addProperty("duracion_minutos",3)
        assertEquals(180,(RecordCodec.decode("terapias",encoded,1,existing=row) as TherapySession).durationSeconds)
    }
    @Test fun treatmentRoundTripPreservesFrequencyAndEndDate() {
        val row=MedicationEntry(patientId=1,timestamp=0,name="Test",dose="1 mg",notes="",frequency="Cada 12 horas",endDate="1970-01-02")
        val restored=RecordCodec.decode("tratamientos",RecordCodec.encode(row),1) as MedicationEntry
        assertEquals(row,restored)
    }
}
