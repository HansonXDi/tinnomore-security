package com.tinnomore.widget

import android.app.Application
import androidx.compose.material3.Text
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tinnomore.MainActivity
import com.tinnomore.data.SessionManager
import com.tinnomore.data.db.AppDatabase
import com.tinnomore.data.db.entity.User
import com.tinnomore.data.db.entity.UserRole
import com.tinnomore.service.TherapyPlaybackService
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TherapyPlaybackTest {
    @get:Rule val compose=createComposeRule()
    private val app=ApplicationProvider.getApplicationContext<Application>()
    private val db=AppDatabase.getDatabase(app)
    private val sessions=SessionManager(app)
    private var patient=0L
    private var previous:Long?=null
    private val widgetId=930021
    private val staleWidgetId=930022
    @Before fun setup()=runBlocking {
        previous=sessions.savedUserId.first()
        patient=db.userDao().insert(User(name="Widget test",rut="widget-${System.nanoTime()}",email="widget-${System.nanoTime()}@test.cl",password="test",role=UserRole.PATIENT))
        sessions.saveSession(patient)
        TherapyWidgetStore(app).bind(widgetId,patient)
        compose.setContent { Text("Prueba de terapia desde widget") }
    }
    @After fun cleanup()=runBlocking {
        withContext(Dispatchers.Main) { TherapyPlaybackService.stopForLogout(app) }
        delay(200)
        TherapyWidgetStore(app).remove(widgetId); TherapyWidgetStore(app).remove(staleWidgetId)
        if(previous==null) sessions.clearSession() else sessions.saveSession(previous!!)
        db.userDao().getUserById(patient)?.let { db.userDao().delete(it) }
        Unit
    }
    private suspend fun awaitState(predicate:(TherapyPlaybackSnapshot)->Boolean):TherapyPlaybackSnapshot =
        withTimeout(20000) { TherapyPlaybackState.state.first(predicate) }

    @Test fun widgetRequiresAConfiguredProfileAndDoesNotOpenFullApp()=runBlocking {
        assertNull(TherapyWidgetStore(app).load(patient))
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val monitor=instrumentation.addMonitor(MainActivity::class.java.name,null,false)
        try {
            TherapyPlaybackService.pending(app,TherapyPlaybackService.PLAY,widgetId).send()
            val state=awaitState { it.error?.contains("configurar") == true }
            assertFalse(state.playing)
            assertEquals(0,monitor.hits)
        } finally { instrumentation.removeMonitor(monitor) }
    }

    @Test fun widgetAndNotificationCommandsSharePlayerAndPreserveOwner()=runBlocking {
        val store=TherapyWidgetStore(app)
        store.save(TherapyAudioConfig(patient,4000,volumeDb=-30f))
        TherapyPlaybackService.pending(app,TherapyPlaybackService.PLAY,widgetId).send()
        awaitState { it.playing && !it.paused }
        delay(2300)
        TherapyPlaybackService.pending(app,TherapyPlaybackService.PAUSE,widgetId).send()
        val paused=awaitState { it.playing && it.paused }
        delay(1600)
        assertEquals(paused.elapsedSeconds,TherapyPlaybackState.state.value.elapsedSeconds)
        // Same PendingIntent used by the media notification (no widget ID).
        TherapyPlaybackService.pending(app,TherapyPlaybackService.RESUME).send()
        awaitState { it.playing && !it.paused }
        store.bind(staleWidgetId,patient+99999)
        TherapyPlaybackService.pending(app,TherapyPlaybackService.STOP,staleWidgetId).send()
        delay(200)
        assertTrue(TherapyPlaybackState.state.value.playing)
        assertEquals(patient,TherapyPlaybackState.state.value.config?.patientId)
        delay(1200)
        TherapyPlaybackService.pending(app,TherapyPlaybackService.STOP,widgetId).send()
        awaitState { !it.playing && !it.generating }
        val recorded=withTimeout(5000) { db.therapySessionDao().getRecentForPatient(patient).first { it.isNotEmpty() } }
        assertEquals(1,recorded.size)
        assertTrue(recorded.single().durationSeconds in 3..4)
        assertEquals(4000,recorded.single().notchFrequency)
    }

    @Test fun durableCheckpointRecoveryIsIdempotent()=runBlocking {
        val journal=TherapySessionJournal(app)
        val id=journal.newId()
        journal.checkpoint(id,TherapyAudioConfig(patient,2000),1234567,6500)
        journal.recover(setOf(id)); journal.recover(setOf(id))
        val saved=db.therapySessionDao().getRecentForPatient(patient).first().single()
        assertEquals(id,saved.id)
        assertEquals(6,saved.durationSeconds)
        assertEquals(1234567L,saved.timestamp)
        assertFalse(id in journal.pendingIds())
    }
}
