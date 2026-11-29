package com.tinnomore.ui.screen.admin

import com.tinnomore.ui.components.AppTopBar


import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.runtime.saveable.rememberSaveable
import com.tinnomore.data.account.AccountValidation
import com.tinnomore.data.account.UserSearch
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tinnomore.data.db.entity.User
import com.tinnomore.data.db.entity.UserRole
import com.tinnomore.viewmodel.AdminViewModel

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AdminScreen(
    user: User?,
    onLogout: () -> Unit,
    vm: AdminViewModel = viewModel()
) {
    val allUsers by vm.allUsers.collectAsState(initial = emptyList())
    val specialists by vm.specialists.collectAsState(initial = emptyList())
    val patientSpecialistIds by vm.patientSpecialistIds.collectAsState(initial = emptyMap())
    val isAdmin by vm.isAdmin.collectAsState(initial = false)
    val message by vm.message.collectAsState()
    val isSaving by vm.isSaving.collectAsState()
    val focusManager = LocalFocusManager.current
    var searchQuery by rememberSaveable { mutableStateOf("") }
    val filteredUsers = remember(allUsers, searchQuery) { UserSearch.filter(allUsers, searchQuery) }
    var toReset by remember { mutableStateOf<User?>(null) }
    var toAssign by remember { mutableStateOf<User?>(null) }

    if (user?.role != UserRole.ADMIN || !isAdmin) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("Se requiere una sesión de administrador.")
        }
        return
    }

    Scaffold(
        topBar = {
            AppTopBar(
                title = { Text("Administración", style = MaterialTheme.typography.titleLarge) },
                actions = {
                    IconButton(onClick = onLogout) {
                        Icon(Icons.Default.Logout, "Cerrar sesión", tint = Color.White)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor    = Color(0xFF5A4E8C),
                    titleContentColor = Color.White
                )
            )
        }
    ) { padding ->
        // Header and results share one scroll area so large system fonts leave every action reachable.
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding).imePadding().testTag("admin-directory"),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item(key = "summary") {
                Text("Gestión de usuarios", style = MaterialTheme.typography.headlineMedium)
                Text(
                    "${allUsers.size} usuarios en el sistema",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp, bottom = 12.dp)
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    RoleSummary("Pacientes", allUsers.count { it.role == UserRole.PATIENT })
                    RoleSummary("Especialistas", allUsers.count { it.role == UserRole.SPECIALIST })
                    RoleSummary("Administradores", allUsers.count { it.role == UserRole.ADMIN })
                }
            }
            item(key = "search") {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    label = { Text("Buscar usuarios") },
                    supportingText = { Text("Por nombre, RUT o correo electrónico") },
                    leadingIcon = { Icon(Icons.Default.Search, null) },
                    trailingIcon = if (searchQuery.isNotEmpty()) {
                        { IconButton(onClick = { searchQuery = "" }) { Icon(Icons.Default.Close, "Limpiar búsqueda") } }
                    } else null,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                    modifier = Modifier.fillMaxWidth().testTag("admin-search")
                )
                if (searchQuery.isNotBlank()) {
                    Text(
                        if (filteredUsers.size == 1) "1 resultado" else "${filteredUsers.size} resultados",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                }
            }
            message?.let { text ->
                item(key = "message") { Text(text, color = MaterialTheme.colorScheme.primary) }
            }
            if (filteredUsers.isEmpty()) {
                item(key = "empty") { Text("No se han encontrado usuarios con ese criterio") }
            }
            items(filteredUsers, key = { "user-${it.id}" }) { u ->
                UserCard(
                    u = u,
                    onReset = { vm.clearMessage(); toReset = u },
                    onAssign = { toAssign = u }.takeIf { u.role == UserRole.PATIENT }
                )
            }
        }
    }

    toReset?.let { target ->
        var password by remember(target.id) { mutableStateOf("") }
        var confirmation by remember(target.id) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { if (!isSaving) toReset = null },
            title = { Text("Actualizar contraseña") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(target.name)
                    Text(target.email, style = MaterialTheme.typography.bodySmall)
                    Text(AccountValidation.PASSWORD_HINT, style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(password, { password = it; vm.clearMessage() },
                        label = { Text("Nueva contraseña") }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                    OutlinedTextField(confirmation, { confirmation = it; vm.clearMessage() },
                        label = { Text("Confirmar contraseña") }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                    message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = { Button(enabled = !isSaving, onClick = {
                vm.resetPassword(target.id, password, confirmation) { toReset = null }
            }) { Text(if (isSaving) "Guardando…" else "Guardar contraseña") } },
            dismissButton = { TextButton(enabled = !isSaving, onClick = { toReset = null; vm.clearMessage() }) { Text("Cancelar") } }
        )
    }

    // Diálogo de asignación de especialista(s) a un paciente
    toAssign?.let { patient ->
        val assignedIds = patientSpecialistIds[patient.id].orEmpty()
        AlertDialog(
            onDismissRequest = { toAssign = null },
            title = { Text("Asignar especialista a ${patient.name}") },
            text = {
                if (specialists.isEmpty()) {
                    Text("No hay especialistas registrados en el sistema.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                        specialists.forEach { s ->
                            val isAssigned = assignedIds.contains(s.id)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = isAssigned,
                                    enabled = !isSaving,
                                    onCheckedChange = { checked ->
                                        if (checked) vm.assignSpecialist(patient.id, s.id)
                                        else vm.unassignSpecialist(patient.id, s.id)
                                    }
                                )
                                Column(Modifier.weight(1f)) {
                                    Text(s.name, fontWeight = FontWeight.SemiBold)
                                    Text(s.email, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { toAssign = null }) { Text("Listo") }
            }
        )
    }
}

@Composable
private fun RoleSummary(label: String, count: Int) {
    Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = MaterialTheme.shapes.medium) {
        Text(
            "$label: $count",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UserCard(u: User, onReset: () -> Unit, onAssign: (() -> Unit)? = null) {
    val roleColor = when (u.role) {
        UserRole.PATIENT    -> Color(0xFF3E6A93)
        UserRole.SPECIALIST -> Color(0xFF3F7D6F)
        UserRole.ADMIN      -> Color(0xFF5A4E8C)
    }
    Card(
        modifier  = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(2.dp)
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            com.tinnomore.sprint3.UserAvatar(u)
            Text(u.name, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface)
            Text("RUT: ${u.rut.ifBlank { "No disponible" }}", style = MaterialTheme.typography.bodyMedium)
            Text(u.email.ifBlank { "Correo no disponible" }, style = MaterialTheme.typography.bodyMedium)
            Surface(color = roleColor, shape = MaterialTheme.shapes.small) {
                Text(
                    when (u.role) {
                        UserRole.PATIENT -> "Paciente"
                        UserRole.SPECIALIST -> "Especialista"
                        UserRole.ADMIN -> "Administrador"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (onAssign != null) {
                    OutlinedButton(onClick = onAssign) {
                        Icon(Icons.Default.PersonAdd, null, Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Asignar especialista")
                    }
                }
                OutlinedButton(onClick = onReset) {
                    Icon(Icons.Default.LockReset, null, Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Actualizar contraseña")
                }
            }
        }
    }
}
