package com.tinnomore.data.remote

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp

/** A single top-bar action; the detailed server message stays available on tap. */
@Composable
fun ApiSyncButton() {
    val api=ApiRuntime.instance ?: return
    val status by api.status.collectAsState()
    val busy by api.busy.collectAsState()
    ApiSyncControl(status,busy) { ApiSyncWorker.enqueue(api.context) }
}

@Composable
internal fun ApiSyncControl(status: String,busy: Boolean,onRefresh: () -> Unit) {
    var showStatus by remember { mutableStateOf(false) }
    var requested by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    LaunchedEffect(status,busy) { if(busy) requested=false }
    fun refresh() {
        if(busy) return
        error=false
        runCatching(onRefresh).onSuccess { requested=true }.onFailure { error=true; requested=false }
    }
    val tint=LocalContentColor.current
    FilledTonalIconButton(onClick={ refresh(); showStatus=true },
        colors=IconButtonDefaults.filledTonalIconButtonColors(containerColor=tint.copy(alpha=0.13f),contentColor=tint),
        modifier=Modifier.size(48.dp).testTag("server_sync_button").semantics {
            contentDescription="Actualizar datos del servidor"
            stateDescription=if(busy) "Actualizando" else status
        }) {
        if(busy) CircularProgressIndicator(Modifier.size(24.dp),color=tint,strokeWidth=2.dp)
        else Icon(Icons.Default.Sync,null,modifier=Modifier.size(26.dp))
    }
    if(showStatus) AlertDialog(onDismissRequest={ showStatus=false },
        title={ Text("Actualización del servidor") },
        text={ Column(verticalArrangement=Arrangement.spacedBy(12.dp)) {
            Text(status,modifier=Modifier.testTag("server_sync_status").semantics { liveRegion=LiveRegionMode.Polite })
            if(requested) Text("Actualización solicitada. Esperará conexión y el término de las tareas pendientes.")
            if(error) Text("No se pudo solicitar la actualización. Intenta nuevamente.",color=MaterialTheme.colorScheme.error)
        } },
        confirmButton={ TextButton(onClick={ showStatus=false }) { Text("Cerrar") } },
        dismissButton={ TextButton(enabled=!busy && !requested,onClick={ refresh() }) { Text("Actualizar ahora") } })
}
