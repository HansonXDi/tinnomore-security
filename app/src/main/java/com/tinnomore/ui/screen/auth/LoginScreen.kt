package com.tinnomore.ui.screen.auth

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Mail
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.tinnomore.R
import com.tinnomore.data.db.entity.User
import com.tinnomore.viewmodel.AuthViewModel
import kotlinx.coroutines.launch

@Composable
fun LoginScreen(
    authViewModel: AuthViewModel,
    onLoginSuccess: (User) -> Unit,
    onRegister: () -> Unit = {}
) {
    val currentUser by authViewModel.currentUser.collectAsState()
    val loginError  by authViewModel.loginError.collectAsState()
    val isLoading   by authViewModel.isLoading.collectAsState()

    var email    by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var googleBusy by remember { mutableStateOf(false) }
    val passwordFocus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // 0.5.12: credenciales escritas a mano, para ofrecer guardarlas en Google tras un inicio exitoso.
    var pendingSave by remember { mutableStateOf<Pair<String, String>?>(null) }
    var googlePasswordBusy by remember { mutableStateOf(false) }

    LaunchedEffect(currentUser) {
        val user = currentUser ?: return@LaunchedEffect
        pendingSave?.let { (savedEmail, savedPassword) -> GooglePasswords.offerSave(context, savedEmail, savedPassword) }
        pendingSave = null
        onLoginSuccess(user)
    }
    LaunchedEffect(loginError) { if (loginError != null) pendingSave = null }

    fun submit() {
        focusManager.clearFocus()
        pendingSave = email to password
        authViewModel.login(email, password)
    }

    fun useGooglePassword(auto: Boolean) {
        if (googlePasswordBusy || isLoading) return
        authViewModel.clearError()
        googlePasswordBusy = true
        scope.launch {
            when (val result = GooglePasswords.pick(context)) {
                is GooglePasswords.Pick.Found -> {
                    email = result.email; password = result.password
                    focusManager.clearFocus()
                    pendingSave = null
                    authViewModel.login(result.email, result.password)
                }
                GooglePasswords.Pick.None -> if (!auto) authViewModel.showLoginError(GooglePasswords.NONE_MESSAGE)
                is GooglePasswords.Pick.Failure -> if (!auto) authViewModel.showLoginError(result.message)
                GooglePasswords.Pick.Cancelled -> Unit
            }
            googlePasswordBusy = false
        }
    }

    // Si en este teléfono ya se guardó una contraseña en Google, se ofrece de inmediato (un toque para entrar).
    LaunchedEffect(Unit) {
        if (currentUser == null && GooglePasswords.anyOffered(context)) useGooglePassword(auto = true)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 28.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { com.tinnomore.sprint3.HelpButton("login") }
        Image(
            painter = painterResource(id = if (com.tinnomore.ui.theme.isTinDarkTheme()) R.drawable.logo_tinnomore_dark else R.drawable.logo_tinnomore_light),
            contentDescription = "TinNoMore",
            contentScale = ContentScale.Fit,
            modifier = Modifier.width(220.dp).padding(bottom = 8.dp)
        )
        Text(
            text      = "Encuentra la frecuencia de tu paz",
            style     = MaterialTheme.typography.titleMedium,
            color     = MaterialTheme.colorScheme.secondary,
            textAlign = TextAlign.Center
        )
        Text(
            text      = "Terapia adaptativa para el tinnitus",
            style     = MaterialTheme.typography.bodyMedium,
            color     = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier  = Modifier.padding(top = 4.dp, bottom = 36.dp)
        )

        OutlinedTextField(
            value         = email,
            onValueChange = { email = it; authViewModel.clearError() },
            label         = { Text("Correo electrónico") },
            placeholder   = { Text("nombre@correo.cl") },
            leadingIcon   = { Icon(Icons.Outlined.Mail, contentDescription = null) },
            modifier      = Modifier.fillMaxWidth(),
            enabled       = !isLoading,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, autoCorrectEnabled = false, imeAction = ImeAction.Next),
            keyboardActions = KeyboardActions(onNext = { passwordFocus.requestFocus() }),
            singleLine    = true,
            shape         = MaterialTheme.shapes.medium
        )

        Spacer(modifier = Modifier.height(14.dp))

        OutlinedTextField(
            value               = password,
            onValueChange       = { password = it; authViewModel.clearError() },
            label               = { Text("Contraseña") },
            leadingIcon         = { Icon(Icons.Outlined.Lock, contentDescription = null) },
            trailingIcon        = {
                IconButton(onClick = { showPassword = !showPassword }) {
                    Icon(
                        if (showPassword) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                        contentDescription = if (showPassword) "Ocultar contraseña" else "Mostrar contraseña"
                    )
                }
            },
            modifier            = Modifier.fillMaxWidth().focusRequester(passwordFocus),
            enabled             = !isLoading,
            visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions     = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false, imeAction = ImeAction.Done),
            keyboardActions     = KeyboardActions(onDone = { submit() }),
            singleLine          = true,
            shape               = MaterialTheme.shapes.medium
        )

        loginError?.let { err ->
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp).semantics { liveRegion = LiveRegionMode.Polite }
            ) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.onErrorContainer)
                    Spacer(Modifier.width(10.dp))
                    Text(err, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
                }
            }
        }

        Spacer(modifier = Modifier.height(24.dp))

        Button(
            onClick  = { submit() },
            enabled  = !isLoading,
            modifier = Modifier.fillMaxWidth().height(52.dp)
        ) {
            if (isLoading) {
                CircularProgressIndicator(color = MaterialTheme.colorScheme.onPrimary, strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
            } else {
                Text("Iniciar sesión", style = MaterialTheme.typography.titleMedium)
            }
        }

        TextButton(
            onClick = { useGooglePassword(auto = false) },
            enabled = !isLoading && !googlePasswordBusy,
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp).height(48.dp)
        ) {
            Icon(Icons.Outlined.Key, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Usar contraseña guardada en Google")
        }

        if (GoogleSignIn.enabled) {
            Row(Modifier.fillMaxWidth().padding(vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                HorizontalDivider(Modifier.weight(1f))
                Text("o", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 12.dp))
                HorizontalDivider(Modifier.weight(1f))
            }
            OutlinedButton(
                onClick = {
                    authViewModel.clearError()
                    googleBusy = true
                    scope.launch {
                        when (val result = GoogleSignIn.request(context)) {
                            is GoogleSignIn.Result.Success -> authViewModel.loginWithGoogle(
                                result.account.idToken, result.account.email, result.account.name, onNeedsRegistration = onRegister
                            )
                            is GoogleSignIn.Result.Failure -> authViewModel.showLoginError(result.message)
                            GoogleSignIn.Result.Cancelled -> Unit
                        }
                        googleBusy = false
                    }
                },
                enabled = !isLoading && !googleBusy,
                modifier = Modifier.fillMaxWidth().height(52.dp)
            ) {
                if (googleBusy) CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
                else Text("Continuar con Google", style = MaterialTheme.typography.titleMedium)
            }
        }

        Spacer(modifier = Modifier.height(if (GoogleSignIn.enabled) 12.dp else 24.dp))

        TextButton(
            onClick = { authViewModel.clearError(); onRegister() },
            enabled = !isLoading,
            modifier = Modifier.fillMaxWidth().height(48.dp)
        ) { Text("¿No tienes cuenta? ", color = MaterialTheme.colorScheme.onSurfaceVariant); Text("Registrarme", style = MaterialTheme.typography.titleSmall) }
    }
}
