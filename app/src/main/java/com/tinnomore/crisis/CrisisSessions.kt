package com.tinnomore.crisis

import android.content.Context
import android.util.AtomicFile
import android.util.Base64
import com.tinnomore.BuildConfig
import org.json.JSONObject
import java.io.File
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec

internal data class DeviceSession(
    val baseUrl: String,
    val installationId: String,
    val deviceSecret: String,
    val patientId: String? = null,
    val accessToken: String? = null,
    val expiresAt: Long = 0,
    val registered: Boolean = false
) {
    fun json()=JSONObject().put("base_url",baseUrl).put("installation_id",installationId)
        .put("device_secret",deviceSecret).put("patient_id",patientId?:JSONObject.NULL)
        .put("access_token",accessToken?:JSONObject.NULL).put("expires_at",expiresAt).put("registered",registered)
    companion object {
        fun from(o: JSONObject)=DeviceSession(o.getString("base_url"),o.getString("installation_id"),
            o.getString("device_secret"),if(o.isNull("patient_id")) null else o.getString("patient_id"),
            if(o.isNull("access_token")) null else o.getString("access_token"),o.getLong("expires_at"),o.getBoolean("registered"))
    }
}

/** Bootstrap secret and access token stay in Keystore-encrypted, non-backed-up storage. */
internal class DeviceSessionStore(private val context: Context) {
    private val legacy=CrisisConnectionStore(context)
    private fun file(pid: Long)=AtomicFile(File(context.noBackupFilesDir,"crisis_device_$pid.json"))
    fun getOrCreate(pid: Long): DeviceSession = synchronized(DeviceSessionStore::class.java) {
        require(pid>0)
        if(file(pid).baseFile.exists()) {
            val envelope=JSONObject(String(file(pid).readFully(),Charsets.UTF_8))
            val cipher=Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE,legacy.key(),GCMParameterSpec(128,Base64.decode(envelope.getString("iv"),Base64.NO_WRAP)))
            cipher.updateAAD("device:$pid".toByteArray())
            val plain=cipher.doFinal(Base64.decode(envelope.getString("ciphertext"),Base64.NO_WRAP))
            DeviceSession.from(JSONObject(String(plain,Charsets.UTF_8)))
        } else {
            val old=legacy.get(pid)
            val secret=ByteArray(32).also { SecureRandom().nextBytes(it) }
            val state=DeviceSession(old?.baseUrl?:BuildConfig.CRISIS_BASE_URL,UUID.randomUUID().toString(),
                Base64.encodeToString(secret,Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING),old?.patientId,old?.token)
            // Persist BEFORE enrollment: a lost response/process death retries the same identity.
            save(pid,state)
            state
        }
    }
    fun save(pid: Long, state: DeviceSession) = synchronized(DeviceSessionStore::class.java) {
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE,legacy.key())
        cipher.updateAAD("device:$pid".toByteArray())
        val encrypted=cipher.doFinal(state.json().toString().toByteArray(Charsets.UTF_8))
        val bytes=JSONObject().put("iv",Base64.encodeToString(cipher.iv,Base64.NO_WRAP))
            .put("ciphertext",Base64.encodeToString(encrypted,Base64.NO_WRAP)).toString().toByteArray(Charsets.UTF_8)
        val f=file(pid)
        val stream=f.startWrite()
        try { stream.write(bytes); f.finishWrite(stream) } catch(e: Exception) { f.failWrite(stream); throw e }
    }
}

/** Blocking network API: use only on Dispatchers.IO (the worker already does this). */
class CrisisSessionClient(
    context: Context,
    private val transport: (String,String,JSONObject,String?)->JSONObject = CrisisHttp::request,
    private val now: ()->Long = { System.currentTimeMillis()/1000 }
) {
    private val api=com.tinnomore.data.remote.ApiRuntime.initialize(context)
    fun post(pid: Long, endpoint: String, payload: JSONObject): JSONObject {
        val session=api.current()
        require(session.localId==pid) { "Inicia sesión con la cuenta propietaria de estos registros." }
        return transport(api.client.baseUrl,endpoint,JSONObject(payload.toString()).put("patient_id",session.remoteId),session.token)
    }
}
