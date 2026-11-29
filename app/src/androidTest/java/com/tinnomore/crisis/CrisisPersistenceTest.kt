package com.tinnomore.crisis

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CrisisPersistenceTest {
    @Test fun historyContainsAllCrisesButNoRoutineObservations() = runBlocking {
        val db=Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(),CrisisDatabase::class.java).build()
        try {
            val dao=db.dao()
            repeat(30) { dao.insert(CrisisEvent("routine_$it",1,100L+it,"{}")) }
            dao.insert(CrisisEvent("manual_old",1,50,"{}",kind="manual"))
            dao.insert(CrisisEvent("manual_new",1,200,"{}",kind="manual"))
            dao.insert(CrisisEvent("confirmed",1,300,"{}",feedbackLabel=1))
            dao.insert(CrisisEvent("denied",1,400,"{}",feedbackLabel=0))
            dao.insert(CrisisEvent("another_patient",2,500,"{}",kind="manual"))
            assertEquals(listOf("confirmed","manual_new"),dao.crisisHistory(1,2).first().map { it.eventId })
            assertEquals(listOf("confirmed","manual_new","manual_old"),dao.crisisHistory(1,20).first().map { it.eventId })
        } finally { db.close() }
    }

    @Test fun migrateV1WithoutLosingSavedCrises() = runBlocking {
        val context=ApplicationProvider.getApplicationContext<android.content.Context>()
        val name="hu02_migration_test.db"
        context.deleteDatabase(name)
        val schema=JSONObject(androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().context.assets
            .open("com.tinnomore.crisis.CrisisDatabase/1.json").bufferedReader().readText()).getJSONObject("database")
        val file=context.getDatabasePath(name)
        file.parentFile!!.mkdirs()
        android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(file,null).use { old ->
            val tables=schema.getJSONArray("entities")
            for(i in 0 until tables.length()) {
                val table=tables.getJSONObject(i)
                val tableName=table.getString("tableName")
                old.execSQL(table.getString("createSql").replace("\${TABLE_NAME}",tableName))
                val indices=table.optJSONArray("indices")?:org.json.JSONArray()
                for(j in 0 until indices.length()) old.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}",tableName))
            }
            old.execSQL("CREATE TABLE room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)")
            old.execSQL("INSERT INTO room_master_table VALUES(42,?)",arrayOf(schema.getString("identityHash")))
            old.execSQL("INSERT INTO crisis_outbox(eventId,patientId,capturedAtMs,payloadJson,synced,alertPending,feedbackSynced,feedbackPending) VALUES(?,?,?,?,1,0,0,0)",
                arrayOf<Any>("before",1,123,"{\"kind\": \"manual\", \"intensity\": 7}"))
            old.version=1
        }
        val db=Room.databaseBuilder(context,CrisisDatabase::class.java,name).addMigrations(CrisisDatabase.MIGRATION_1_2,CrisisDatabase.MIGRATION_2_3,CrisisDatabase.MIGRATION_3_4,CrisisDatabase.MIGRATION_4_5).build()
        try {
            val row=db.dao().crisisHistory(1,20).first().single()
            assertEquals("before",row.eventId)
            assertEquals("manual",row.kind)
            assertTrue(row.synced)
            assertEquals(7,JSONObject(row.payloadJson).getInt("intensity"))
        } finally { db.close(); context.deleteDatabase(name) }
    }

    @Test fun outboxIsolationFeedbackAndAcknowledgement() = runBlocking {
        val db=Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(),CrisisDatabase::class.java).build()
        try {
            val dao=db.dao()
            dao.insert(CrisisEvent("a",1,100,"{}",alertPending=true))
            dao.insert(CrisisEvent("b",2,100,"{}",alertPending=true))
            assertEquals(listOf("a"),dao.pending(1).map { it.eventId })
            dao.acknowledge(2,listOf("a"))
            assertEquals(1,dao.pending(1).size)
            assertEquals(0,dao.answer(2,"a","f",1))
            assertEquals(1,dao.answer(1,"a","f",0))
            assertEquals(0,dao.answer(1,"a","f2",1))
            assertTrue(dao.feedback(1).isEmpty())
            dao.acknowledge(1,listOf("a"))
            assertEquals(0,dao.feedback(1).single().feedbackLabel)
            dao.acknowledgeFeedback(1,"f")
            assertTrue(dao.feedback(1).isEmpty())
            assertEquals(1,dao.pending(2).size)
        } finally { db.close() }
    }
}
