package com.tinnomore.ui.screen.patient

import com.tinnomore.ui.components.AppTopBar


import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tinnomore.data.db.entity.User

private val SettingsPurple     = Color(0xFF5A4E8C)  // TinPurple
private val SettingsPurpleLight = Color(0xFFECE9F3)

/**
 * Pantalla de perfil, configuración y cierre de sesión.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    user: User?,
    onLogout: () -> Unit,
    onBack: () -> Unit = {},
    showBackButton: Boolean = false,
    onConnections: () -> Unit = {},
    onProfile: () -> Unit = {},
    onLibrary: () -> Unit = {}
) {
    Scaffold(
        topBar = {
            AppTopBar(
                title = { Text("Ajustes") },
                navigationIcon = {
                    if (showBackButton) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.Default.ArrowBack, "Volver", tint = Color.White)
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor    = SettingsPurple,
                    titleContentColor = Color.White
                )
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(padding)
                .padding(16.dp)
        ) {
            Spacer(Modifier.height(8.dp))

            // ── Perfil ────────────────────────────────────────────────────────
            Text("Mi perfil", fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.padding(bottom = 12.dp))

            Card(
                modifier = Modifier.fillMaxWidth(),
                colors   = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Row(
                    modifier          = Modifier.fillMaxWidth().padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    user?.let { com.tinnomore.sprint3.UserAvatar(it) }
                    Spacer(Modifier.width(14.dp))
                    Column {
                        Text(user?.name ?: "—", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                        Text(user?.email ?: "—", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("RUT: ${user?.rut ?: "—"}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }

            TextButton(onClick=onProfile) { Text("Editar mi perfil") }
            OutlinedButton(onClick=onConnections,modifier=Modifier.fillMaxWidth()) { Text("Conexión con especialistas") }

            Spacer(Modifier.height(24.dp))

            // ── Configuración ─────────────────────────────────────────────────
            Text("Configuración", fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.padding(bottom = 8.dp))

            user?.let { com.tinnomore.sprint3.SprintSettings(it.id,onLibrary,it.role==com.tinnomore.data.db.entity.UserRole.PATIENT) }
            // HU-10 CA1: «Recordatorios» en Ajustes de la app (también sigue disponible en Terapias).
            user?.takeIf { it.role==com.tinnomore.data.db.entity.UserRole.PATIENT }?.let { Spacer(Modifier.height(8.dp)); com.tinnomore.sprint3.TherapyRemindersSection(it.id) }

            Spacer(Modifier.height(24.dp))

            // ── Cerrar sesión ─────────────────────────────────────────────────
            OutlinedButton(
                onClick  = onLogout,
                modifier = Modifier.fillMaxWidth().height(50.dp),
                colors   = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
            ) {
                Icon(Icons.Default.Logout, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Cerrar sesión", fontWeight = FontWeight.SemiBold)
            }

            Spacer(Modifier.height(32.dp))
        }
    }
}

@Composable
private fun SettingsItem(icon: ImageVector, label: String, value: String, onClick: () -> Unit) {
    Card(
        onClick   = onClick,
        modifier  = Modifier.fillMaxWidth().padding(vertical = 3.dp),
        colors    = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(1.dp)
    ) {
        Row(
            modifier          = Modifier.fillMaxWidth().padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, null, tint = SettingsPurple, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(12.dp))
            Text(label, modifier = Modifier.weight(1f), fontSize = 14.sp)
            Text(value, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Icon(Icons.Default.ChevronRight, null, tint = Color.LightGray, modifier = Modifier.size(18.dp))
        }
    }
}
