package com.tinnomore.ui.screen.patient

import com.tinnomore.ui.components.AppTopBar


import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.tinnomore.data.SessionManager
import com.tinnomore.data.db.AppDatabase
import com.tinnomore.data.db.entity.User
import com.tinnomore.data.repository.AssignmentRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpecialistConnectionsScreen(patientId: Long, onBack: () -> Unit) {
    BackHandler(onBack=onBack)
    val context=LocalContext.current.applicationContext
    val db=remember(context) { AppDatabase.getDatabase(context) }
    val repo=remember(db) { AssignmentRepository(db.patientSpecialistAssignmentDao(),db.userDao(), com.tinnomore.data.remote.ApiRuntime.initialize(context)) }
    val session=remember(context) { SessionManager(context) }
    val scope=rememberCoroutineScope()
    val specialists by remember(patientId) {
        combine(session.savedUserId,repo.getSpecialistsForPatient(patientId)) { actor,list ->
            if(actor==patientId) list else emptyList()
        }
    }.collectAsState(initial=emptyList())
    var pending by remember { mutableStateOf<User?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    Scaffold(topBar={ AppTopBar(title={ Text("Ajustes de conexión") },navigationIcon={
        IconButton(onClick=onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack,"Volver") }
    }) }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding),contentPadding=PaddingValues(20.dp),
            verticalArrangement=Arrangement.spacedBy(16.dp)) {
            item { Text("Tus especialistas",style=MaterialTheme.typography.headlineSmall)
                Text("Solo los especialistas vinculados pueden consultar tus registros. El acceso es de solo lectura.") }
            message?.let { item { Text(it,modifier=Modifier.testTag("connection_result")) } }
            if(specialists.isEmpty()) item {
                OutlinedCard(Modifier.fillMaxWidth()) { Column(Modifier.padding(20.dp)) {
                    Text("No tienes especialistas vinculados",style=MaterialTheme.typography.titleMedium)
                    Text("Un administrador puede gestionar tus vínculos.")
                } }
            }
            items(specialists,key={ it.id }) { specialist ->
                OutlinedCard(Modifier.fillMaxWidth()) { Column(Modifier.padding(20.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    Text(specialist.name,style=MaterialTheme.typography.titleMedium)
                    Text(specialist.email)
                    OutlinedButton(onClick={ pending=specialist },enabled=!busy) { Text("Desvincular especialista") }
                } }
            }
        }
    }
    pending?.let { specialist ->
        AlertDialog(onDismissRequest={ if(!busy) pending=null },title={ Text("¿Desvincular especialista?") },
            text={ Text("${specialist.name} dejará de ver tus registros. Tu historial se conservará en tu cuenta.") },
            confirmButton={ TextButton(enabled=!busy,onClick={
                busy=true
                scope.launch {
                    try {
                        val actor=session.savedUserId.first()
                        require(actor==patientId) { "Tu sesión cambió. Vuelve a ingresar." }
                        repo.unlinkByPatient(patientId,specialist.id)
                        message="Especialista desvinculado"
                        pending=null
                    } catch(e: CancellationException) { throw e }
                    catch(e: Exception) { message=e.message?:"No se pudo desvincular. Intenta nuevamente."; pending=null }
                    finally { busy=false }
                }
            }) { Text("Confirmar acción") } },
            dismissButton={ TextButton(enabled=!busy,onClick={ pending=null }) { Text("Cancelar") } })
    }
}
