package com.tinnomore.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SyncProblem
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.tinnomore.data.db.entity.User
import com.tinnomore.data.db.entity.UserRole
import com.tinnomore.data.remote.ApiRuntime
import com.tinnomore.data.remote.apiMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * 0.5.10: aviso cuando venció la sesión con el servidor. El paciente sigue usando la app;
 * solo escribe su contraseña para volver a sincronizar (no se guarda en el teléfono).
 */
@Composable
fun ReauthBanner(user: User, modifier: Modifier = Modifier) {
    if (user.role != UserRole.PATIENT) return
    val context = LocalContext.current
    val api = remember { ApiRuntime.initialize(context) }
    val needed by api.needsReauth.collectAsState()
    if (!needed) return
    var open by remember { mutableStateOf(false) }
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, modifier = modifier.fillMaxWidth().clickable { open = true }) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.SyncProblem, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
            Spacer(Modifier.width(12.dp))
            Text("Tu sesión con el servidor venció. Tus datos siguen aquí.", Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
            TextButton(onClick = { open = true }) { Text("Reconectar") }
        }
    }
    if (open) ReauthDialog(user, api) { open = false }
}

@Composable
private fun ReauthDialog(user: User, api: ApiRuntime, onClose: () -> Unit) {
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    fun fromGoogle() {
        if (busy) return
        error = null
        scope.launch {
            when (val r = com.tinnomore.ui.screen.auth.GooglePasswords.pick(context)) {
                is com.tinnomore.ui.screen.auth.GooglePasswords.Pick.Found ->
                    if (r.email.trim().equals(user.email.trim(), ignoreCase = true)) {
                        busy = true
                        try { api.login(user.email, r.password); onClose() }
                        catch (e: CancellationException) { throw e }
                        catch (e: Exception) { error = apiMessage(e) }
                        finally { busy = false }
                    } else error = "Esa contraseña guardada es de otra cuenta (${r.email})."
                com.tinnomore.ui.screen.auth.GooglePasswords.Pick.None -> error = com.tinnomore.ui.screen.auth.GooglePasswords.NONE_MESSAGE
                is com.tinnomore.ui.screen.auth.GooglePasswords.Pick.Failure -> error = r.message
                com.tinnomore.ui.screen.auth.GooglePasswords.Pick.Cancelled -> Unit
            }
        }
    }
    fun submit() {
        if (busy || password.isBlank()) return
        busy = true; error = null
        scope.launch {
            try { api.login(user.email, password); com.tinnomore.ui.screen.auth.GooglePasswords.offerSave(context, user.email, password); onClose() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = apiMessage(e) }
            finally { busy = false }
        }
    }
    AlertDialog(
        onDismissRequest = { if (!busy) onClose() },
        title = { Text("Volver a conectar") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Ingresa la contraseña de ${user.email} para seguir sincronizando con el servidor.")
                OutlinedTextField(password, { password = it; error = null }, label = { Text("Contraseña") }, singleLine = true,
                    enabled = !busy, visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { submit() }), modifier = Modifier.fillMaxWidth())
                TextButton(onClick = ::fromGoogle, enabled = !busy, contentPadding = PaddingValues(0.dp)) { Text("Usar contraseña guardada en Google") }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
            }
        },
        confirmButton = { TextButton(onClick = ::submit, enabled = !busy && password.isNotBlank()) { Text(if (busy) "Conectando…" else "Conectar") } },
        dismissButton = { TextButton(onClick = onClose, enabled = !busy) { Text("Más tarde") } }
    )
}
