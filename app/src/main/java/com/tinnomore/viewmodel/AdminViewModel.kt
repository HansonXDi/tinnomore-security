package com.tinnomore.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.tinnomore.data.SessionManager
import com.tinnomore.data.account.AccountValidationException
import com.tinnomore.data.db.AppDatabase
import com.tinnomore.data.db.entity.User
import com.tinnomore.data.db.entity.UserRole
import com.tinnomore.data.repository.AssignmentRepository
import com.tinnomore.data.repository.UserRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

/** HU06/18: derive permissions from the persisted session and the current database role. */
@OptIn(ExperimentalCoroutinesApi::class)
class AdminViewModel(application: Application) : AndroidViewModel(application) {
    private val db = AppDatabase.getDatabase(application)
    private val repository = UserRepository(db.userDao(), com.tinnomore.data.remote.ApiRuntime.initialize(application))
    private val assignmentRepo = AssignmentRepository(db.patientSpecialistAssignmentDao(), db.userDao(), com.tinnomore.data.remote.ApiRuntime.initialize(application))
    private val sessionManager = SessionManager(application)
    private val activeUser = sessionManager.savedUserId.flatMapLatest { id ->
        if (id == null) flowOf(null) else repository.observeUserById(id)
    }
    val isAdmin = activeUser.map { it?.role == UserRole.ADMIN }
    val allUsers = activeUser.flatMapLatest { actor ->
        if (actor?.role == UserRole.ADMIN) repository.getAllUsers() else flowOf(emptyList())
    }
    val specialists = allUsers.map { users -> users.filter { it.role == UserRole.SPECIALIST } }
    val patientSpecialistIds = activeUser.flatMapLatest { actor ->
        if (actor?.role == UserRole.ADMIN) assignmentRepo.getAllAssignments().map { assignments ->
            assignments.groupBy({ it.patientId }, { it.specialistId })
        } else flowOf(emptyMap())
    }
    private val _message = MutableStateFlow<String?>(null)
    val message = _message.asStateFlow()
    private val _isSaving = MutableStateFlow(false)
    val isSaving = _isSaving.asStateFlow()

    private suspend fun adminId(): Long {
        val id = sessionManager.savedUserId.first()
            ?: throw AccountValidationException("Inicia sesión como administrador para continuar.")
        if (repository.getUserById(id)?.role != UserRole.ADMIN) {
            throw AccountValidationException("Solo un administrador puede gestionar las cuentas.")
        }
        return id
    }

    private fun perform(action: suspend (Long) -> Unit) {
        if (_isSaving.value) return
        _isSaving.value = true
        _message.value = null
        viewModelScope.launch {
            try { action(adminId()) }
            catch (error: IllegalArgumentException) { _message.value = error.message }
            catch (error: Exception) {
                if (error is CancellationException) throw error
                _message.value = com.tinnomore.data.remote.apiMessage(error)
            } finally { _isSaving.value = false }
        }
    }

    fun deleteUser(user: User) = perform { id -> repository.deleteByAdmin(id, user.id) }
    fun assignSpecialist(patientId: Long, specialistId: Long) = perform { id ->
        assignmentRepo.assignByAdmin(id, patientId, specialistId)
    }
    fun unassignSpecialist(patientId: Long, specialistId: Long) = perform { id ->
        assignmentRepo.unassignByAdmin(id, patientId, specialistId)
    }
    fun resetPassword(userId: Long, password: String, confirmation: String, onSuccess: () -> Unit) = perform { id ->
        repository.resetPasswordByAdmin(id, userId, password, confirmation)
        _message.value = "Contraseña actualizada."
        onSuccess()
    }
    fun clearMessage() { _message.value = null }
}
