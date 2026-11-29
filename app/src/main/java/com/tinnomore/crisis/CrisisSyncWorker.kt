package com.tinnomore.crisis

import android.content.Context
import androidx.work.*
import com.tinnomore.data.SessionManager
import com.tinnomore.data.remote.ApiException
import com.tinnomore.data.remote.ApiRuntime
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class CrisisSyncWorker internal constructor(context: Context, parameters: WorkerParameters,
    private val sessionClient: (Context) -> CrisisSessionClient): CoroutineWorker(context,parameters) {
    constructor(context: Context,parameters: WorkerParameters): this(context,parameters,::CrisisSessionClient)
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val pid=inputData.getLong("patientId",0)
        if(pid<=0 || SessionManager(applicationContext).savedUserId.first()!=pid) return@withContext Result.success()
        val repository=CrisisRepository(applicationContext)
        val client=sessionClient(applicationContext)
        try {
            if(repository.dao.pending(pid).isEmpty()) {
                // A second phone needs the account's model even before its first capture.
                repository.attempted(pid,emptyList())
                val response=client.post(pid,"sync",crisisSyncRequest(emptyList()))
                repository.cacheModel(pid,response.getJSONObject("model"),"Modelo recuperado del servidor")
            }
            // Bounded requests. Pending rows are durable; enqueue a continuation if needed.
            repeat(10) {
                ensureActive()
                if(SessionManager(applicationContext).savedUserId.first()!=pid) return@withContext Result.success()
                val rows=repository.dao.pending(pid)
                if(rows.isNotEmpty()) {
                    val request=crisisSyncRequest(rows)
                    repository.attempted(pid,rows.map { it.eventId })
                    val response=try { client.post(pid,"sync",request) }
                    catch(e: CrisisHttpException) {
                        if(!e.requiresUpgrade && (e.status==409 || e.status==422)) {
                            // Isolate invalid rows so one conflict does not block valid records.
                            rows.forEach { row ->
                                try {
                                    val one=crisisSyncRequest(listOf(row))
                                    repository.attempted(pid,listOf(row.eventId))
                                    val result=client.post(pid,"sync",one)
                                    val ids=crisisAcknowledgements(result,listOf(row))
                                    repository.cacheModel(pid,result.getJSONObject("model"),"Sincronización completada")
                                    repository.acknowledged(pid,ids)
                                } catch(single: CrisisHttpException) {
                                    if(single.status==409 || single.status==422)
                                        repository.dao.reject(pid,listOf(row.eventId),"Registro requiere revisión: HTTP ${single.status}")
                                    else throw single
                                }
                            }
                            null
                        } else throw e
                    }
                    if(response!=null) {
                        val ids=crisisAcknowledgements(response,rows)
                        repository.cacheModel(pid,response.getJSONObject("model"),"Sincronización completada")
                        repository.acknowledged(pid,ids)
                    }
                }
                repository.dao.feedback(pid).forEach { row ->
                    ensureActive()
                    val request=JSONObject().put("schema_version",2)
                        .put("event_id",row.eventId).put("feedback_id",row.feedbackId).put("label",row.feedbackLabel)
                    try {
                        repository.attempted(pid,listOf(row.eventId))
                        val before=repository.dao.state(pid)?.modelJson
                        val response=client.post(pid,"feedback",request)
                        require(response.getString("feedback_id")==row.feedbackId)
                        // Cache before acknowledgement; a crash can only cause an idempotent retry.
                        repository.cacheModel(pid,response.getJSONObject("model"),"Modelo actualizado")
                        CrisisReview(applicationContext).received(pid,row,before,response)
                        // A duplicate ACK confirms the original training; the receipt's key prevents a second notice.
                        response.getBoolean("applied")
                        repository.feedbackAcknowledged(pid,row.feedbackId!!,response.getJSONObject("model").getInt("version"))
                        runCatching { CrisisNotifications(applicationContext).flush(pid) }
                    } catch(e: CrisisHttpException) {
                        if(!e.requiresUpgrade && (e.status==409 || e.status==422 || e.status==404))
                            repository.dao.reject(pid,listOf(row.eventId),"Feedback requiere revisión: HTTP ${e.status}")
                        else throw e
                    }
                }
                if(repository.dao.pending(pid).isEmpty() && repository.dao.feedback(pid).isEmpty()) {
                    val api=ApiRuntime.initialize(applicationContext)
                    CrisisRemoteHistory(api).pull(api.active(),pid)
                    val issues=repository.dao.problems(pid)
                    repository.status(pid,if(issues==0) "Historial consultado en el servidor. No quedan envíos pendientes." else
                        "$issues registros de crisis requieren revisión. Se conservan en este teléfono.")
                    return@withContext Result.success()
                }
            }
            enqueue(applicationContext,pid)
            Result.success()
        } catch(e: CancellationException) { throw e }
        catch(e: ApiException) {
            repository.status(pid,if(e.status==404) "El historial de crisis todavía no está publicado en el servidor. Tus registros siguen guardados." else e.message.orEmpty())
            if(e.status==429 || e.status>=500) Result.retry() else Result.failure()
        }
        catch(e: CrisisHttpException) {
            when {
                e.requiresUpgrade -> { repository.status(pid,"El servicio necesita una actualización para recibir estos datos y entrenar tu modelo. Tus registros se conservan y se reintentará el envío."); Result.retry() }
                e.status==401 || e.status==403 -> { repository.status(pid,"Sincronización pausada. Tus registros siguen guardados en este teléfono."); Result.failure() }
                e.status==404 -> { repository.status(pid,"El servicio de crisis todavía no está publicado en el servidor. Tus registros siguen guardados."); Result.failure() }
                e.status==429 || e.status>=500 -> { repository.status(pid,"El servidor no pudo completar el envío (HTTP ${e.status}). Se reintentará automáticamente."); Result.retry() }
                else -> { repository.status(pid,"Sincronización requiere revisión: HTTP ${e.status}"); Result.failure() }
            }
        } catch(_: java.io.IOException) { repository.status(pid,"No se pudo confirmar el envío. Comprueba tu conexión; se reintentará automáticamente."); Result.retry() }
        catch(_: org.json.JSONException) { repository.status(pid,"Respuesta incompatible del servidor"); Result.failure() }
        catch(_: IllegalArgumentException) { repository.status(pid,"Modelo incompatible del servidor"); Result.failure() }
        catch(_: IllegalStateException) { repository.status(pid,"No se pudo verificar la conexión. Tus registros siguen guardados."); Result.failure() }
        catch(_: java.security.GeneralSecurityException) { repository.status(pid,"No se pudo recuperar la conexión. Tus registros siguen guardados."); Result.failure() }
        finally {
            // Receipts/model versions survive failed history downloads, cancellation and process death.
            // Notification delivery must never roll back a confirmed upload or retrain a model.
            withContext(NonCancellable) { runCatching { CrisisNotifications(applicationContext).flush(pid) } }
        }
    }

    companion object {
        private fun constraints()=Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).setRequiresBatteryNotLow(true).build()
        fun enqueue(context: Context, pid: Long, now: Boolean = false) {
            val request=OneTimeWorkRequestBuilder<CrisisSyncWorker>().setInputData(workDataOf("patientId" to pid))
                .setConstraints(if(now) Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build() else constraints())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL,30,TimeUnit.SECONDS).build()
            // Explicit user action must not sit behind an automatic job waiting for Wi-Fi.
            // Cancellation is safe: only the matching server ACK clears a durable event.
            WorkManager.getInstance(context).enqueueUniqueWork("crisis_sync_$pid",if(now) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.APPEND_OR_REPLACE,request)
        }
        fun recover(context: Context, pid: Long) {
            enqueue(context,pid)
            // Recovery of a Room commit followed by process death before enqueue, never training by schedule.
            val request=PeriodicWorkRequestBuilder<CrisisSyncWorker>(6,TimeUnit.HOURS)
                .setInputData(workDataOf("patientId" to pid)).setConstraints(constraints()).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("crisis_recovery_$pid",ExistingPeriodicWorkPolicy.KEEP,request)
        }
    }
}
