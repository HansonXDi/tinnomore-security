package com.tinnomore.progress

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tinnomore.crisis.CrisisDatabase
import com.tinnomore.crisis.CrisisEvent
import com.tinnomore.data.db.AppDatabase
import com.tinnomore.data.db.entity.CrisisRecord
import com.tinnomore.data.db.entity.SymptomEntry
import com.tinnomore.data.db.entity.TherapySession
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PatientProgressDatabaseTest {
    private lateinit var app: AppDatabase
    private lateinit var crisis: CrisisDatabase

    @Before fun createDatabases() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        app = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        crisis = Room.inMemoryDatabaseBuilder(context, CrisisDatabase::class.java).build()
    }

    @After fun closeDatabases() { app.close(); crisis.close() }

    @Test fun completeRoomHistoryScopesPatientAndUpdatesAfterLocalSave() = runBlocking {
        val now = System.currentTimeMillis()
        val from = now - 100_000
        val repository = PatientProgressRepository(app.therapySessionDao(), crisis.dao(), app.crisisRecordDao(), app.symptomDao()) { now }
        (1..7).forEach {
            app.therapySessionDao().insert(TherapySession(patientId = 1, timestamp = from + it * 100,
                notchFrequency = 4000, intensityDb = .1f, durationSeconds = 60))
        }
        app.therapySessionDao().insert(TherapySession(patientId = 2, timestamp = now - 100,
            notchFrequency = 4000, intensityDb = .1f, durationSeconds = 999))
        app.therapySessionDao().insert(TherapySession(patientId = 1, timestamp = from - 1,
            notchFrequency = 4000, intensityDb = .1f, durationSeconds = 999))
        app.crisisRecordDao().insert(CrisisRecord(patientId = 1, timestamp = now - 500,
            audioFilePath = null, maxDecibels = 45f, therapyModified = false, modifiedIntensity = null))
        crisis.dao().insert(CrisisEvent("other", 2, now - 100, "{}", kind = "manual"))
        crisis.dao().insert(CrisisEvent("routine", 1, now - 100, "{}"))
        app.symptomDao().insert(SymptomEntry(patientId = 2, timestamp = now - 100, intensity = 8,
            durationMinutes = null, sleepImpact = null, concentrationImpact = null))
        val flow = repository.watch(1, ProgressWindow(from, now))
        val initial = withTimeout(5000) { flow.first() }
        assertEquals(7, initial.sessions.size)
        assertEquals(420L, initial.therapySeconds)
        assertEquals(0, initial.crisisCount)
        assertEquals(1, initial.noiseAnalyses.size)
        assertTrue(initial.symptoms.isEmpty())
        val updated = async { withTimeout(5000) { flow.first { it.crisisCount == 1 } } }
        crisis.dao().insert(CrisisEvent("new", 1, now, "{}", kind = "manual", durationMinutes = 20, sleepImpact = "Alto"))
        val result = updated.await()
        assertEquals("new", (result.history.first() as HistoryRecord.Crisis).event.eventId)
        assertEquals(20, result.crises.single().durationMinutes)
        assertEquals("Alto", result.crises.single().sleepImpact)
    }
}
