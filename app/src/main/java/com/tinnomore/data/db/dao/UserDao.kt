package com.tinnomore.data.db.dao

import androidx.room.*
import com.tinnomore.data.account.AccountValidation
import com.tinnomore.data.account.AccountValidationException
import com.tinnomore.data.db.entity.User
import com.tinnomore.data.db.entity.UserRole
import kotlinx.coroutines.flow.Flow

@Dao
interface UserDao {
    @Query("SELECT users.* FROM users INNER JOIN api_users ON users.id=api_users.localId ORDER BY name COLLATE NOCASE")
    fun remoteUsers(): Flow<List<User>>

    @Query("SELECT * FROM users ORDER BY name COLLATE NOCASE ASC, id ASC")
    fun getAllUsers(): Flow<List<User>>

    @Query("SELECT * FROM users ORDER BY name ASC")
    suspend fun getAllUsersSync(): List<User>

    @Query("SELECT * FROM users WHERE role = 'PATIENT' ORDER BY name ASC")
    fun getAllPatients(): Flow<List<User>>

    @Query("SELECT * FROM users WHERE id = :id LIMIT 1")
    suspend fun getUserById(id: Long): User?

    @Query("SELECT * FROM users WHERE id = :id LIMIT 1")
    fun observeUserById(id: Long): Flow<User?>

    @Query("SELECT * FROM users WHERE lower(trim(email)) = :email ORDER BY id LIMIT 1")
    suspend fun getUserByEmail(email: String): User?

    @Query("SELECT EXISTS(SELECT 1 FROM users WHERE lower(trim(email)) = :email AND id != :excludingId)")
    suspend fun emailExists(email: String, excludingId: Long = 0): Boolean

    @Query("SELECT EXISTS(SELECT 1 FROM users WHERE ltrim(upper(replace(replace(replace(trim(rut), '.', ''), '-', ''), ' ', '')), '0') = :rut AND id != :excludingId)")
    suspend fun rutExists(rut: String, excludingId: Long = 0): Boolean

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(user: User): Long

    @Update
    suspend fun update(user: User): Int

    @Delete
    suspend fun delete(user: User): Int

    @Query("UPDATE users SET password = :replacement WHERE id = :id AND password = :expected")
    suspend fun replacePassword(id: Long, expected: String, replacement: String): Int

    /** Uniqueness check and insert share a Room transaction, including concurrent registration. */
    @Transaction
    suspend fun insertRegisteredPatient(user: User): Long {
        if (emailExists(AccountValidation.normalizedEmail(user.email))) {
            throw AccountValidationException("Este correo electrónico ya está en uso.")
        }
        if (rutExists(AccountValidation.normalizedRut(user.rut))) {
            throw AccountValidationException("Este RUT ya está en uso.")
        }
        return insert(user.copy(id = 0, role = UserRole.PATIENT))
    }

    @Transaction
    suspend fun updateProfile(
        id: Long, expectedPassword: String, name: String, rut: String, email: String, password: String
    ): User {
        val existing = getUserById(id) ?: throw AccountValidationException("La cuenta ya no está disponible.")
        if (existing.password != expectedPassword) throw AccountValidationException("La contraseña cambió. Vuelve a intentarlo.")
        if (AccountValidation.normalizedEmail(existing.email) != email && emailExists(email, id)) {
            throw AccountValidationException("Este correo electrónico ya está en uso.")
        }
        // Preserve legacy demo RUT duplicates when the owner leaves that field unchanged.
        val normalizedRut = AccountValidation.normalizedRut(rut)
        if (AccountValidation.normalizedRut(existing.rut) != normalizedRut && rutExists(normalizedRut, id)) {
            throw AccountValidationException("Este RUT ya está en uso.")
        }
        val updated = existing.copy(name = name, rut = rut, email = email, password = password)
        update(updated)
        return updated
    }

    @Transaction
    suspend fun deleteByAdmin(actorId: Long, targetId: Long) {
        if (getUserById(actorId)?.role != UserRole.ADMIN) throw AccountValidationException("Solo un administrador puede gestionar las cuentas.")
        if (actorId == targetId) throw AccountValidationException("No puedes eliminar tu propia cuenta de administrador.")
        getUserById(targetId)?.let { delete(it) }
    }

    @Transaction
    suspend fun resetPasswordByAdmin(actorId: Long, targetId: Long, passwordHash: String) {
        if (getUserById(actorId)?.role != UserRole.ADMIN) throw AccountValidationException("Solo un administrador puede gestionar las cuentas.")
        val target = getUserById(targetId) ?: throw AccountValidationException("La cuenta ya no está disponible.")
        update(target.copy(password = passwordHash))
    }
}
