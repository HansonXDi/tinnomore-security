package com.tinnomore.crisis

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import android.util.Base64
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class CrisisConnection(val baseUrl: String, val patientId: String, val token: String)

/** Per-local-account binding. Tokens encrypted with Android Keystore, outside backup. */
class CrisisConnectionStore(private val context: Context) {
    private fun file(pid: Long)=AtomicFile(File(context.noBackupFilesDir,"crisis_connection_$pid.json"))
    internal fun key(): SecretKey = synchronized(CrisisConnectionStore::class.java) {
        val ks=KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey("crisis_credentials",null) as? SecretKey) ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder("crisis_credentials",KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    fun get(pid: Long): CrisisConnection? {
        if(!file(pid).baseFile.exists()) return null
        val o=JSONObject(String(file(pid).readFully(),Charsets.UTF_8))
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,Base64.decode(o.getString("iv"),Base64.NO_WRAP)))
        cipher.updateAAD(pid.toString().toByteArray())
        val token=String(cipher.doFinal(Base64.decode(o.getString("token"),Base64.NO_WRAP)),Charsets.UTF_8)
        return CrisisConnection(o.getString("baseUrl"),o.getString("patientId"),token)
    }
    fun save(pid: Long, connection: CrisisConnection) {
        require(connection.baseUrl.startsWith("https://") && connection.baseUrl.endsWith("/"))
        UUID.fromString(connection.patientId)
        val previous=get(pid)
        require(previous==null || (previous.patientId==connection.patientId && previous.baseUrl==connection.baseUrl)) {
            "Esta cuenta ya está vinculada a otro paciente o servidor"
        }
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE,key())
        cipher.updateAAD(pid.toString().toByteArray())
        val data=JSONObject().put("baseUrl",connection.baseUrl).put("patientId",connection.patientId)
            .put("iv",Base64.encodeToString(cipher.iv,Base64.NO_WRAP))
            .put("token",Base64.encodeToString(cipher.doFinal(connection.token.toByteArray()),Base64.NO_WRAP)).toString().toByteArray()
        val f=file(pid)
        val stream=f.startWrite()
        try { stream.write(data); f.finishWrite(stream) } catch(e: Exception) { f.failWrite(stream); throw e }
    }
}

class CrisisHttpException(val status: Int,val requiresUpgrade: Boolean=false): java.io.IOException("HTTP $status")

internal fun crisisSchemaUnsupported(body: String): Boolean = runCatching {
    val details=JSONObject(body).optJSONArray("detail")?:return@runCatching false
    (0 until details.length()).any { index ->
        val location=details.optJSONObject(index)?.optJSONArray("loc")
        location?.length()==2 && location.optString(0)=="body" && location.optString(1)=="schema_version"
    }
}.getOrDefault(false)

object CrisisHttp {
    // No BODY logging, shared API key, redirects, or patient information in URLs.
    private val client=OkHttpClient.Builder().connectTimeout(15,TimeUnit.SECONDS)
        .readTimeout(30,TimeUnit.SECONDS).callTimeout(45,TimeUnit.SECONDS)
        .followRedirects(false).followSslRedirects(false).build()
    fun post(connection: CrisisConnection, endpoint: String, payload: JSONObject): JSONObject {
        return request(connection.baseUrl,endpoint,payload,connection.token)
    }
    fun request(baseUrl: String, endpoint: String, payload: JSONObject, token: String? = null): JSONObject {
        require(baseUrl.startsWith("https://") && baseUrl.endsWith("/"))
        val builder=Request.Builder().url(baseUrl+"crisis/"+endpoint)
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
        token?.let { builder.header("Authorization","Bearer $it") }
        val request=builder.build()
        return client.newCall(request).execute().use { response ->
            if(!response.isSuccessful) throw CrisisHttpException(response.code,
                response.code==422 && crisisSchemaUnsupported(response.body?.string().orEmpty()))
            JSONObject(response.body?.string() ?: throw java.io.IOException("Empty response"))
        }
    }
}
