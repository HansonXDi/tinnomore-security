package com.tinnomore.data.remote

import android.content.Context
import androidx.work.*
import com.tinnomore.data.db.entity.UserRole
import com.tinnomore.crisis.CrisisRemoteHistory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.TimeUnit

class ApiSyncWorker(context: Context, parameters: WorkerParameters): CoroutineWorker(context,parameters) {
    override suspend fun doWork(): Result {
        val api=ApiRuntime.initialize(applicationContext)
        return api.lock.withLock {
            if(api.credentials.read()==null || api.sessionManager.savedUserId.first()==null) return@withLock Result.success()
            api.busy.value=true
            try {
                val session=api.renewIfNeeded(api.active())
                if(api.db.userDao().getUserById(session.localId)?.role!=UserRole.PATIENT)
                    api.db.patientSpecialistAssignmentDao().clearRemoteAssignments()
                val user=api.cacheUser(api.client.request("GET","api/v1/users/me",token=session.token).asJsonObject)
                api.status.value="Sincronizando con el servidor…"
                // Clear old specialist grants before revalidation, including on network errors.
                if(user.role!=UserRole.PATIENT) api.db.patientSpecialistAssignmentDao().clearRemoteAssignments()
                val confirmedAssignments=api.refreshDirectory(session,user.role)
                com.tinnomore.sprint3.ConnectionNotifications.sync(api,session,confirmedAssignments)
                val sync=ClinicalSync(api)
                if(user.role==UserRole.PATIENT) {
                    sync.push(session); sync.pull(session,user.id)
                    val crisisAvailable=pullCrisis(api,session,user.id)
                    val issues=api.cache.problems(user.id)
                    api.status.value=if(issues==0) "Historial clínico actualizado." else
                        "$issues registros requieren revisión. " + api.cache.errors(user.id).joinToString(" · ")
                    if(!crisisAvailable) api.status.value+=" Falta publicar el historial de crisis en el servidor."
                } else if(user.role==UserRole.SPECIALIST) {
                    var crisisAvailable=true
                    api.db.patientSpecialistAssignmentDao().getPatientsForSpecialist(user.id).first().forEach {
                        sync.pull(session,it.id)
                        if(!pullCrisis(api,session,it.id)) crisisAvailable=false
                    }
                    api.status.value="Pacientes y registros actualizados." + if(crisisAvailable) "" else " Falta publicar el historial de crisis."
                } else api.status.value="Cuentas y vínculos actualizados."
                markSynced(applicationContext)
                Result.success()
            } catch(e: CancellationException) { throw e }
            catch(e: Exception) {
                api.status.value=apiMessage(e)
                // Access may be revoked between directory refresh and a records request.
                if(api.credentials.read()?.let { api.db.userDao().getUserById(it.localId)?.role } != UserRole.PATIENT)
                    api.db.patientSpecialistAssignmentDao().clearRemoteAssignments()
                if(e is ApiException && e.status==401) {
                    // 0.5.10: el paciente no pierde la sesión local; solo se le pide reconectar.
                    val saved=api.credentials.read()
                    if(saved!=null) api.expireRemote(saved) else api.sessionManager.clearSession()
                    api.db.patientSpecialistAssignmentDao().clearRemoteAssignments()
                    Result.failure()
                } else if(e is java.io.IOException && (e !is ApiException || e.status==429 || e.status>=500)) Result.retry()
                else Result.failure()
            } finally { api.busy.value=false }
        }
    }
    private suspend fun pullCrisis(api: ApiRuntime,session: ApiSession,pid: Long): Boolean = try {
        CrisisRemoteHistory(api).pull(session,pid); true
    } catch(e: ApiException) { if(e.status==404) false else throw e }
    companion object {
        private fun constraints()=Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
        fun enqueue(context: Context) {
            WorkManager.getInstance(context).enqueueUniqueWork("api_sync",ExistingWorkPolicy.APPEND_OR_REPLACE,
                OneTimeWorkRequestBuilder<ApiSyncWorker>().setConstraints(constraints())
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL,30,TimeUnit.SECONDS).build())
        }
        fun periodic(context: Context) {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("api_periodic",ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<ApiSyncWorker>(15,TimeUnit.MINUTES).setConstraints(constraints()).build())
        }
        // 0.5.9: la app abierta ya no pide sincronizar cada 60 s. Solo lo hace si la última
        // sincronización exitosa es más antigua que maxAgeMs (al volver a la app y cada pocos minutos).
        private const val META = "api_sync_meta"
        private const val LAST_SUCCESS = "last_success"
        fun markSynced(context: Context, at: Long = System.currentTimeMillis()) {
            context.getSharedPreferences(META, Context.MODE_PRIVATE).edit().putLong(LAST_SUCCESS, at).apply()
        }
        fun lastSynced(context: Context): Long = context.getSharedPreferences(META, Context.MODE_PRIVATE).getLong(LAST_SUCCESS, 0L)
        fun isStale(lastSuccess: Long, now: Long, maxAgeMs: Long): Boolean = lastSuccess <= 0L || now - lastSuccess >= maxAgeMs || now < lastSuccess
        fun enqueueIfStale(context: Context, maxAgeMs: Long): Boolean =
            isStale(lastSynced(context), System.currentTimeMillis(), maxAgeMs).also { if (it) enqueue(context) }
        fun changed() { ApiRuntime.instance?.let { it.status.value="Cambios guardados en el teléfono. Pendientes de sincronización."; enqueue(it.context) } }
    }
}
