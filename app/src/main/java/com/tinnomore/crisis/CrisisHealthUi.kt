package com.tinnomore.crisis

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.awaitCancellation

@Composable
internal fun CrisisHealthOption(pid: Long,repository: CrisisRepository) {
    val context=LocalContext.current
    val lifecycle=LocalLifecycleOwner.current
    val health=remember(context) { CrisisHealthConnect(context) }
    var status by remember { mutableStateOf(CrisisHealthConnect.status(context)) }
    var granted by remember { mutableStateOf(emptySet<String>()) }
    var enabled by remember(pid) { mutableStateOf(repository.healthEnabled(pid)) }
    var pendingPatient by rememberSaveable { mutableStateOf<Long?>(null) }
    var message by remember(pid) { mutableStateOf<String?>(null) }
    val launcher=rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) { result ->
        if(pendingPatient==pid) {
            granted=result.intersect(CrisisHealthConnect.PERMISSIONS)
            enabled=granted.isNotEmpty()
            repository.enableHealth(pid,enabled)
            message=if(enabled) null else "No se concedió acceso. Puedes guardar crisis igualmente."
        }
        pendingPatient=null
    }
    LaunchedEffect(lifecycle,pid) {
        lifecycle.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            status=CrisisHealthConnect.status(context)
            granted=health.grantedPermissions()
            enabled=repository.healthEnabled(pid)
            awaitCancellation()
        }
    }
    Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
        HorizontalDivider()
        Text("Datos de tu reloj o dispositivo de salud",style=MaterialTheme.typography.titleMedium)
        Text("Con tu permiso, se añaden el pulso y la presión medidos en los últimos 5 minutos que tu dispositivo comparta con Health Connect. El teléfono no mide la presión.",style=MaterialTheme.typography.bodySmall)
        Text("Conecta solo tus propios datos. Se usarán en esta cuenta para tu registro de crisis y tu modelo personal.",style=MaterialTheme.typography.bodySmall)
        when(status) {
            HealthConnectClient.SDK_AVAILABLE -> {
                if(enabled && granted.isNotEmpty()) {
                    val types=buildList {
                        if(CrisisHealthConnect.PULSE_PERMISSION in granted) add("pulso")
                        if(CrisisHealthConnect.PRESSURE_PERMISSION in granted) add("presión")
                    }.joinToString(" y ")
                    Text("Acceso autorizado: $types. Solo se incluirán las lecturas disponibles.")
                } else Text("Conexión opcional desactivada.")
                OutlinedButton(onClick={
                    pendingPatient=pid
                    runCatching { launcher.launch(CrisisHealthConnect.PERMISSIONS) }.onFailure {
                        pendingPatient=null; message="No se pudo abrir Health Connect. Puedes intentar más tarde."
                    }
                }) { Text(if(enabled && granted.isNotEmpty()) "Revisar permisos" else "Conectar mis datos de salud") }
            }
            HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> {
                Text("Instala o actualiza Health Connect para conectar un dispositivo compatible.")
                OutlinedButton(onClick={
                    val intent=Intent(Intent.ACTION_VIEW,Uri.parse("https://play.google.com/store/apps/details?id=com.google.android.apps.healthdata"))
                    runCatching { context.startActivity(intent) }.onFailure { message="No se pudo abrir la tienda." }
                }) { Text("Abrir Health Connect en la tienda") }
            }
            else -> Text("Health Connect no está disponible en este teléfono. Puedes registrar crisis sin él.")
        }
        if(enabled) TextButton(onClick={
            repository.enableHealth(pid,false); enabled=false; message=null
        }) { Text("Dejar de incluir estos datos") }
        message?.let { Text(it,style=MaterialTheme.typography.bodySmall) }
    }
}
