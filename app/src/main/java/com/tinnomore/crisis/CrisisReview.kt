package com.tinnomore.crisis

import android.content.Context
import androidx.room.withTransaction
import com.tinnomore.data.remote.ApiRuntime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.ZonedDateTime
import java.util.UUID
import kotlin.math.exp
import kotlin.math.sqrt

/** Presentation is opt-in per authenticated test account. No weights or receipts are fabricated. */
internal class CrisisReview(private val context: Context,
    private val schedule: (Long) -> Unit = { pid -> CrisisSyncWorker.enqueue(context,pid) }) {
    private val prefs=context.getSharedPreferences("crisis_sprint_review",Context.MODE_PRIVATE)
    private val api get()=ApiRuntime.initialize(context)
    fun active(pid: Long): Boolean = runCatching {
        val session=api.current()
        session.localId==pid && prefs.getString("account_$pid",null)==session.remoteId &&
            prefs.getString("origin_$pid",null)==session.baseUrl &&
            prefs.getLong("until_$pid",0)>System.currentTimeMillis()
    }.getOrDefault(false)

    suspend fun enable(pid: Long) = withContext(Dispatchers.IO) {
        val session=api.active()
        require(session.localId==pid) { "La cuenta cambió. Vuelve a abrir la presentación." }
        check(prefs.edit().putString("account_$pid",session.remoteId).putString("origin_$pid",session.baseUrl)
            .putLong("until_$pid",System.currentTimeMillis()+4*60*60*1000L).commit())
        changed()
    }
    suspend fun disable(pid: Long,repository: CrisisRepository) {
        repository.activeAlert(pid)?.takeIf { isExample(pid,it.eventId) }?.let { repository.dao.dismiss(pid,it.eventId) }
        prefs.edit().remove("until_$pid").remove("armed_$pid").apply()
        changed()
    }
    fun latestId(pid: Long): String?=prefs.getString("latest_$pid",null)
    fun isExample(pid: Long,eid: String)=prefs.contains("example_${pid}_$eid")
    fun receipt(pid: Long): JSONObject?=prefs.getString("receipt_$pid",null)?.let(::JSONObject)
    fun replay(pid: Long): JSONObject?=prefs.getString("replay_$pid",null)?.let(::JSONObject)

    suspend fun arm(pid: Long,repository: CrisisRepository) = withContext(Dispatchers.IO) {
        require(active(pid)) { "Activa la presentación en tu cuenta de pruebas." }
        require(api.active().localId==pid)
        require(repository.dao.state(pid)?.modelJson!=null) { "Primero pulsa Sincronizar con la API para recuperar el modelo." }
        require(repository.activeAlert(pid)==null) { "Responde o descarta la pregunta pendiente en Inicio." }
        latestId(pid)?.let { id -> repository.dao.event(id)?.let { event ->
            require(!event.feedbackPending && event.error==null) { "Sincroniza la respuesta anterior antes de preparar otra." }
        } }
        val now=ZonedDateTime.now()
        val armed=JSONObject().put("event_id",UUID.randomUUID().toString())
            .put("captured_at_ms",now.toInstant().toEpochMilli()).put("minute_of_day",now.hour*60+now.minute)
            .put("utc_offset_minutes",now.offset.totalSeconds/60)
        check(prefs.edit().putString("armed_$pid",armed.toString()).commit())
        changed()
    }

    /** Called by the real opening observer. Only the input/reference and cooldown are simulated.
     * The initial detector executes normally; the worker, API, feedback and SGD are unchanged.
     * The synthetic reference never replaces the patient's normal local baseline.
     */
    suspend fun captureArmed(pid: Long,repository: CrisisRepository): CrisisEvent? = withContext(Dispatchers.IO) {
        if(!active(pid)) return@withContext null
        val text=prefs.getString("armed_$pid",null)?:return@withContext null
        val armed=JSONObject(text)
        val ts=armed.getLong("captured_at_ms")
        if(System.currentTimeMillis()-ts>900_000) {
            prefs.edit().remove("armed_$pid").apply(); changed(); return@withContext null
        }
        require(api.active().localId==pid)
        val id=armed.getString("event_id")
        val metrics=CrisisReviewMath.exampleMetrics()
        val score=CrisisMath.score(CrisisReviewMath.reference(),metrics)
        val row=repository.db.withTransaction {
            repository.dao.event(id)?.let { require(it.patientId==pid); return@withTransaction it }
            val model=repository.dao.state(pid)?.modelJson?.let(::JSONObject)
            val prediction=model?.let { CrisisMath.predict(it,metrics,armed.getInt("minute_of_day")) }
            val payload=JSONObject(armed.toString()).put("kind","observation").put("metrics",metrics)
                .put("latitude_approx",JSONObject.NULL).put("longitude_approx",JSONObject.NULL)
                .put("intensity",JSONObject.NULL).put("alerted",CrisisMath.hasPattern(score,null))
            CrisisEvent(id,pid,ts,payload.toString(),anomalyScore=score,supervisedScore=prediction,
                alertPending=payload.getBoolean("alerted")).also { repository.dao.insert(it) }
        }
        // Preserve provenance labels for these local examples; server schemas stay unchanged.
        val edit=prefs.edit().remove("armed_$pid").putString("latest_$pid",id).putBoolean("example_${pid}_$id",true)
        check(edit.commit())
        changed()
        runCatching { schedule(pid) }
        row
    }

    /** Persist the actual feedback response, before acknowledging the outbox, for review evidence. */
    fun received(pid: Long,event: CrisisEvent,before: String?,response: JSONObject) {
        if(!isExample(pid,event.eventId) && !(event.kind=="manual" && active(pid))) return
        val old=receipt(pid)
        // A retry after process death must not replace the first successful update evidence.
        if(old?.optString("feedback_id")==event.feedbackId) return
        val item=JSONObject().put("event_id",event.eventId).put("feedback_id",response.getString("feedback_id"))
            .put("applied",response.getBoolean("applied")).put("received_at_ms",System.currentTimeMillis())
            .put("before",before?.let(::JSONObject)?:JSONObject.NULL).put("after",response.getJSONObject("model"))
        check(prefs.edit().putString("receipt_$pid",item.toString()).remove("replay_$pid")
            .putString("latest_$pid",event.eventId).putBoolean("example_${pid}_${event.eventId}",true).commit())
        changed()
    }

    suspend fun repeatFeedback(pid: Long,repository: CrisisRepository) = withContext(Dispatchers.IO) {
        require(active(pid))
        require(api.active().localId==pid)
        val proof=receipt(pid)?:error("Primero confirma una respuesta en la API.")
        val row=repository.dao.event(proof.getString("event_id"))?:error("No se encontró la respuesta local.")
        require(row.patientId==pid && row.feedbackSynced && row.feedbackId==proof.getString("feedback_id"))
        val request=JSONObject().put("schema_version",2).put("event_id",row.eventId)
            .put("feedback_id",row.feedbackId).put("label",row.feedbackLabel)
        val result=CrisisSessionClient(context).post(pid,"feedback",request)
        require(result.getString("feedback_id")==row.feedbackId)
        repository.cacheModel(pid,result.getJSONObject("model"),"Reintento de feedback verificado en la API")
        check(prefs.edit().putString("replay_$pid",JSONObject().put("feedback_id",row.feedbackId)
            .put("applied",result.getBoolean("applied")).put("version",result.getJSONObject("model").getInt("version"))
            .put("at_ms",System.currentTimeMillis()).toString()).commit())
        changed()
    }

    companion object {
        val changes=MutableStateFlow(0L)
        private fun changed() { synchronized(changes) { changes.value+=1 } }
    }
}

/** Inspectable synthetic fixture, independent from the normal baseline and model training. */
internal object CrisisReviewMath {
    fun exampleMetrics()=JSONObject().put("noise_dbfs",-15.0).put("heart_rate_bpm",125.0)
        .put("hrv_rmssd_ms",JSONObject.NULL).put("steps_5min",JSONObject.NULL)
    fun reference(): JSONObject {
        val baseline=CrisisMath.emptyBaseline()
        repeat(20) { CrisisMath.observe(baseline,JSONObject().put("noise_dbfs",-55.0).put("heart_rate_bpm",70.0)) }
        return baseline
    }
    // Diagnostic score can show a change before the normal ready gate is met. It is not accuracy.
    fun rawScore(model: JSONObject,metrics: JSONObject,minute: Int): Double {
        val x=CrisisMath.features(metrics,minute,model.optInt("schema_version",1))
        val w=model.getJSONArray("coef")
        require(w.length()==x.size)
        val z=(x.indices.sumOf { x[it]*w.getDouble(it) }+model.getDouble("intercept")).coerceIn(-40.0,40.0)
        return 1.0/(1.0+exp(-z))
    }
    fun weightChange(before: JSONObject,after: JSONObject): Double {
        val a=before.getJSONArray("coef"); val b=after.getJSONArray("coef")
        require(a.length() in listOf(10,18) && b.length() in listOf(10,18))
        val bias=after.getDouble("intercept")-before.getDouble("intercept")
        return sqrt((0 until maxOf(a.length(),b.length())).sumOf { val d=b.optDouble(it,0.0)-a.optDouble(it,0.0); d*d }+bias*bias)
    }
}
