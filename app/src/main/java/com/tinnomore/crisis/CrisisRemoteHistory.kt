package com.tinnomore.crisis

import androidx.room.withTransaction
import com.tinnomore.data.remote.ApiRuntime
import com.tinnomore.data.remote.ApiSession
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** A successful HTTP response alone is not a delivery receipt. */
internal fun crisisAcknowledgements(response: JSONObject, sent: List<CrisisEvent>): List<String> {
    val accepted=response.getJSONArray("accepted_event_ids")
    val allowed=sent.map { it.eventId }.toSet()
    val ids=(0 until accepted.length()).map { accepted.getString(it) }.filter { it in allowed }.distinct()
    if(sent.isNotEmpty() && ids.isEmpty()) throw java.io.IOException("Missing acknowledgements")
    return ids
}

/** Clinical notes are separate from the original event consumed by the HU-02 model. */
internal fun crisisSyncRequest(rows: List<CrisisEvent>): JSONObject = JSONObject()
    .put("schema_version",2)
    .put("events",JSONArray(rows.map { JSONObject(it.payloadJson) }))
    .put("details",JSONArray(rows.map { row -> JSONObject().put("event_id",row.eventId)
        .put("duration_minutes",row.durationMinutes ?: JSONObject.NULL)
        .put("sleep_impact",row.sleepImpact ?: JSONObject.NULL) }))

class CrisisRemoteHistory(private val api: ApiRuntime,
    private val db: CrisisDatabase = CrisisDatabase.get(api.context)) {
    suspend fun pull(session: ApiSession, pid: Long) {
        val remote=api.remote(pid)
        val rows=api.client.pages("api/v1/pacientes/$remote/crisis",session.token)
        // A completed request must not restore access after logout/account change.
        val current=api.active()
        require(current.localId==session.localId && current.remoteId==session.remoteId)
        db.withTransaction {
            val verifiedAt=System.currentTimeMillis()
            rows.forEach { value ->
                val payload=JSONObject(value.toString())
                val id=UUID.fromString(payload.getString("event_id")).toString()
                val kind=payload.getString("kind")
                require(kind=="manual" || kind=="observation")
                val duration=if(payload.isNull("duration_minutes")) null else payload.getInt("duration_minutes")
                val sleep=if(payload.isNull("sleep_impact")) null else payload.getString("sleep_impact")
                val confirmed=payload.getBoolean("is_crisis")
                payload.remove("duration_minutes"); payload.remove("sleep_impact"); payload.remove("is_crisis")
                val old=db.dao().event(id)
                require(old==null || old.patientId==pid) { "El evento pertenece a otra cuenta local." }
                if(old==null) {
                    db.dao().insert(CrisisEvent(id,pid,payload.getLong("captured_at_ms"),payload.toString(),
                        synced=true,kind=kind,durationMinutes=duration,sleepImpact=sleep,
                        feedbackLabel=if(confirmed && kind=="observation") 1 else null,
                        serverVerifiedAtMs=verifiedAt))
                } else if(old.synced) {
                    // Keep pending local feedback/alerts and never recreate an upload or baseline update.
                    val recoveredConfirmation=confirmed && kind=="observation" && !old.feedbackPending && old.feedbackId==null
                    db.dao().update(old.copy(durationMinutes=old.durationMinutes ?: duration,sleepImpact=old.sleepImpact ?: sleep,
                        feedbackLabel=if(recoveredConfirmation) 1 else old.feedbackLabel,
                        alertPending=if(recoveredConfirmation) false else old.alertPending,
                        serverVerifiedAtMs=verifiedAt))
                }
            }
            // Only a complete authenticated GET produces this verification receipt.
            // Pending outbox rows keep their original payload and still need their POST ACK.
            db.dao().saveState((db.dao().state(pid)?:CrisisPatientState(pid)).copy(lastVerifiedAtMs=verifiedAt))
        }
    }
}
