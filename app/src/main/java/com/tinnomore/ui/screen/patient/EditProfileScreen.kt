package com.tinnomore.ui.screen.patient

import com.tinnomore.ui.components.AppTopBar


import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.tinnomore.data.db.AppDatabase
import com.tinnomore.data.SessionManager
import com.tinnomore.data.account.AccountValidation
import com.tinnomore.data.db.entity.User
import com.tinnomore.data.repository.UserRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditProfileScreen(user: User, onBack: () -> Unit, onUpdated: (User) -> Unit) {
    val context = LocalContext.current.applicationContext
    val repository = remember(context) { UserRepository(AppDatabase.getDatabase(context).userDao(), com.tinnomore.data.remote.ApiRuntime.initialize(context)) }
    val session = remember(context) { SessionManager(context) }
    val scope = rememberCoroutineScope()
    var name by rememberSaveable(user.id) { mutableStateOf(user.name) }
    var email by rememberSaveable(user.id) { mutableStateOf(user.email) }
    var rut by rememberSaveable(user.id) { mutableStateOf(user.rut) }
    // Passwords are deliberately not put in saved-instance state.
    var currentPassword by remember(user.id) { mutableStateOf("") }
    var newPassword by remember(user.id) { mutableStateOf("") }
    var confirmation by remember(user.id) { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    Scaffold(topBar = {
        AppTopBar(title = { Text("Editar datos") }, navigationIcon = {
            IconButton(onClick = onBack, enabled = !saving) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Volver") }
        })
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("Tu información personal", style = MaterialTheme.typography.headlineSmall)
            OutlinedTextField(name, { name = it }, label = { Text("Nombre completo") }, singleLine = true,
                enabled = !saving, modifier = Modifier.fillMaxWidth().testTag("profile_name"))
            OutlinedTextField(rut, { rut = it }, label = { Text("RUT") }, singleLine = true,
                enabled = false, supportingText = { Text("El RUT no se puede modificar en el servidor.") }, modifier = Modifier.fillMaxWidth().testTag("profile_rut"))
            OutlinedTextField(email, { email = it }, label = { Text("Correo electrónico") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                enabled = !saving, modifier = Modifier.fillMaxWidth().testTag("profile_email"))
            HorizontalDivider()
            Text("Cambiar contraseña", style = MaterialTheme.typography.titleMedium)
            Text("Opcional. Déjala en blanco para conservar tu contraseña actual.", style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(newPassword, { newPassword = it }, label = { Text("Nueva contraseña") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                supportingText = { Text(AccountValidation.PASSWORD_HINT) },
                enabled = !saving, modifier = Modifier.fillMaxWidth().testTag("profile_new_password"))
            if (newPassword.isNotEmpty()) OutlinedTextField(confirmation, { confirmation = it },
                label = { Text("Repite la nueva contraseña") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                enabled = !saving, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(currentPassword, { currentPassword = it }, label = { Text("Contraseña actual") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                supportingText = { Text("Confirma tu identidad para guardar los cambios.") },
                enabled = !saving, modifier = Modifier.fillMaxWidth().testTag("profile_current_password"))
            error?.let {
                Text(it, color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("profile_error"))
            }
            Button(enabled = !saving, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("profile_save"), onClick = {
                if (newPassword.isNotEmpty() && newPassword != confirmation) {
                    error = "Las nuevas contraseñas no coinciden."
                } else {
                    saving = true
                    error = null
                    scope.launch {
                        try {
                            require(session.savedUserId.first() == user.id) { "Tu sesión cambió. Vuelve a iniciar sesión para editar tus datos." }
                            val updated = repository.updateOwnProfile(user.id, name, rut, email, currentPassword,
                                newPassword.takeIf { it.isNotEmpty() })
                            currentPassword = ""
                            newPassword = ""
                            confirmation = ""
                            withContext(Dispatchers.Main.immediate) { onUpdated(updated) }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: IllegalArgumentException) {
                            error = e.message ?: "Revisa los datos ingresados."
                        } catch (e: Exception) {
                            error = com.tinnomore.data.remote.apiMessage(e)
                        } finally {
                            saving = false
                        }
                    }
                }
            }) { Text(if (saving) "Guardando…" else "Guardar cambios") }
        }
    }
}
