package com.tinnomore.crisis

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CrisisDetailsMigrationTest {
    @Test fun v2MigrationPreservesImmutablePendingPayloadAndAllowsOptionalDetails() = runBlocking {
        val context=ApplicationProvider.getApplicationContext<android.content.Context>()
        val name="hu07_migration_test.db"
        context.deleteDatabase(name)
        val schema=JSONObject(InstrumentationRegistry.getInstrumentation().context.assets
            .open("com.tinnomore.crisis.CrisisDatabase/2.json").bufferedReader().readText()).getJSONObject("database")
        val file=context.getDatabasePath(name)
        file.parentFile!!.mkdirs()
        val payload="{\"kind\":\"manual\",\"intensity\":7}"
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
            old.execSQL("INSERT INTO crisis_outbox(eventId,patientId,capturedAtMs,payloadJson,synced,alertPending,feedbackSynced,feedbackPending,kind) VALUES(?,?,?,?,0,0,0,0,'manual')",
                arrayOf<Any>("old",1,123,payload))
            old.version=2
        }
        val db=Room.databaseBuilder(context,CrisisDatabase::class.java,name).addMigrations(CrisisDatabase.MIGRATION_2_3,CrisisDatabase.MIGRATION_3_4,CrisisDatabase.MIGRATION_4_5).build()
        try {
            val old=db.dao().pending(1).single()
            assertEquals(payload,old.payloadJson)
            assertNull(old.durationMinutes)
            assertNull(old.sleepImpact)
            db.dao().insert(CrisisEvent("new",1,456,"{}",kind="manual",durationMinutes=45,sleepImpact="Alto"))
            db.dao().insert(CrisisEvent("other",2,999,"{}",kind="manual"))
            db.dao().insert(CrisisEvent("observation",1,999,"{}"))
            val recent=db.dao().recordsSince(1,124).first().single()
            assertEquals("new",recent.eventId)
            assertEquals(45,recent.durationMinutes)
            assertEquals("Alto",recent.sleepImpact)
        } finally { db.close(); context.deleteDatabase(name) }
    }
}
