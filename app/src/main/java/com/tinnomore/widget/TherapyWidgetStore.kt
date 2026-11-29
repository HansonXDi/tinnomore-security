package com.tinnomore.widget

import android.content.Context
import com.tinnomore.data.ManualTherapyPrefsStore
import com.tinnomore.data.SessionManager
import com.tinnomore.data.db.AppDatabase
import com.tinnomore.data.db.entity.UserRole
import com.tinnomore.util.NotchProcessor
import kotlinx.coroutines.flow.first
import org.json.JSONObject

class TherapyWidgetStore(private val context: Context) {
    private val prefs = context.getSharedPreferences("therapy_widget", Context.MODE_PRIVATE)
    suspend fun activePatient(): Long? {
        val id = SessionManager(context).savedUserId.first() ?: return null
        return id.takeIf { AppDatabase.getDatabase(context).userDao().getUserById(it)?.role == UserRole.PATIENT }
    }
    fun owner(widgetId: Int): Long = prefs.getLong("owner_$widgetId", -1)
    fun bind(widgetId: Int, patientId: Long) { prefs.edit().putLong("owner_$widgetId", patientId).apply() }
    fun remove(widgetId: Int) { prefs.edit().remove("owner_$widgetId").apply() }
    fun save(config: TherapyAudioConfig) {
        require(config.valid())
        prefs.edit().putString("config_${config.patientId}", encode(config).toString()).apply()
        TherapyWidgetProvider.refresh(context)
    }
    /** Never substitute the legacy audiometry fallback (4000 Hz) for a configured frequency. */
    suspend fun load(patientId: Long): TherapyAudioConfig? {
        prefs.getString("config_$patientId", null)?.let { raw ->
            runCatching { decode(JSONObject(raw)) }.getOrNull()?.takeIf { it.valid() && it.patientId == patientId }?.let { return it }
        }
        val manual = ManualTherapyPrefsStore(context)
        manual.preferredFreqHz(patientId).first()?.let { frequency ->
            return TherapyAudioConfig(patientId, frequency, manual.preferredWidthOctaves(patientId).first() ?: 1f).takeIf { it.valid() }
        }
        val db = AppDatabase.getDatabase(context)
        db.therapyProfileDao().getAllForPatient(patientId).first().firstOrNull()?.let {
            return TherapyAudioConfig(patientId, it.notchFrequency, it.widthOctaves, it.intensityDb,
                runCatching { NotchProcessor.NoiseType.valueOf(it.noiseType) }.getOrDefault(NotchProcessor.NoiseType.PINK)).takeIf { it.valid() }
        }
        return db.audiometryDao().getLatestForPatient(patientId)?.mlPredictedFc?.let {
            TherapyAudioConfig(patientId, it).takeIf { config -> config.valid() }
        }
    }
    companion object {
        fun encode(c: TherapyAudioConfig) = JSONObject().put("patientId", c.patientId).put("frequencyHz", c.frequencyHz)
            .put("widthOctaves", c.widthOctaves).put("volumeDb", c.volumeDb).put("noise", c.noise.name)
            .put("notchEnabled", c.notchEnabled).put("earMode", c.earMode.name)
        fun decode(j: JSONObject) = TherapyAudioConfig(j.getLong("patientId"), j.getInt("frequencyHz"),
            j.getDouble("widthOctaves").toFloat(), j.getDouble("volumeDb").toFloat(),
            NotchProcessor.NoiseType.valueOf(j.getString("noise")), j.getBoolean("notchEnabled"),
            NotchProcessor.NotchEarMode.valueOf(j.getString("earMode")))
    }
}
