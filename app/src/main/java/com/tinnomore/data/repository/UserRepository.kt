package com.tinnomore.data.repository

import com.tinnomore.data.account.AccountValidation
import com.tinnomore.data.account.AccountValidationException
import com.tinnomore.data.account.PasswordHasher
import com.tinnomore.data.db.dao.UserDao
import com.tinnomore.data.db.entity.User
import com.tinnomore.data.db.entity.UserRole
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

class UserRepository(private val dao: UserDao, private val api: com.tinnomore.data.remote.ApiRuntime? = null) {
    fun getAllUsers(): Flow<List<User>> = if (api != null) dao.remoteUsers() else dao.getAllUsers()
    fun getAllPatients(): Flow<List<User>> = dao.getAllPatients()
    fun observeUserById(id: Long): Flow<User?> = dao.observeUserById(id)
    suspend fun getUserById(id: Long): User? = dao.getUserById(id)

    suspend fun login(email: String, password: String): User? = withContext(Dispatchers.Default) {
        api?.let { return@withContext it.login(email, password) }
        val user = dao.getUserByEmail(AccountValidation.normalizedEmail(email)) ?: return@withContext null
        if (!PasswordHasher.verify(password, user.password)) return@withContext null
        if (PasswordHasher.isEncoded(user.password)) return@withContext user
        val replacement = PasswordHasher.hash(password)
        // A simultaneous password reset must win over the upgrade of an old credential.
        if (dao.replacePassword(user.id, user.password, replacement) != 1) return@withContext null
        user.copy(password = replacement)
    }

    /** 0.5.8: solo con API; una cuenta local no tiene cómo validar el token de Google. */
    suspend fun loginWithGoogle(idToken: String): User = withContext(Dispatchers.Default) {
        val remote = api ?: throw IllegalArgumentException("Iniciar sesión con Google requiere conexión con el servidor.")
        remote.loginWithGoogle(idToken)
    }

    suspend fun registerPatient(name: String, rut: String, email: String, password: String, confirmation: String): User =
        withContext(Dispatchers.Default) {
            api?.let { return@withContext it.register(name, rut, email, password, confirmation) }
            val validName = AccountValidation.name(name)
            val validEmail = AccountValidation.email(email)
            val validRut = AccountValidation.rut(rut)
            AccountValidation.password(password)
            AccountValidation.confirmation(password, confirmation)
            val user = User(name = validName, rut = validRut, email = validEmail,
                password = PasswordHasher.hash(password), role = UserRole.PATIENT)
            user.copy(id = dao.insertRegisteredPatient(user))
        }

    suspend fun updateOwnProfile(
        userId: Long, name: String, rut: String, email: String, currentPassword: String,
        newPassword: String? = null
    ): User = withContext(Dispatchers.Default) {
        api?.let { return@withContext it.updateProfile(userId, name, rut, email, currentPassword, newPassword) }
        val existing = dao.getUserById(userId) ?: throw AccountValidationException("La cuenta ya no está disponible.")
        if (!PasswordHasher.verify(currentPassword, existing.password)) {
            throw AccountValidationException("La contraseña actual es incorrecta.")
        }
        val validName = AccountValidation.name(name)
        val validEmail = AccountValidation.email(email)
        val validRut = if (AccountValidation.normalizedRut(rut) == AccountValidation.normalizedRut(existing.rut)) {
            existing.rut
        } else AccountValidation.rut(rut)
        val replacement = if (newPassword != null) {
            AccountValidation.password(newPassword)
            PasswordHasher.hash(newPassword)
        } else if (!PasswordHasher.isEncoded(existing.password)) PasswordHasher.hash(currentPassword)
        else existing.password
        dao.updateProfile(userId, existing.password, validName, validRut, validEmail, replacement)
    }

    suspend fun deleteByAdmin(actorId: Long, targetId: Long) {
        if (api != null) throw AccountValidationException("La API no ofrece eliminación de cuentas.")
        dao.deleteByAdmin(actorId, targetId)
    }

    suspend fun resetPasswordByAdmin(actorId: Long, targetId: Long, password: String, confirmation: String) =
        withContext(Dispatchers.Default) {
            api?.let { return@withContext it.resetPassword(actorId, targetId, password, confirmation) }
            if (dao.getUserById(actorId)?.role != UserRole.ADMIN) throw AccountValidationException("Solo un administrador puede gestionar las cuentas.")
            AccountValidation.password(password)
            AccountValidation.confirmation(password, confirmation)
            dao.resetPasswordByAdmin(actorId, targetId, PasswordHasher.hash(password))
        }
}
