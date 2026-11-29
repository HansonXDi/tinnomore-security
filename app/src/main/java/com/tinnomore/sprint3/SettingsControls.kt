package com.tinnomore.sprint3

import android.app.TimePickerDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.Notifications
import com.tinnomore.ui.screen.patient.QuickAccessChip
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.core.app.NotificationManagerCompat

@Composable
fun SprintSettings(userId: Long, onLibrary: () -> Unit, patient: Boolean = true) {
    val context = LocalContext.current
    val prefs = rememberSprintPreferences()
    val appearance = appearancePreference()
    var showAppearance by remember { mutableStateOf(false) }
    OutlinedButton(onClick={ showAppearance=true },modifier=Modifier.fillMaxWidth()) { Text("Apariencia: ${appearance.label}") }
    OutlinedButton(onClick=onLibrary,modifier=Modifier.fillMaxWidth()) { Text("Biblioteca") }
    if(showAppearance) AlertDialog(onDismissRequest={showAppearance=false},title={Text("Apariencia")},text={ Column {
        Appearance.entries.forEach { mode -> TextButton(onClick={prefs.appearance(mode);showAppearance=false},modifier=Modifier.fillMaxWidth()) { Text((if(mode==appearance) "✓ " else "")+mode.label) } }
    } },confirmButton={ TextButton(onClick={showAppearance=false}) {Text("Cerrar")} })
}

@Composable
fun TherapyRemindersSection(userId: Long) {
    val context=LocalContext.current
    var expanded by androidx.compose.runtime.saveable.rememberSaveable(userId) { mutableStateOf(false) }
    var revision by remember { mutableIntStateOf(0) }
    val owner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event -> if(event == Lifecycle.Event.ON_RESUME) { revision++; TherapyReminders.schedule(context,userId) } }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    val enabled = remember(revision) { TherapyReminders.enabled(context,userId) }
    val exact = remember(revision) { TherapyReminders.exactAvailable(context) }
    val notifications = remember(revision) { NotificationManagerCompat.from(context).areNotificationsEnabled() }
    // Android 13+: al activar, se pide el permiso de notificaciones en el momento (sin enviar a Ajustes).
    val askNotifications = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { revision++ }
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(8.dp)) {
        QuickAccessChip(Modifier.fillMaxWidth(),Icons.Default.Notifications,"Recordatorios diarios",expanded) { expanded = !expanded }
        if(expanded) { OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
        Row {
            Text("Recordatorios",Modifier.weight(1f))
            Switch(enabled,onCheckedChange={ value -> TherapyReminders.configure(context,userId,value,TherapyReminders.hour(context,userId),TherapyReminders.minute(context,userId)); revision++
                if(value && Build.VERSION.SDK_INT>=33 && !NotificationManagerCompat.from(context).areNotificationsEnabled()) askNotifications.launch(android.Manifest.permission.POST_NOTIFICATIONS) })
        }
        OutlinedButton(onClick={ TimePickerDialog(context,{ _,h,m -> TherapyReminders.configure(context,userId,enabled,h,m); revision++ },TherapyReminders.hour(context,userId),TherapyReminders.minute(context,userId),true).show() }) {
            Text("Hora: %02d:%02d".format(TherapyReminders.hour(context,userId),TherapyReminders.minute(context,userId)))
        }
        if(enabled && !exact && Build.VERSION.SDK_INT >=31) {
            Text("El aviso puede llegar con unos minutos de diferencia. Para la hora exacta, permite «Alarmas y recordatorios».")
            TextButton(onClick={ context.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,Uri.parse("package:${context.packageName}"))) }) { Text("Permitir hora exacta") }
        }
        if(enabled && !notifications) {
            Text("Los avisos están bloqueados en los ajustes de Android.")
            TextButton(onClick={ context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,context.packageName)) }) { Text("Permitir notificaciones") }
        }
        Text(if(enabled && notifications) "Programado. Si ya terminaste una terapia hoy, se omite el aviso." else if(enabled) "Configuración guardada; permite las notificaciones para recibir el aviso." else "Desactivados.",style=MaterialTheme.typography.bodySmall)
        // 0.5.10: prueba inmediata, útil para revisar el teléfono (y para la demo).
        if(enabled) TextButton(onClick={
            if(Build.VERSION.SDK_INT>=33 && !NotificationManagerCompat.from(context).areNotificationsEnabled()) askNotifications.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            else if(!TherapyReminders.sendTest(context)) android.widget.Toast.makeText(context,"Android tiene bloqueadas las notificaciones de TinNoMore.",android.widget.Toast.LENGTH_LONG).show()
        }) { Text("Enviar aviso de prueba") }
        // 0.5.8: copia opcional en Google Calendar (u otra app de calendario). No usa la API de TinNoMore.
        TextButton(onClick={
            val hour=TherapyReminders.hour(context,userId); val minute=TherapyReminders.minute(context,userId)
            val start=ReminderTime.next(hour,minute,java.time.ZonedDateTime.now()).toInstant().toEpochMilli()
            val event=Intent(Intent.ACTION_INSERT).setData(android.provider.CalendarContract.Events.CONTENT_URI)
                .putExtra(android.provider.CalendarContract.Events.TITLE,"Terapia TinNoMore")
                .putExtra(android.provider.CalendarContract.Events.DESCRIPTION,"Abre TinNoMore y escucha tu música con filtro personalizado.")
                .putExtra(android.provider.CalendarContract.Events.RRULE,"FREQ=DAILY")
                .putExtra(android.provider.CalendarContract.EXTRA_EVENT_BEGIN_TIME,start)
                .putExtra(android.provider.CalendarContract.EXTRA_EVENT_END_TIME,start+20*60_000L)
            try { context.startActivity(event) }
            catch(e: android.content.ActivityNotFoundException) {
                android.widget.Toast.makeText(context,"No hay una app de calendario instalada.",android.widget.Toast.LENGTH_LONG).show()
            }
        }) { Icon(Icons.Default.Event,contentDescription=null); Spacer(Modifier.width(8.dp)); Text("Agregar a Google Calendar") }
        }
        } }
    }
}
