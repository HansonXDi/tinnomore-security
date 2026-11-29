package com.tinnomore.ui.screen.auth

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.tinnomore.data.account.AccountValidation
import com.tinnomore.data.db.entity.User
import com.tinnomore.viewmodel.AuthViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RegisterScreen(authViewModel: AuthViewModel, onRegistered: (User) -> Unit, onBack: () -> Unit) {
    val currentUser by authViewModel.currentUser.collectAsState()
    val error by authViewModel.registrationError.collectAsState()
    val isLoading by authViewModel.isLoading.collectAsState()
    // 0.5.8: si se llegó desde "Continuar con Google", nombre y correo vienen escritos.
    val googlePrefill = remember { authViewModel.consumeGooglePrefill() }
    var name by rememberSaveable { mutableStateOf(googlePrefill?.first.orEmpty()) }
    var rut by rememberSaveable { mutableStateOf("") }
    var email by rememberSaveable { mutableStateOf(googlePrefill?.second.orEmpty()) }
    // Passwords stay in memory; never put them in a saved-instance-state bundle.
    var password by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    LaunchedEffect(Unit) { if (googlePrefill == null) authViewModel.clearRegistrationError() }
    fun submit() { focusManager.clearFocus(); authViewModel.register(name, rut, email, password, confirmation) }
    val passwordToggle: @Composable () -> Unit = {
        IconButton(onClick = { showPassword = !showPassword }) {
            Icon(if (showPassword) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                contentDescription = if (showPassword) "Ocultar contraseña" else "Mostrar contraseña")
        }
    }
    val next = KeyboardActions(onNext = { focusManager.moveFocus(FocusDirection.Down) })
    LaunchedEffect(currentUser) { currentUser?.let(onRegistered) }

    Scaffold(topBar = {
        TopAppBar(title = { Text("Registro") }, navigationIcon = {
            IconButton(onClick = onBack, enabled = !isLoading) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Volver") }
        }, actions = { com.tinnomore.sprint3.HelpButton("register") })
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).imePadding()
            .verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("Crea tu perfil", style = MaterialTheme.typography.headlineSmall)
            Text("Guarda tus terapias y lleva un seguimiento de tus síntomas.", style = MaterialTheme.typography.bodyMedium)
            OutlinedTextField(name, { name = it; authViewModel.clearRegistrationError() },
                label = { Text("Nombre completo") }, singleLine = true, enabled = !isLoading, modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Next), keyboardActions = next)
            OutlinedTextField(rut, { rut = it; authViewModel.clearRegistrationError() },
                label = { Text("RUT") }, placeholder = { Text("12345678-5") },
                supportingText = { Text("Incluye el dígito verificador") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, autoCorrectEnabled = false, imeAction = ImeAction.Next), keyboardActions = next,
                singleLine = true, enabled = !isLoading, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(email, { email = it; authViewModel.clearRegistrationError() },
                label = { Text("Correo electrónico") }, singleLine = true, enabled = !isLoading,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, autoCorrectEnabled = false, imeAction = ImeAction.Next), keyboardActions = next,
                modifier = Modifier.fillMaxWidth())
            OutlinedTextField(password, { password = it; authViewModel.clearRegistrationError() },
                label = { Text("Contraseña") }, singleLine = true, enabled = !isLoading,
                supportingText = { Text(AccountValidation.PASSWORD_HINT) }, trailingIcon = passwordToggle,
                visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false, imeAction = ImeAction.Next), keyboardActions = next,
                modifier = Modifier.fillMaxWidth())
            OutlinedTextField(confirmation, { confirmation = it; authViewModel.clearRegistrationError() },
                label = { Text("Confirmar contraseña") }, singleLine = true, enabled = !isLoading,
                visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submit() }), modifier = Modifier.fillMaxWidth())
            error?.let {
                Surface(color = MaterialTheme.colorScheme.errorContainer, shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }) {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.padding(12.dp))
                }
            }
            Button(onClick = { submit() },
                enabled = !isLoading, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                if (isLoading) CircularProgressIndicator(Modifier.size(22.dp), color = MaterialTheme.colorScheme.onPrimary, strokeWidth = 2.dp)
                else Text("Crear Cuenta", style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}
