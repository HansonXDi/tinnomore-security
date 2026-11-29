package com.tinnomore.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.tinnomore.data.SessionManager
import com.tinnomore.data.account.AccountValidationException
import com.tinnomore.data.db.AppDatabase
import com.tinnomore.data.db.entity.User
import com.tinnomore.data.repository.UserRepository
import com.tinnomore.service.TherapyPlaybackService
import com.tinnomore.widget.TherapyWidgetProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

/** Local account authentication; Room profile changes are reflected in the active session. */
@OptIn(ExperimentalCoroutinesApi::class)
class AuthViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = UserRepository(AppDatabase.getDatabase(application).userDao(), com.tinnomore.data.remote.ApiRuntime.initialize(application))
    private val sessionManager = SessionManager(application)
    private val _currentUser = MutableStateFlow<User?>(null)
    val currentUser: StateFlow<User?> = _currentUser.asStateFlow()
    private val _loginError = MutableStateFlow<String?>(null)
    val loginError: StateFlow<String?> = _loginError.asStateFlow()
    private val _registrationError = MutableStateFlow<String?>(null)
    val registrationError: StateFlow<String?> = _registrationError.asStateFlow()
    private val _isSessionLoading = MutableStateFlow(true)
    val isSessionLoading: StateFlow<Boolean> = _isSessionLoading.asStateFlow()
    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()
    /** 0.5.8: nombre y correo de Google para completar el registro cuando la cuenta aún no existe. */
    private val _googlePrefill = MutableStateFlow<Pair<String, String>?>(null)
    val googlePrefill: StateFlow<Pair<String, String>?> = _googlePrefill.asStateFlow()

    init {
        viewModelScope.launch {
            try { com.tinnomore.data.remote.ApiRuntime.initialize(application).restore() }
            catch (e: Exception) { if(e is CancellationException) throw e; sessionManager.clearSession(); _loginError.value=com.tinnomore.data.remote.apiMessage(e) }
            sessionManager.savedUserId.flatMapLatest { id ->
                if (id == null) flowOf(null) else repository.observeUserById(id)
            }.catch { error ->
                if (error is CancellationException) throw error
                _loginError.value = "No se pudo recuperar tu sesión. Intenta iniciar sesión de nuevo."
                emit(null)
            }.collect { user ->
                _currentUser.value = user
                _isSessionLoading.value = false
                TherapyWidgetProvider.refresh(getApplication())
            }
        }
    }

    fun login(email: String, password: String) {
        if (_isLoading.value) return
        if (email.isBlank() || password.isBlank()) {
            _loginError.value = "Por favor ingresa correo y contraseña"
            return
        }
        _isLoading.value = true
        viewModelScope.launch {
            try {
                val user = repository.login(email, password)
                if (user == null) _loginError.value = "Correo o contraseña incorrectos"
                else {
                    sessionManager.saveSession(user.id)
                    _currentUser.value = user
                    _loginError.value = null
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                _loginError.value = com.tinnomore.data.remote.apiMessage(error)
            } finally { _isLoading.value = false }
        }
    }

    /**
     * 0.5.8: inicia sesión con un ID token de Google ya obtenido en el teléfono.
     * Devuelve true si la cuenta no existe en el servidor (HTTP 404): la pantalla
     * abre el registro con el nombre y el correo de Google ya escritos.
     */
    fun loginWithGoogle(idToken: String, email: String, name: String, onNeedsRegistration: () -> Unit) {
        if (_isLoading.value) return
        _isLoading.value = true
        _loginError.value = null
        viewModelScope.launch {
            try {
                val user = repository.loginWithGoogle(idToken)
                sessionManager.saveSession(user.id)
                _currentUser.value = user
            } catch (error: com.tinnomore.data.remote.ApiException) {
                if (error.status == 404) {
                    _googlePrefill.value = name to email
                    _registrationError.value = "Aún no tienes cuenta con $email. Completa tu RUT y una contraseña para crearla."
                    onNeedsRegistration()
                } else _loginError.value = com.tinnomore.data.remote.apiMessage(error)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                _loginError.value = com.tinnomore.data.remote.apiMessage(error)
            } finally { _isLoading.value = false }
        }
    }

    fun showLoginError(message: String) { _loginError.value = message }
    fun consumeGooglePrefill(): Pair<String, String>? = _googlePrefill.value.also { _googlePrefill.value = null }

    fun register(name: String, rut: String, email: String, password: String, confirmation: String) {
        if (_isLoading.value) return
        _isLoading.value = true
        _registrationError.value = null
        viewModelScope.launch {
            try {
                val user = repository.registerPatient(name, rut, email, password, confirmation)
                sessionManager.saveSession(user.id)
                _currentUser.value = user
            } catch (error: AccountValidationException) {
                _registrationError.value = error.message
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                _registrationError.value = com.tinnomore.data.remote.apiMessage(error) + " Si el registro se alcanzó a crear, inicia sesión."
            } finally { _isLoading.value = false }
        }
    }

    fun refreshCurrentUser() {
        val id = _currentUser.value?.id ?: return
        viewModelScope.launch { _currentUser.value = repository.getUserById(id) }
    }

    fun logout() {
        viewModelScope.launch {
            TherapyPlaybackService.stopForLogout(getApplication())
            com.tinnomore.data.remote.ApiRuntime.initialize(getApplication()).logout()
            _currentUser.value = null
            _loginError.value = null
            _registrationError.value = null
        }
    }

    fun clearError() { _loginError.value = null }
    fun clearRegistrationError() { _registrationError.value = null }
}
