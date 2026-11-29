package com.tinnomore.data.remote

import android.content.Context
import androidx.room.withTransaction
import com.google.gson.JsonObject
import com.tinnomore.BuildConfig
import com.tinnomore.data.SessionManager
import com.tinnomore.data.account.AccountValidation
import com.tinnomore.data.db.AppDatabase
import com.tinnomore.data.db.entity.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalDate
import java.time.ZoneOffset

/** Single account context. Server UUIDs are mapped explicitly; email/RUT never merge local identities. */
class ApiRuntime internal constructor(val context: Context,
    val db: AppDatabase = AppDatabase.getDatabase(context),
    val client: ApiClient = ApiClient(BuildConfig.API_BASE_URL),
    private val scheduleSync: Boolean = true) {
    val cache = db.apiCacheDao()
    val credentials = ApiSessionStore(context)
    val sessionManager = SessionManager(context)
    val status = MutableStateFlow("Inicia sesión para conectar con el servidor.")
    val busy = MutableStateFlow(false)
    /** 0.5.10: el token del servidor venció, pero el paciente sigue usando la app con sus datos locales. */
    val needsReauth = MutableStateFlow(false)
    internal val lock = Mutex()
    @Volatile private var renewUnsupported = false
    @Volatile private var lastRenewAttempt = 0L

    /**
     * 0.5.11: renueva el token con POST auth/refresh cuando le quedan menos de 3 días, para que una
     * cuenta en uso no tenga que volver a escribir la contraseña. Si el servidor todavía no tiene el
     * endpoint (404/405) o falla, se conserva el token actual. El llamador debe tener [lock].
     */
    internal suspend fun renewIfNeeded(saved: ApiSession, now: Long = System.currentTimeMillis()): ApiSession {
        if (saved.baseUrl != client.baseUrl || !shouldRenew(saved.expiresAt, now, lastRenewAttempt, renewUnsupported)) return saved
        lastRenewAttempt = now
        return try {
            val token = client.request("POST","api/v1/auth/refresh",token=saved.token).asJsonObject
            val bearer = token.text("access_token")
            val seconds = token.text("expires_in")?.toLongOrNull()
            if (bearer.isNullOrBlank() || seconds == null || seconds <= 0) saved
            else saved.copy(token = bearer, expiresAt = now + seconds * 1000).also { credentials.save(it) }
        } catch (e: CancellationException) { throw e }
        catch (e: ApiException) { if (e.status == 404 || e.status == 405) renewUnsupported = true; saved }
        catch (_: Exception) { saved }
    }

    /**
     * 0.5.10: antes, al vencer el token se cerraba la sesión completa y el paciente volvía al login
     * (y dejaban de llegar sus recordatorios). Ahora el paciente sigue dentro con sus datos locales y
     * la app le pide la contraseña solo para volver a sincronizar. Especialistas y administradores
     * siguen saliendo, porque ven datos de otras personas.
     */
    internal suspend fun expireRemote(saved: ApiSession): User? {
        val user = db.userDao().getUserById(saved.localId)
        return if (user?.role == UserRole.PATIENT) {
            credentials.save(saved.copy(expiresAt = 0L))
            needsReauth.value = true
            status.value = "Tu sesión con el servidor venció. Ingresa tu contraseña para volver a sincronizar; tus datos siguen en el teléfono."
            sessionManager.saveSession(user.id)
            user
        } else {
            credentials.clear(); sessionManager.clearSession(); needsReauth.value = false
            status.value = "La sesión venció. Inicia sesión otra vez."
            null
        }
    }

    fun current(): ApiSession = credentials.read()?.takeIf { it.expiresAt > System.currentTimeMillis() && it.baseUrl == client.baseUrl }
        ?: throw ApiException(401,"La sesión venció. Inicia sesión para sincronizar; tus datos siguen en el teléfono.")
    suspend fun active(): ApiSession = current().also {
        if (sessionManager.savedUserId.first() != it.localId) throw ApiException(401,"Tu sesión cambió. Vuelve a iniciar sesión.")
    }
    suspend fun remote(id: Long): String = cache.user(id)?.remoteId
        ?: throw IllegalArgumentException("Esta cuenta es local y no está vinculada al servidor.")

    suspend fun cacheUser(o: JsonObject, roleHint: UserRole? = null): User = db.withTransaction {
        val remoteId = o.text("userid") ?: error("El servidor envió un usuario sin identificador")
        val link = cache.remoteUser(remoteId)
        val old = link?.let { db.userDao().getUserById(it.localId) }
        val role = when (o.text("tipo")) {
            "paciente" -> UserRole.PATIENT; "especialista" -> UserRole.SPECIALIST; "admin" -> UserRole.ADMIN
            null -> roleHint ?: old?.role ?: error("Missing user role")
            else -> error("Unsupported user role")
        }
        // 0.5.10: campos opcionales tolerantes a null u omitidos (cuentas eliminadas o incompletas).
        val user = User(old?.id ?: 0,o.text("nombre") ?: old?.name ?: "Usuario sin nombre",o.text("rut").orEmpty(),
            o.text("correo").orEmpty(),"!REMOTE_ACCOUNT!",role)
        val saved = if (old == null) user.copy(id = db.userDao().insert(user)) else user.also { db.userDao().update(it) }
        cache.user(ApiUserLink(saved.id,remoteId))
        saved
    }

    suspend fun login(email: String, password: String): User = lock.withLock {
        val origin=checkOrigin()
        val token = client.request("POST","api/v1/auth/login",json("correo" to AccountValidation.normalizedEmail(email),"password" to password)).asJsonObject
        finishLogin(origin,token)
    }

    /** 0.5.8: el servidor valida el ID token de Google y devuelve el mismo token que /auth/login. */
    suspend fun loginWithGoogle(idToken: String): User = lock.withLock {
        val origin=checkOrigin()
        val token = client.request("POST","api/v1/auth/google",json("id_token" to idToken)).asJsonObject
        finishLogin(origin,token)
    }

    private fun checkOrigin(): android.content.SharedPreferences {
        val origin=context.getSharedPreferences("api_origin",Context.MODE_PRIVATE)
        if(scheduleSync) require(origin.getString("base_url",null).let { it==null || it==client.baseUrl }) {
            "Esta instalación contiene datos de otro servidor. Usa una instalación separada para cambiar de entorno."
        }
        return origin
    }

    private suspend fun finishLogin(origin: android.content.SharedPreferences, token: JsonObject): User {
        val bearer = token["access_token"].asString
        val me = client.request("GET","api/v1/users/me",token=bearer).asJsonObject
        if(scheduleSync) check(origin.edit().putString("base_url",client.baseUrl).commit())
        val user = cacheUser(me)
        credentials.save(ApiSession(user.id,me["userid"].asString,bearer,System.currentTimeMillis()+token["expires_in"].asLong*1000,client.baseUrl))
        needsReauth.value = false
        // A cached relationship may have been revoked since the previous app session.
        // Publish access only after the directory worker validates it again online.
        db.patientSpecialistAssignmentDao().clearRemoteAssignments()
        sessionManager.saveSession(user.id)
        status.value = "Sesión conectada. Actualizando registros…"
        if(scheduleSync) ApiSyncWorker.enqueue(context)
        return user
    }

    suspend fun register(name: String,rut: String,email: String,password: String,confirmation: String): User {
        AccountValidation.password(password); AccountValidation.confirmation(password,confirmation)
        client.request("POST","api/v1/auth/register",json("nombre" to AccountValidation.name(name),
            "rut" to AccountValidation.rut(rut),"correo" to AccountValidation.email(email),"password" to password))
        return login(email,password)
    }

    suspend fun restore(): User? {
        val saved = credentials.read()
        if (saved == null || saved.baseUrl != client.baseUrl) {
            sessionManager.clearSession(); status.value="Inicia sesión para conectar con el servidor."; return null
        }
        if (saved.expiresAt <= System.currentTimeMillis()) return expireRemote(saved)
        return try {
            val me = cacheUser(client.request("GET","api/v1/users/me",token=saved.token).asJsonObject)
            check(me.id == saved.localId)
            if (lock.tryLock()) try { renewIfNeeded(saved) } finally { lock.unlock() }
            db.patientSpecialistAssignmentDao().clearRemoteAssignments()
            sessionManager.saveSession(me.id)
            if(scheduleSync) ApiSyncWorker.enqueue(context)
            me
        } catch (e: ApiException) {
            if (e.status == 401) expireRemote(saved)
            else if (e.status == 403) { credentials.clear(); sessionManager.clearSession(); null }
            else throw e
        } catch (e: java.io.IOException) {
            status.value="Sin conexión. Mostrando tus registros guardados en este teléfono."
            val user = db.userDao().getUserById(saved.localId)
            // Specialist/admin access must be revalidated online before exposing third-party records.
            if (user?.role == UserRole.PATIENT) { sessionManager.saveSession(user.id); user }
            else { sessionManager.clearSession(); null }
        }
    }

    suspend fun logout() {
        val saved=credentials.read()
        credentials.clear(); sessionManager.clearSession(); needsReauth.value=false
        com.tinnomore.sprint3.TherapyReminders.cancel(context)
        db.patientSpecialistAssignmentDao().clearRemoteAssignments()
        status.value="Sesión cerrada."
        try { lock.withLock { saved?.takeIf { it.baseUrl == client.baseUrl && it.expiresAt > System.currentTimeMillis() }?.let { client.request("POST","api/v1/auth/logout",token=it.token) } } }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { /* Local logout always succeeds; a disconnected token expires on the server. */ }
    }

    suspend fun updateProfile(id: Long,name: String,rut: String,email: String,password: String,newPassword: String?): User = lock.withLock {
        val session=active(); require(session.localId==id)
        val old=db.userDao().getUserById(id) ?: error("Missing user")
        require(AccountValidation.normalizedRut(rut)==AccountValidation.normalizedRut(old.rut)) { "La API no permite cambiar el RUT." }
        newPassword?.let { AccountValidation.password(it) }
        val fresh=client.request("POST","api/v1/auth/login",json("correo" to old.email,"password" to password)).asJsonObject
        val freshToken=fresh["access_token"].asString
        val verified=client.request("GET","api/v1/users/me",token=freshToken).asJsonObject
        require(verified["userid"].asString==session.remoteId)
        val updated=client.request("PATCH","api/v1/users/me",json("nombre" to AccountValidation.name(name),
            "correo" to AccountValidation.email(email),"password" to newPassword),freshToken).asJsonObject
        val user=cacheUser(updated)
        // Password changes revoke every previous bearer. Obtain a new one before continuing.
        if (newPassword != null) {
            credentials.clear(); sessionManager.clearSession()
            val renewed=client.request("POST","api/v1/auth/login",json("correo" to user.email,"password" to newPassword)).asJsonObject
            credentials.save(session.copy(token=renewed["access_token"].asString,expiresAt=System.currentTimeMillis()+renewed["expires_in"].asLong*1000))
            sessionManager.saveSession(id)
        } else credentials.save(session.copy(token=freshToken,expiresAt=System.currentTimeMillis()+fresh["expires_in"].asLong*1000))
        user
    }

    suspend fun resetPassword(actorId: Long,targetId: Long,password: String,confirmation: String) = lock.withLock {
        val session=active(); require(session.localId==actorId)
        require(db.userDao().getUserById(actorId)?.role==UserRole.ADMIN)
        AccountValidation.password(password); AccountValidation.confirmation(password,confirmation)
        cacheUser(client.request("PATCH","api/v1/users/${remote(targetId)}",json("password" to password),session.token).asJsonObject)
        if(actorId==targetId) { credentials.clear(); sessionManager.clearSession() }
        Unit
    }

    suspend fun refreshDirectory(session: ApiSession, role: UserRole): List<JsonObject> {
        val users = if(role==UserRole.ADMIN) client.pages("api/v1/users",session.token) else emptyList()
        val patients = if(role==UserRole.SPECIALIST) client.pages("api/v1/pacientes",session.token) else emptyList()
        val specialists = client.pages("api/v1/especialistas",session.token)
        val assignments = client.pages("api/v1/asignaciones",session.token)
        // 0.5.10: un registro raro (usuario eliminado, campo omitido) ya no rompe toda la sincronización:
        // se omite ese registro y el resto de las vinculaciones sigue funcionando.
        db.withTransaction {
            users.filter { it.text("userid")!=null }.forEach { cacheUser(it) }
            patients.filter { it.text("userid")!=null }.forEach { cacheUser(it,UserRole.PATIENT) }
            if(role!=UserRole.ADMIN) specialists.filter { it.text("userid").let { id -> id!=null && id!=session.remoteId } }.forEach { cacheUser(it,UserRole.SPECIALIST) }
            db.patientSpecialistAssignmentDao().clearRemoteAssignments()
            val today=LocalDate.now(ZoneOffset.UTC)
            fun day(value: String?): LocalDate? = value?.let { runCatching { LocalDate.parse(it.take(10)) }.getOrNull() }
            assignments.filter { a -> a.text("estado")=="accepted" && day(a.text("fecha_inicio"))?.isAfter(today)==false &&
                (day(a.text("fecha_fin"))?.isBefore(today)?.not() ?: true) }.forEach { a ->
                val p=a.text("paciente_id")?.let { cache.remoteUser(it) }?.localId
                val s=a.text("especialista_id")?.let { cache.remoteUser(it) }?.localId
                if(p!=null && s!=null) db.patientSpecialistAssignmentDao().insert(PatientSpecialistAssignment(patientId=p,specialistId=s))
            }
        }
        return assignments
    }

    suspend fun assign(actorId: Long,patientId: Long,specialistId: Long,remove: Boolean) = lock.withLock {
        val session=active(); require(session.localId==actorId)
        val patient=remote(patientId); val specialist=remote(specialistId)
        if(remove) {
            val links=client.pages("api/v1/asignaciones",session.token).filter {
                it.text("paciente_id")==patient && it.text("especialista_id")==specialist && it.text("estado")=="accepted"
            }
            links.mapNotNull { it.text("asignacion_id") }.forEach { client.request("POST","api/v1/asignaciones/$it/end",token=session.token) }
        } else client.request("POST","api/v1/asignaciones",json("paciente_id" to patient,"especialista_id" to specialist,
            "fecha_inicio" to LocalDate.now(ZoneOffset.UTC)),session.token)
        refreshDirectory(session,db.userDao().getUserById(actorId)!!.role)
    }

    companion object {
        internal const val RENEW_WINDOW_MS = 3L * 24 * 60 * 60 * 1000
        internal const val RENEW_RETRY_MS = 10L * 60 * 1000
        internal fun shouldRenew(expiresAt: Long, now: Long, lastAttempt: Long, unsupported: Boolean): Boolean =
            !unsupported && expiresAt > now && expiresAt - now < RENEW_WINDOW_MS && now - lastAttempt >= RENEW_RETRY_MS
        @Volatile var instance: ApiRuntime? = null; internal set
        fun initialize(context: Context): ApiRuntime = instance ?: synchronized(this) {
            instance ?: ApiRuntime(context.applicationContext).also { instance=it }
        }
    }
}
