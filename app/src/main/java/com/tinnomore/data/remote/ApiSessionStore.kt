package com.tinnomore.data.remote

import android.content.Context
import android.util.AtomicFile
import android.util.Base64
import com.google.gson.Gson
import com.tinnomore.crisis.CrisisConnectionStore
import org.json.JSONObject
import java.io.File
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec

data class ApiSession(val localId: Long, val remoteId: String, val token: String, val expiresAt: Long,
    val baseUrl: String = com.tinnomore.BuildConfig.API_BASE_URL)

/** The bearer is encrypted with Keystore and excluded from Android backups. No passwords are cached. */
class ApiSessionStore(context: Context) {
    private val file = AtomicFile(File(context.noBackupFilesDir, "api_session_v1.json"))
    private val keys = CrisisConnectionStore(context)
    @Synchronized fun read(): ApiSession? {
        if (!file.baseFile.exists()) return null
        return try {
            val envelope = JSONObject(String(file.readFully(), Charsets.UTF_8))
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, keys.key(), GCMParameterSpec(128, Base64.decode(envelope.getString("iv"), Base64.NO_WRAP)))
            cipher.updateAAD("tinnomore-api-v1".toByteArray())
            Gson().fromJson(String(cipher.doFinal(Base64.decode(envelope.getString("data"), Base64.NO_WRAP)), Charsets.UTF_8), ApiSession::class.java)
        } catch (_: Exception) { null }
    }
    @Synchronized fun save(session: ApiSession) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, keys.key())
        cipher.updateAAD("tinnomore-api-v1".toByteArray())
        val bytes = JSONObject().put("iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .put("data", Base64.encodeToString(cipher.doFinal(Gson().toJson(session).toByteArray()), Base64.NO_WRAP))
            .toString().toByteArray()
        val stream = file.startWrite()
        try { stream.write(bytes); file.finishWrite(stream) } catch (e: Exception) { file.failWrite(stream); throw e }
    }
    @Synchronized fun clear() { file.delete() }
}
