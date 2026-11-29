package com.tinnomore.data.remote

import androidx.room.withTransaction
import com.google.gson.JsonParser
import com.tinnomore.data.db.entity.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first

class ClinicalSync(private val api: ApiRuntime) {
    private val db=api.db
    private val cache=api.cache
    suspend fun rows(resource: String,pid: Long): List<Any> = when(resource) {
        "sintomas" -> db.symptomDao().getSymptomsForPatient(pid).first()
        "terapias" -> db.therapySessionDao().getForPatientSince(pid,0).first()
        "perfiles-sonido" -> db.therapyProfileDao().getAllForPatient(pid).first()
        "audiometrias" -> db.audiometryDao().getAllForPatient(pid).first()
        "tratamientos" -> db.medicationDao().getMedicationsForPatient(pid).first()
        else -> error("Unknown resource")
    }
    private suspend fun put(row: Any): Long = when(row) {
        is SymptomEntry -> db.symptomDao().cache(row)
        is TherapySession -> db.therapySessionDao().cache(row)
        is TherapyProfile -> db.therapyProfileDao().cache(row)
        is AudiometryProfile -> db.audiometryDao().cache(row)
        is MedicationEntry -> db.medicationDao().cache(row)
        else -> error("Unknown record")
    }
    private fun payload(row: Any): String? = try { RecordCodec.encode(row).toString() } catch (_: IllegalArgumentException) { null }

    suspend fun push(session: ApiSession) {
        for(resource in RecordCodec.resources) for(row in rows(resource,session.localId)) {
            if(api.active().localId != session.localId) return
            val id=RecordCodec.id(row)
            val link=cache.record(resource,id) ?: ApiRecordLink(resource,id,session.localId)
            val encoded=try { RecordCodec.encode(row).toString() } catch(e: IllegalArgumentException) {
                cache.record(link.copy(error=e.message ?: "Registro fuera de los límites de la API.")); continue
            }
            if(link.syncedPayload==encoded) continue
            // The live API has no idempotency key support. Never automatically repeat an uncertain POST.
            if(link.sending && link.remoteId==null) {
                cache.record(link.copy(error="Envío sin confirmación. Requiere revisión para evitar duplicados.")); continue
            }
            if(link.error!=null && link.attemptedPayload==encoded && !link.sending) continue
            val attempt=link.copy(attemptedPayload=encoded,sending=true,error=null)
            cache.record(attempt) // Durable before touching the network.
            try {
                val path="api/v1/pacientes/${session.remoteId}/$resource" + (link.remoteId?.let { "/$it" } ?: "")
                val result=api.client.request(if(link.remoteId==null) "POST" else "PUT",path,JsonParser.parseString(encoded).asJsonObject,session.token).asJsonObject
                cache.record(attempt.copy(remoteId=result[RecordCodec.keys.getValue(resource)].asString,syncedPayload=encoded,sending=false,error=null))
            } catch(e: CancellationException) { throw e }
            catch(e: ApiException) {
                // A 5xx can occur after a committed POST. Treat its result as uncertain too.
                val uncertain=link.remoteId==null && e.status>=500
                cache.record(attempt.copy(sending=uncertain,error=apiMessage(e)))
                if(e.status==401) {
                    cache.record(attempt.copy(sending=false,attemptedPayload=null,error=null))
                    throw e
                }
                if(e.status==429 || e.status>=500) {
                    if(!uncertain) cache.record(attempt.copy(sending=false,attemptedPayload=null,error=null))
                    throw e
                }
            } catch(e: java.io.IOException) {
                cache.record(attempt.copy(sending=link.remoteId==null,attemptedPayload=if(link.remoteId==null) encoded else null,
                    error=if(link.remoteId==null) "Envío sin confirmación. Requiere revisión para evitar duplicados." else null))
                throw e
            }
        }
    }

    suspend fun pull(session: ApiSession,pid: Long) {
        val remoteId=api.remote(pid)
        for(resource in RecordCodec.resources) {
            // An interrupted POST may already exist remotely, but its UUID is unknown.
            // Pulling it now would insert a second local copy. Keep this resource pending
            // review instead of guessing identity from equal clinical values.
            if(cache.records(pid,resource).any { it.remoteId==null && it.sending }) continue
            val incoming=api.client.pages("api/v1/pacientes/$remoteId/$resource",session.token)
            if(api.active().localId != session.localId) return
            db.withTransaction {
                val existing=rows(resource,pid).associateBy { RecordCodec.id(it) }
                val links=cache.records(pid,resource).associateBy { it.remoteId }
                incoming.forEach { remote ->
                    val uuid=remote[RecordCodec.keys.getValue(resource)].asString
                    val link=links[uuid]
                    val local=link?.let { existing[it.localId] }
                    // Keep edits made offline or during the request. The next pass uploads them.
                    if(local!=null && (link.sending || payload(local)!=link.syncedPayload)) return@forEach
                    val decoded=RecordCodec.decode(resource,remote,pid,link?.localId ?: 0,local)
                    val id=put(decoded)
                    cache.record(ApiRecordLink(resource,id,pid,uuid,payload(decoded),sending=false))
                }
            }
        }
    }

    /** Remote retention policy is authoritative; leave the local record intact on rejection. */
    suspend fun delete(resource: String,id: Long,pid: Long) {
        val session=api.active(); require(session.localId==pid)
        val link=cache.record(resource,id)
        require(link?.sending != true) { "El envío necesita revisión antes de eliminar este registro." }
        link?.remoteId?.let {
            try { api.client.request("DELETE","api/v1/pacientes/${session.remoteId}/$resource/$it",token=session.token) }
            catch(e: ApiException) { if(e.status!=404) throw e } // Already deleted on a previous attempt/device.
        }
    }
}
