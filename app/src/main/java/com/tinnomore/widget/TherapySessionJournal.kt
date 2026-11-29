package com.tinnomore.widget

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import com.tinnomore.data.db.AppDatabase
import com.tinnomore.data.db.entity.TherapySession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.UUID

/** A small durable checkpoint allows the next run to finish a session after process death.
 * Negative primary keys are reserved here; Room's existing positive auto IDs are untouched.
 */
internal class TherapySessionJournal(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("therapy_session_journal", Context.MODE_PRIVATE)
    fun newId(): Long = -(UUID.randomUUID().mostSignificantBits and Long.MAX_VALUE).coerceAtLeast(1)
    fun checkpoint(id: Long, config: TherapyAudioConfig, startedAt: Long, elapsedMs: Long) {
        prefs.edit().putString("session_$id", TherapyWidgetStore.encode(config)
            .put("checkpointAt", System.currentTimeMillis()).put("id", id).put("startedAt", startedAt).put("elapsedMs", elapsedMs).toString()).apply()
    }
    fun pendingIds(): Set<Long> = prefs.all.keys.mapNotNull { it.removePrefix("session_").toLongOrNull() }.toSet()
    suspend fun recover(ids: Set<Long>) = withContext(Dispatchers.IO) {
        lock.withLock {
            prefs.all.forEach { (key, raw) ->
                if (!key.startsWith("session_") || raw !is String) return@forEach
                val j = runCatching { JSONObject(raw) }.getOrNull() ?: return@forEach
                val id = j.getLong("id")
                if (id !in ids) return@forEach
                val config = TherapyWidgetStore.decode(j)
                val seconds = (j.getLong("elapsedMs") / 1000).toInt()
                if (seconds > 0) {
                    try {
                        AppDatabase.getDatabase(app).therapySessionDao().insert(TherapySession(
                            id = id, patientId = config.patientId, timestamp = j.getLong("startedAt"),
                            notchFrequency = config.frequencyHz, intensityDb = config.volumeDb,
                            durationSeconds = seconds, widthOctaves = config.widthOctaves, noiseType = config.noise.name))
                    } catch (_: SQLiteConstraintException) {
                        // A crash after insert but before removing the checkpoint must not duplicate it.
                    }
                }
                if(seconds > 0 && config.notchEnabled) com.tinnomore.sprint3.TherapyReminders.completed(app,config.patientId,j.optLong("checkpointAt",j.getLong("startedAt") + j.getLong("elapsedMs")))
                com.tinnomore.data.remote.ApiSyncWorker.changed()
                prefs.edit().remove(key).commit()
            }
        }
    }
    companion object { private val lock = Mutex() }
}
