package com.tinnomore.crisis

import android.content.Context
import androidx.room.withTransaction
import org.json.JSONObject
import java.time.ZonedDateTime
import java.util.UUID

class CrisisRepository internal constructor(private val context: Context,val db: CrisisDatabase,
    private val now: () -> ZonedDateTime,
    private val readSensors: suspend (Boolean) -> CrisisSnapshot,
    private val schedule: (Long) -> Unit,
    private val readHealth: suspend () -> JSONObject = { JSONObject() }) {
    constructor(context: Context): this(context,CrisisDatabase.get(context),{ ZonedDateTime.now() },
        { enabled -> CrisisSensors(context).capture(enabled) },{ pid -> CrisisSyncWorker.enqueue(context,pid) },
        { CrisisHealthConnect(context).readRecent() })
    val dao=db.dao()
    private val prefs=context.getSharedPreferences("crisis_sensor_consent",Context.MODE_PRIVATE)
    fun sensorsEnabled(pid: Long)=prefs.getBoolean("enabled_$pid",false)
    fun enableSensors(pid: Long, enabled: Boolean) { prefs.edit().putBoolean("enabled_$pid",enabled).apply() }
    // Health Connect is device-wide. Only the explicitly connected patient may use its data.
    private val healthConsent=CrisisHealthConsent(context)
    fun healthEnabled(pid: Long)=healthConsent.enabled(pid)
    fun enableHealth(pid: Long,enabled: Boolean)=healthConsent.setEnabled(pid,enabled)

    suspend fun capture(pid: Long, manual: Boolean, intensity: Int?=null,
                        durationMinutes: Int?=null, sleepImpact: String?=null,
                        enteredMetrics: CrisisEnteredMetrics?=null): CrisisEvent? {
        require(pid>0)
        require(!manual || intensity in 1..10) { "Selecciona una intensidad entre 1 y 10." }
        require(durationMinutes==null || durationMinutes in 1..10080)
        require(sleepImpact==null || sleepImpact in listOf("Ninguno","Leve","Moderado","Alto"))
        val before=dao.state(pid)?:CrisisPatientState(pid)
        if(!manual && now().toInstant().toEpochMilli()-before.lastObservationAt<900_000) return null
        val snapshot=readSensors(sensorsEnabled(pid))
        if(healthEnabled(pid)) {
            val health=readHealth()
            if(healthEnabled(pid)) for(key in health.keys()) {
                // A current local sensor reading takes precedence over a recent imported sample.
                if(!snapshot.metrics.has(key)) snapshot.metrics.put(key,health.get(key))
            }
        }
        enteredMetrics?.toJson()?.let { entered ->
            for(key in entered.keys()) snapshot.metrics.put(key,entered.get(key))
        }
        val now=now()
        val ts=now.toInstant().toEpochMilli()
        val event=db.withTransaction {
            val state=dao.state(pid)?:CrisisPatientState(pid)
            // Re-check under transaction for concurrent openings/rotation.
            if(!manual && ts-state.lastObservationAt<900_000) return@withTransaction null
            val baseline=JSONObject(state.baselineJson)
            val score=if(manual) null else CrisisMath.score(baseline,snapshot.metrics)
            val prediction=state.modelJson?.let { CrisisMath.predict(JSONObject(it),snapshot.metrics,now.hour*60+now.minute) }
            // Standard binary classifier decision once trained; anomaly detection bootstraps feedback.
            val pattern=CrisisMath.hasPattern(score,prediction)
            val alert=!manual && pattern && ts-state.lastAlertAt>=21_600_000
            val id=UUID.randomUUID().toString()
            val payload=JSONObject().put("event_id",id).put("captured_at_ms",ts)
                .put("utc_offset_minutes",now.offset.totalSeconds/60).put("minute_of_day",now.hour*60+now.minute)
                .put("kind",if(manual) "manual" else "observation").put("metrics",snapshot.metrics)
                .put("latitude_approx",snapshot.latitude?:JSONObject.NULL).put("longitude_approx",snapshot.longitude?:JSONObject.NULL)
                .put("intensity",intensity?:JSONObject.NULL).put("alerted",alert)
            val item=CrisisEvent(id,pid,ts,payload.toString(),anomalyScore=score,supervisedScore=prediction,alertPending=alert,
                kind=if(manual) "manual" else "observation",durationMinutes=durationMinutes,sleepImpact=sleepImpact,
                feedbackId=if(manual) UUID.randomUUID().toString() else null,
                feedbackLabel=if(manual) 1 else null,feedbackPending=manual)
            dao.insert(item)
            dao.saveState(state.copy(
                baselineJson=if(manual) state.baselineJson else CrisisMath.observe(baseline,snapshot.metrics).toString(),
                lastObservationAt=if(manual) state.lastObservationAt else ts,
                lastAlertAt=if(alert) ts else state.lastAlertAt))
            item
        }
        // A scheduling failure must not turn a committed capture into a false "not saved".
        // Opening/periodic recovery will pick up the durable outbox.
        runCatching { schedule(pid) }
        return event
    }

    suspend fun answer(pid: Long, eid: String, label: Int) {
        require(label==0 || label==1)
        dao.answer(pid,eid,UUID.randomUUID().toString(),label)
        runCatching { schedule(pid) }
    }
    suspend fun activeAlert(pid: Long): CrisisEvent? {
        val since=now().toInstant().toEpochMilli()-900_000
        dao.expireAlerts(pid,since)
        return dao.alert(pid,since)
    }
    suspend fun cacheModel(pid: Long, model: JSONObject, message: String) = db.withTransaction {
        val expected=CrisisMath.featureNames(model.getInt("schema_version"))
        val names=model.getJSONArray("feature_names")
        require(names.length()==expected.size && expected.indices.all { names.getString(it)==expected[it] })
        val weights=model.getJSONArray("coef")
        require(weights.length()==expected.size && (0 until weights.length()).all { weights.getDouble(it).isFinite() })
        require(model.getDouble("intercept").isFinite() && model.getInt("version")>=0)
        val state=dao.state(pid)?:CrisisPatientState(pid)
        if(model.getInt("version")>=state.modelVersion)
            dao.saveState(state.copy(modelJson=model.toString(),modelVersion=model.getInt("version"),status=message))
    }
    suspend fun status(pid: Long, message: String) = db.withTransaction {
        dao.saveState((dao.state(pid)?:CrisisPatientState(pid)).copy(status=message))
    }
    suspend fun attempted(pid: Long, ids: List<String>) = db.withTransaction {
        val at=System.currentTimeMillis()
        dao.attempted(pid,ids,at)
        dao.saveState((dao.state(pid)?:CrisisPatientState(pid)).copy(lastAttemptAtMs=at,status="Contactando al servidor…"))
    }
    suspend fun acknowledged(pid: Long, ids: List<String>) = db.withTransaction {
        if(ids.isEmpty()) return@withTransaction
        val at=System.currentTimeMillis()
        dao.acknowledge(pid,ids,at)
        dao.saveState((dao.state(pid)?:CrisisPatientState(pid)).copy(lastConfirmedAtMs=at,status="El servidor confirmó la recepción. Verificando historial…"))
    }
    suspend fun feedbackAcknowledged(pid: Long, fid: String, modelVersion: Int) = db.withTransaction {
        require(modelVersion>0)
        val at=System.currentTimeMillis()
        dao.recordFeedbackReceipt(CrisisFeedbackReceipt(fid,pid,modelVersion,at))
        dao.acknowledgeFeedback(pid,fid)
        dao.saveState((dao.state(pid)?:CrisisPatientState(pid)).copy(lastConfirmedAtMs=at))
    }
}
