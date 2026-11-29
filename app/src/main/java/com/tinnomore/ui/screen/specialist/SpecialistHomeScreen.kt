package com.tinnomore.ui.screen.specialist

import com.tinnomore.ui.components.AppTopBar


import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tinnomore.data.db.entity.User
import com.tinnomore.viewmodel.SpecialistViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpecialistHomeScreen(
    specialist: User?,
    onLogout: () -> Unit,
    vm: SpecialistViewModel = viewModel(),
    onPhoto: () -> Unit = {}, onConnections: () -> Unit = {}, onSettings: () -> Unit = {}, onEdit: () -> Unit = {}
) {
    val filtered     by vm.filtered.collectAsState()
    val searchQuery  by vm.searchQuery.collectAsState()
    val selected     by vm.selected.collectAsState()
    val staleDataPatientIds by vm.staleDataPatientIds.collectAsState()

    // HU-05-1: cargar únicamente los pacientes asignados al especialista con sesión iniciada
    LaunchedEffect(specialist?.id) {
        specialist?.id?.let { vm.loadPatients(it) }
    }

    // HU-05-2: si hay paciente seleccionado, mostrar detalle
    if (selected != null) {
        PatientDetailScreen(
            data    = selected!!,
            onBack  = { vm.clearSelected() },
            vm      = vm
        )
        return
    }

    Scaffold(
        topBar = {
            AppTopBar(
                title = { Text("Panel Especialista") },
                actions = {
                    IconButton(onClick = onLogout) {
                        Icon(Icons.Default.Logout, "Cerrar sesión", tint = Color.White)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor    = MaterialTheme.colorScheme.primary,
                    titleContentColor = Color.White
                )
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            // HU-05-5: búsqueda por nombre o RUT
            OutlinedTextField(
                value         = searchQuery,
                onValueChange = { vm.setSearchQuery(it) },
                label         = { Text("Buscar paciente por nombre, RUT o correo") },
                leadingIcon   = { Icon(Icons.Default.Search, null) },
                trailingIcon  = {
                    if (searchQuery.isNotBlank()) {
                        IconButton(onClick = { vm.setSearchQuery("") }) {
                            Icon(Icons.Default.Clear, "Limpiar")
                        }
                    }
                },
                modifier  = Modifier.fillMaxWidth(),
                singleLine = true
            )

            LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                item {
                    specialist?.let { person ->
                        Card(onClick=onEdit,modifier=Modifier.fillMaxWidth().padding(top=10.dp)) {
                            Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                                Row(horizontalArrangement=Arrangement.spacedBy(12.dp),verticalAlignment=Alignment.CenterVertically) {
                                    com.tinnomore.sprint3.UserAvatar(person,Modifier.size(56.dp).clickable(onClickLabel="Cambiar foto",onClick=onPhoto))
                                    Column(Modifier.weight(1f)) {Text(person.name,style=MaterialTheme.typography.titleMedium);Text("Toca tu perfil para editar tus datos")}
                                }
                                FilledTonalButton(onClick=onPhoto) {Text("Cambiar foto")}
                            }
                        }
                    }
                }
                item { OutlinedButton(onClick=onConnections,modifier=Modifier.fillMaxWidth()) {Text("Solicitudes de vinculación")} }
                item { TextButton(onClick=onSettings) {Text("Ajustes")} }
                item {
                    OutlinedButton(onClick={vm.sortAlphabetically()},modifier=Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.SortByAlpha,null,modifier=Modifier.size(18.dp));Spacer(Modifier.width(6.dp));Text("Ordenar alfabéticamente")
                    }
                    Text("${filtered.size} paciente(s) asignado(s)",style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if(filtered.isEmpty()) item {
                    Text(if(searchQuery.isNotBlank()) "No se encontró ningún paciente con ese criterio." else "No tienes pacientes asignados.",modifier=Modifier.padding(vertical=16.dp))
                }
                items(filtered,key={it.id}) { patient ->
                    PatientListCard(patient=patient,hasStaleData=patient.id in staleDataPatientIds,onClick={vm.selectPatient(patient)})
                }
            }
        }
    }
}

@Composable
fun PatientListCard(patient: User, hasStaleData: Boolean = false, onClick: () -> Unit) {
    Card(
        onClick   = onClick,
        modifier  = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        elevation = CardDefaults.cardElevation(2.dp)
    ) {
        Row(
            modifier          = Modifier.fillMaxWidth().padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            com.tinnomore.sprint3.UserAvatar(patient)
            Spacer(Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(patient.name, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                    if (hasStaleData) {
                        Spacer(Modifier.width(6.dp))
                        Icon(
                            Icons.Default.WarningAmber,
                            contentDescription = "Sin actualizar hace más de 7 días",
                            tint = Color(0xFFB86E2C),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                if(patient.rut.isNotBlank()) Text("RUT: ${patient.rut}", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(patient.email, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            Icon(Icons.Default.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
