package com.tinnomore.data.remote

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.MediaType.Companion.toMediaType
import java.io.IOException
import java.util.concurrent.TimeUnit

class ApiException(val status: Int, message: String) : IOException(message)

fun apiMessage(error: Throwable): String = when (error) {
    is ApiException -> error.message ?: "No se pudo completar la solicitud."
    // 0.5.10: mensajes distintos según cómo falla la red. En eduroam y otras redes
    // institucionales el servidor puede estar bloqueado aunque haya internet.
    is java.net.UnknownHostException -> "Esta red no encuentra el servidor de TinNoMore. Si estás en una red institucional (como eduroam), prueba con datos móviles. Tus registros locales se conservan."
    is javax.net.ssl.SSLException -> "Esta red interceptó la conexión segura con TinNoMore (pasa en algunas redes institucionales como eduroam). Prueba con datos móviles u otra Wi-Fi."
    is java.net.SocketTimeoutException, is java.net.ConnectException, is java.net.NoRouteToHostException ->
        "No se pudo llegar al servidor desde esta red. Si estás en eduroam u otra red institucional, prueba con datos móviles. Tus registros locales se conservan."
    is IOException -> "Sin conexión con el servidor. Tus registros locales se conservan."
    is IllegalArgumentException -> error.message ?: "Revisa los datos ingresados."
    else -> "No se pudo completar la operación. Intenta nuevamente."
}

/** Texto de un campo JSON, o null si falta o viene como null (el servidor puede omitir campos vacíos). */
fun JsonObject.text(key: String): String? = get(key)?.takeUnless { it.isJsonNull }?.let { runCatching { it.asString }.getOrNull() }

/** No redirects, body logs, or automatic retries of non-idempotent requests. */
class ApiClient(val baseUrl: String, private val client: OkHttpClient = OkHttpClient.Builder()
    .dns(ResilientDns)
    .connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS)
    .callTimeout(45, TimeUnit.SECONDS).retryOnConnectionFailure(false)
    .followRedirects(false).followSslRedirects(false).build()) {

    suspend fun request(method: String, path: String, body: JsonObject? = null, token: String? = null): JsonElement =
        withContext(Dispatchers.IO) {
            val data = if (method in listOf("POST", "PUT", "PATCH"))
                (body ?: JsonObject()).toString().toRequestBody("application/json; charset=utf-8".toMediaType()) else null
            val request = Request.Builder().url(baseUrl + path).method(method, data)
                .header("Accept", "application/json").apply { token?.let { header("Authorization", "Bearer $it") } }.build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    val message = when (response.code) {
                        401 -> "La sesión venció o las credenciales son incorrectas. Vuelve a iniciar sesión."
                        403 -> "El servidor no permite esta operación. Puede deberse a permisos o a su política de conservación."
                        404 -> "El recurso solicitado no está disponible en el servidor."
                        409 -> "Los datos entran en conflicto con otro registro (correo, RUT o vínculo existente)."
                        422 -> "El servidor rechazó los datos. Revisa los campos y sus límites."
                        429 -> "Hay demasiadas solicitudes. Intenta más tarde."
                        else -> "El servidor no pudo completar la solicitud (HTTP ${response.code})."
                    }
                    throw ApiException(response.code, message)
                }
                val text = response.body?.string().orEmpty()
                if (text.isBlank()) JsonObject() else JsonParser.parseString(text)
            }
        }

    suspend fun pages(path: String, token: String): List<JsonObject> {
        val result = mutableListOf<JsonObject>()
        var offset = 0
        while (true) {
            val page = request("GET", "$path?limit=100&offset=$offset", token = token).asJsonArray
            result += page.map { it.asJsonObject }
            if (page.size() < 100) return result
            offset += page.size()
        }
    }
}

fun json(vararg fields: Pair<String, Any?>): JsonObject = JsonObject().apply {
    fields.forEach { (key, value) -> when (value) {
        null -> Unit // Optional fields are omitted, never sent as null unless required by the contract.
        is Number -> addProperty(key, value)
        is Boolean -> addProperty(key, value)
        else -> addProperty(key, value.toString())
    } }
}
