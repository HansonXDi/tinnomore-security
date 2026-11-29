package com.tinnomore.sprint3

import android.app.*
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.google.gson.JsonObject
import com.tinnomore.MainActivity
import com.tinnomore.R
import com.tinnomore.data.db.entity.User
import com.tinnomore.data.db.entity.UserRole
import com.tinnomore.data.remote.*
import com.tinnomore.ui.components.AppTopBar
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import androidx.lifecycle.repeatOnLifecycle
import java.time.LocalDate
import java.time.ZoneOffset
import java.text.Normalizer

data class ConnectionRow(val id:String,val patient:String,val specialist:String,val requester:String,val state:String) {
    companion object {
        /** 0.5.10: devuelve null si falta un dato clave, para no romper la lista completa. */
        fun from(o:JsonObject):ConnectionRow? {
            val id=o.text("asignacion_id") ?: return null
            val patient=o.text("paciente_id") ?: return null
            val specialist=o.text("especialista_id") ?: return null
            return ConnectionRow(id,patient,specialist,o.text("solicitado_por").orEmpty(),o.text("estado") ?: "ended")
        }
    }
    val label get()=when(state){"pending"->"Pendiente";"accepted"->"Aceptada";"rejected"->"Rechazada";else->"Finalizada"}
}
fun directoryMatches(user:User,query:String):Boolean {
    fun normal(text:String)=Normalizer.normalize(text,Normalizer.Form.NFD).replace(Regex("\\p{M}"),"").lowercase().replace(".","").trim()
    val q=normal(query)
    return listOf(user.name,user.rut,user.email).any{normal(it).contains(q)}
}
object ConnectionNotifications {
    private val lock=Mutex()
    suspend fun sync(api:ApiRuntime,session:ApiSession,confirmedRows:List<JsonObject>?=null) = lock.withLock {
        val rows=(confirmedRows ?: api.client.pages("api/v1/asignaciones",session.token)).mapNotNull(ConnectionRow::from)
        require(api.active().localId==session.localId)
        val context=api.context
        val prefs=context.getSharedPreferences("connection_notifications_${session.remoteId}",Context.MODE_PRIVATE)
        val nm=NotificationManagerCompat.from(context)
        nm.createNotificationChannel(NotificationChannel("connections","Solicitudes de vinculación",NotificationManager.IMPORTANCE_DEFAULT))
        rows.forEach {row->
            val old=prefs.getString("observed_${row.id}",null)
            val needsNotice=(row.state=="pending" && old!="pending" && row.requester!=session.remoteId) || (old=="pending" && row.state in listOf("accepted","rejected"))
            if(needsNotice)prefs.edit().putBoolean("pending_${row.id}_${row.state}",true).apply()
            prefs.edit().putString("observed_${row.id}",row.state).apply()
            val key="pending_${row.id}_${row.state}"
            if(prefs.getBoolean(key,false) && nm.areNotificationsEnabled()) {
                val intent=Intent(context,MainActivity::class.java).putExtra("sprint_destination","connections").addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                val tap=PendingIntent.getActivity(context,row.id.hashCode(),intent,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                try{
                    nm.notify("connection_${session.remoteId}_${row.id}",9120,NotificationCompat.Builder(context,"connections").setSmallIcon(R.drawable.ic_notification)
                        .setContentTitle(if(row.state=="pending")"Nueva solicitud de vinculación" else "Solicitud ${row.label.lowercase()}")
                        .setContentText("Abre TinNoMore para revisar tus vinculaciones.").setContentIntent(tap).setAutoCancel(true).setOnlyAlertOnce(true).setVisibility(NotificationCompat.VISIBILITY_PRIVATE).build())
                    prefs.edit().remove(key).apply()
                }catch(_:SecurityException){}
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConnectionsScreen(user:User,onBack:()->Unit) {
    val context=LocalContext.current
    val api=remember{ApiRuntime.initialize(context)}
    val scope=rememberCoroutineScope()
    var directory by remember(user.id){mutableStateOf<List<User>>(emptyList())}
    var requests by remember(user.id){mutableStateOf<List<ConnectionRow>>(emptyList())}
    var names by remember(user.id){mutableStateOf<Map<String,String>>(emptyMap())}
    var query by remember{mutableStateOf("")}
    var message by remember{mutableStateOf<String?>(null)}
    var loading by remember{mutableStateOf(true)}
    var busy by remember{mutableStateOf(false)}
    var selected by remember{mutableStateOf<User?>(null)}
    var ending by remember{mutableStateOf<ConnectionRow?>(null)}
    val lifecycleOwner=androidx.compose.ui.platform.LocalLifecycleOwner.current
    val refreshLock=remember{Mutex()}
    var ownRemote by remember(user.id){mutableStateOf("")}
    var remoteIds by remember{mutableStateOf<Map<Long,String>>(emptyMap())}
    suspend fun refresh()=refreshLock.withLock {
        val session=api.active();require(session.localId==user.id){"Tu sesión cambió."}
        val specialists=api.client.pages("api/v1/especialistas",session.token).filter{it.text("userid")!=null}
        val mapped=specialists.map{api.cacheUser(it,UserRole.SPECIALIST)}
        val rows=api.client.pages("api/v1/asignaciones",session.token).mapNotNull(ConnectionRow::from)
        val display=specialists.mapNotNull{o->o.text("nombre")?.let{o.text("userid")!! to it}}.toMap().toMutableMap()
        if(user.role==UserRole.SPECIALIST) for(row in rows) {
            // 0.5.10: si un participante ya no existe (404/403), se muestra la solicitud sin nombre en vez de fallar todo.
            val people=try{api.client.request("GET","api/v1/asignaciones/${row.id}/participantes",token=session.token).asJsonArray}
                catch(e:ApiException){if(e.status==404||e.status==403) continue else throw e}
            people.forEach{val person=it.asJsonObject;val id=person.text("userid");val name=person.text("nombre");if(id!=null&&name!=null)display[id]=name}
        }
        require(api.active().localId==user.id)
        directory=mapped;requests=rows;names=display;ownRemote=session.remoteId
        remoteIds=mapped.associate{it.id to api.remote(it.id)}
        ConnectionNotifications.sync(api,session)
    }
    fun reload(){scope.launch{loading=true;try{refresh();message=null}catch(e:CancellationException){throw e}catch(e:Exception){message=apiMessage(e)}finally{loading=false}}}
    LaunchedEffect(user.id,lifecycleOwner){
        lifecycleOwner.lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED){
            while(true){
                if(!busy)try{refresh()}catch(e:CancellationException){throw e}catch(e:Exception){message=apiMessage(e)}finally{loading=false}
                delay(30_000)
            }
        }
    }
    fun action(row:ConnectionRow,verb:String){busy=true;scope.launch{try{
        val session=api.active();require(session.localId==user.id)
        api.client.request("POST","api/v1/asignaciones/${row.id}/$verb",token=session.token)
        api.refreshDirectory(session,user.role);refresh()
        ApiSyncWorker.enqueue(context)
        message=when(verb){"accept"->if(user.role==UserRole.SPECIALIST) "Vinculación aceptada. Puedes consultar las métricas del paciente." else "Vinculación aceptada. El especialista puede consultar tus métricas.";"reject"->"Solicitud rechazada. No se otorgó acceso.";else->"Vínculo finalizado."}
    }catch(e:CancellationException){throw e}catch(e:Exception){message=apiMessage(e)}finally{busy=false}}}
    CompositionLocalProvider(LocalScreenHelp provides (if(user.role==UserRole.SPECIALIST) "specialist_notices" else "connections")) {
    Scaffold(topBar={AppTopBar(title={Text("Vinculación")},navigationIcon={IconButton(onClick=onBack){Icon(Icons.AutoMirrored.Filled.ArrowBack,"Volver")}})}){padding->
        LazyColumn(Modifier.fillMaxSize().padding(padding),contentPadding=PaddingValues(20.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
            if(user.role==UserRole.PATIENT) item {
                OutlinedTextField(query,{query=it},label={Text("Buscar especialista por RUT, nombre o correo")},modifier=Modifier.fillMaxWidth(),singleLine=true)
            }
            item {Text("Las métricas se comparten únicamente con vínculos aceptados y vigentes.")}
            item {OutlinedButton(onClick=::reload,enabled=!loading&&!busy){Text("Actualizar solicitudes")}}
            if(loading)item{LinearProgressIndicator(Modifier.fillMaxWidth())}
            message?.let{item{Text(it)}}
            if(user.role==UserRole.PATIENT){
                item{Text("Especialistas",style=MaterialTheme.typography.titleLarge)}
                val filtered=directory.filter{directoryMatches(it,query)}
                if(!loading&&filtered.isEmpty())item{Text("No se encontraron especialistas.")}
                items(filtered,key={"specialist_${it.id}"}){person->Card(onClick={selected=person},modifier=Modifier.fillMaxWidth()){Row(Modifier.padding(16.dp),horizontalArrangement=Arrangement.spacedBy(12.dp)){
                    UserAvatar(person)
                    Column(Modifier.weight(1f)){Text(person.name,style=MaterialTheme.typography.titleMedium);Text("RUT: ${person.rut.ifBlank{"No disponible"}}");Text(person.email.ifBlank{"Correo no disponible"})}
                }}}
            }
            item{Text("Mis solicitudes y vínculos",style=MaterialTheme.typography.titleLarge)}
            if(!loading&&requests.isEmpty())item{Text("Aún no hay solicitudes.")}
            items(requests,key={"link_${it.id}"}){row->OutlinedCard(Modifier.fillMaxWidth()){Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                val other=if(user.role==UserRole.PATIENT)row.specialist else row.patient
                Text(names[other]?:"Solicitud de vinculación",style=MaterialTheme.typography.titleMedium)
                Text(row.label)
                if(row.state=="pending") {
                    if(row.requester!=ownRemote)Button(onClick={action(row,"accept")},enabled=!busy){Text("Aceptar")}
                    OutlinedButton(onClick={action(row,"reject")},enabled=!busy){Text(if(row.requester==ownRemote)"Cancelar solicitud" else "Rechazar")}
                }
                if(row.state=="accepted")OutlinedButton(onClick={ending=row},enabled=!busy){Text("Finalizar vinculación")}
            }}}

        }
    }
    ending?.let{row->AlertDialog(onDismissRequest={ending=null},title={Text("¿Finalizar vinculación?")},text={Text("El especialista dejará de tener acceso a las métricas de este paciente.")},confirmButton={TextButton(onClick={ending=null;action(row,"end")}){Text("Finalizar")}},dismissButton={TextButton(onClick={ending=null}){Text("Cancelar")}})}
    selected?.let{person->
        val exists=requests.any{it.specialist==remoteIds[person.id] && it.state in listOf("pending","accepted")}
        AlertDialog(onDismissRequest={if(!busy)selected=null},title={Text(person.name)},text={Column(verticalArrangement=Arrangement.spacedBy(12.dp)){
            UserAvatar(person);Text("RUT: ${person.rut}");Text(person.email);Text(if(exists)"Ya existe una solicitud o vínculo con este especialista." else "Al aceptar, este especialista podrá leer tus métricas.")
        }},confirmButton={TextButton(enabled=!busy&&!exists,onClick={busy=true;scope.launch{try{
            val session=api.active();require(session.localId==user.id)
            val result=api.client.request("POST","api/v1/asignaciones",json("paciente_id" to session.remoteId,"especialista_id" to api.remote(person.id),"fecha_inicio" to LocalDate.now(ZoneOffset.UTC)),session.token).asJsonObject
            result.text("asignacion_id")?.let{api.context.getSharedPreferences("connection_notifications_${session.remoteId}",Context.MODE_PRIVATE).edit().putString("observed_$it","pending").apply()}
            refresh();message="Solicitud enviada al especialista. Pendiente de aceptación.";selected=null
        }catch(e:CancellationException){throw e}catch(e:Exception){message=apiMessage(e);selected=null}finally{busy=false}}}){Text("Solicitar vinculación")}},dismissButton={TextButton(onClick={selected=null},enabled=!busy){Text("Cerrar")}})
    }
    }
}
