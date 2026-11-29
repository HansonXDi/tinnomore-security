package com.tinnomore.crisis

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CrisisDeliveryProofTest {
    @Test fun attemptsAndErrorsNeverBecomeServerConfirmations() = runBlocking {
        val db=Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(),CrisisDatabase::class.java).build()
        try {
            val dao=db.dao()
            dao.insert(CrisisEvent("first",1,10,"{}",kind="manual"))
            dao.insert(CrisisEvent("second",1,20,"{}",kind="manual"))
            dao.insert(CrisisEvent("other-account",2,30,"{}",kind="manual"))
            dao.attempted(1,listOf("first","second"),1000)
            dao.reject(1,listOf("second"),"HTTP 422")
            assertEquals(CrisisDeliverySummary(1,0,1),dao.deliverySummary(1).first())
            assertNull(dao.latestReceipt(1).first())
            assertNull(dao.event("first")!!.serverConfirmedAtMs)
            dao.acknowledge(2,listOf("first"),1500)
            assertNull(dao.event("first")!!.serverConfirmedAtMs)
            dao.acknowledge(1,listOf("first"),2000)
            assertEquals(CrisisDeliverySummary(0,1,1),dao.deliverySummary(1).first())
            assertEquals(2000L,dao.latestReceipt(1).first()!!.serverConfirmedAtMs)
            assertEquals(1000L,dao.event("second")!!.lastAttemptAtMs)
            assertNull(dao.event("second")!!.serverConfirmedAtMs)
        } finally { db.close() }
    }

    @Test fun onlyMatchingExplicitAcknowledgementsCanConfirmAnUpload() {
        val sent=listOf(CrisisEvent("first",1,10,"{}"),CrisisEvent("second",1,20,"{}"))
        val valid=JSONObject().put("accepted_event_ids",JSONArray(listOf("first","other-account","first")))
        assertEquals(listOf("first"),crisisAcknowledgements(valid,sent))
        listOf(emptyList(),listOf("other-account")).forEach { ack ->
            try {
                crisisAcknowledgements(JSONObject().put("accepted_event_ids",JSONArray(ack)),sent)
                fail("HTTP success without a matching ACK must not confirm the upload")
            } catch(_: java.io.IOException) { }
        }
    }

    @Test fun v3UpgradePreservesClinicalDataWithoutInventingReceiptTimes() = runBlocking {
        val context=ApplicationProvider.getApplicationContext<Context>()
        val name="crisis_delivery_migration.db"
        context.deleteDatabase(name)
        val schema=JSONObject(InstrumentationRegistry.getInstrumentation().context.assets
            .open("com.tinnomore.crisis.CrisisDatabase/3.json").bufferedReader().readText()).getJSONObject("database")
        val file=context.getDatabasePath(name)
        file.parentFile!!.mkdirs()
        val payload="{\"kind\":\"manual\",\"intensity\":9}"
        android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(file,null).use { old ->
            val tables=schema.getJSONArray("entities")
            for(i in 0 until tables.length()) {
                val table=tables.getJSONObject(i)
                val tableName=table.getString("tableName")
                old.execSQL(table.getString("createSql").replace("\${TABLE_NAME}",tableName))
                val indices=table.optJSONArray("indices")?:JSONArray()
                for(j in 0 until indices.length()) old.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}",tableName))
            }
            old.execSQL("CREATE TABLE room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)")
            old.execSQL("INSERT INTO room_master_table VALUES(42,?)",arrayOf(schema.getString("identityHash")))
            old.execSQL("INSERT INTO crisis_outbox(eventId,patientId,capturedAtMs,payloadJson,synced,alertPending,feedbackSynced,feedbackPending,kind,durationMinutes,sleepImpact) VALUES(?,?,?,?,1,0,0,0,'manual',45,'Moderado')",
                arrayOf<Any>("before",1,123,payload))
            old.execSQL("INSERT INTO crisis_patient_state(patientId,baselineJson,lastObservationAt,lastAlertAt,modelVersion,status) VALUES(1,?,321,0,-1,'Estado anterior')",
                arrayOf(CrisisMath.emptyBaseline().toString()))
            old.version=3
        }
        val db=Room.databaseBuilder(context,CrisisDatabase::class.java,name).addMigrations(CrisisDatabase.MIGRATION_3_4,CrisisDatabase.MIGRATION_4_5).build()
        try {
            val event=db.dao().event("before")!!
            assertEquals(payload,event.payloadJson)
            assertTrue(event.synced); assertEquals(45,event.durationMinutes); assertEquals("Moderado",event.sleepImpact)
            assertNull(event.lastAttemptAtMs); assertNull(event.serverConfirmedAtMs); assertNull(event.serverVerifiedAtMs)
            val state=db.dao().state(1)!!
            assertEquals(321L,state.lastObservationAt); assertEquals("Estado anterior",state.status)
            assertNull(state.lastAttemptAtMs); assertNull(state.lastConfirmedAtMs); assertNull(state.lastVerifiedAtMs)
        } finally { db.close(); context.deleteDatabase(name) }
    }
}
