package com.tinnomore.access

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tinnomore.data.db.AppDatabase
import com.tinnomore.data.db.LegacyDatabaseMigrations
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LegacyDatabaseMigrationTest {
    @Test fun actualV2SchemaKeepsAccountsAndTherapyWhenUpgradingToV6()=runBlocking {
        val context=ApplicationProvider.getApplicationContext<android.content.Context>()
        val name="legacy_v2_preserve_test.db"
        context.deleteDatabase(name)
        val sql=InstrumentationRegistry.getInstrumentation().context.assets.open("legacy-v2-schema.sql").bufferedReader().readText()
        val file=context.getDatabasePath(name); file.parentFile!!.mkdirs()
        android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(file,null).use { old ->
            sql.split(';').filter { it.isNotBlank() }.forEach(old::execSQL)
            old.execSQL("INSERT INTO users VALUES(41,'Paciente previo','12345678-5','previo@test.cl','legacy','PATIENT')")
            old.execSQL("INSERT INTO therapy_sessions VALUES(71,41,12345,4000,-12.0,120)")
            old.execSQL("INSERT INTO symptoms VALUES(31,41,12345,7,30,6,4)")
            old.version=2
        }
        val db=Room.databaseBuilder(context,AppDatabase::class.java,name).addMigrations(*LegacyDatabaseMigrations.all, com.tinnomore.data.remote.API_MIGRATION).build()
        try {
            assertEquals("Paciente previo",db.userDao().getUserById(41)?.name)
            val therapy=db.therapySessionDao().getRecentForPatient(41).first().single()
            assertEquals(71L,therapy.id)
            assertEquals(120,therapy.durationSeconds)
            assertEquals(1f,therapy.widthOctaves)
            assertEquals("PINK",therapy.noiseType)
            assertEquals(1,db.symptomDao().getSymptomsForPatient(41).first().size)
            assertTrue(db.therapyProfileDao().getAllForPatient(41).first().isEmpty())
            assertTrue(db.patientSpecialistAssignmentDao().getAllAssignments().first().isEmpty())
        } finally { db.close(); context.deleteDatabase(name) }
    }
}

