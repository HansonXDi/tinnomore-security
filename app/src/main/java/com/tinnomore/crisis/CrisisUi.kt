package com.tinnomore.crisis

import com.tinnomore.ui.components.AppTopBar


import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.material3.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import com.tinnomore.data.db.AppDatabase
import com.tinnomore.data.db.entity.CrisisRecord
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.tinnomore.ui.screen.patient.CrisisScreen
import com.tinnomore.util.NotchProcessor
import com.tinnomore.ui.components.DiscreteRatingSlider
import com.tinnomore.data.remote.ApiRuntime
import kotlinx.coroutines.*
import org.json.JSONObject

/** Mounted only in the authenticated patient's opening flow, never on login/specialist screens. */
@Composable
fun CrisisOpeningObserver(patientId: Long,showPrompt: Boolean = true) {
    if(patientId<=0) return
    val context=LocalContext.current.applicationContext
    val repository=remember(context) { CrisisRepository(context) }
    val review=remember(context) { CrisisReview(context) }
    val reviewRevision by CrisisReview.changes.collectAsState()
    val presenting=remember(patientId,reviewRevision) { review.active(patientId) }
    val owner=LocalLifecycleOwner.current
    val scope=rememberCoroutineScope()
    var alert by remember(patientId) { mutableStateOf<CrisisEvent?>(null) }
    var saving by remember(patientId) { mutableStateOf(false) }
    var error by remember(patientId) { mutableStateOf<String?>(null) }
    var feedbackEventId by rememberSaveable(patientId) { mutableStateOf<String?>(null) }
    val immediate=remember(repository) { CrisisImmediateSend(context,repository) }
    LaunchedEffect(patientId,owner,presenting) {
        CrisisSyncWorker.recover(context,patientId)
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            runCatching { CrisisNotifications(context).flush(patientId) }
            try {
                if(review.active(patientId)) review.captureArmed(patientId,repository)
                else repository.capture(patientId,manual=false)
                alert=repository.activeAlert(patientId)
            } catch(e: CancellationException) { throw e }
            catch(_: Exception) { repository.status(patientId,"No se pudo capturar la observación local") }
            awaitCancellation()
        }
    }
    if(showPrompt && presenting && alert==null) {
        Text("Presentación HU-02 activa · cuenta de pruebas",Modifier.padding(horizontal=16.dp,vertical=4.dp),
            style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.primary)
    }
    if(showPrompt) alert?.let { event ->
        fun respond(label: Int?) {
            if(saving) return
            saving=true
            scope.launch {
                try {
                    if(label==null) repository.dao.dismiss(patientId,event.eventId)
                    else {
                        repository.answer(patientId,event.eventId,label)
                        feedbackEventId=event.eventId
                    }
                    alert=null
                    error=null
                } catch(e: CancellationException) { throw e }
                catch(_: Exception) { error="No se pudo guardar. Intenta de nuevo." }
                finally { saving=false }
            }
        }
        CrisisQuestion(saving,error,demonstration=review.isExample(patientId,event.eventId),respond=::respond)
    }
    feedbackEventId?.let { id ->
        CrisisSaveReceipt(patientId,id,repository,onDismiss={ feedbackEventId=null },feedbackOnly=true,
            send={ immediate.attempt(patientId,id) })
    }
}

/** Shared by the real opening flow and the isolated UI scenario test. */
@Composable
internal fun CrisisQuestion(saving: Boolean,error: String?,demonstration: Boolean=false,respond: (Int?) -> Unit) {
    OutlinedCard(Modifier.fillMaxWidth().padding(horizontal=12.dp,vertical=4.dp).testTag("crisis_question")) {
        Column(Modifier.padding(horizontal=16.dp,vertical=8.dp)) {
            Column(Modifier.heightIn(max=128.dp).verticalScroll(rememberScrollState())) {
                if(demonstration) Text("Demostración · métricas simuladas · API real",style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.primary)
                Text("¿Estás experimentando una crisis?",style=MaterialTheme.typography.titleMedium)
                Text(error?:"Tu respuesta Sí o No se enviará para reentrenar tu modelo personal y ajustar las próximas alertas. Te avisaremos cuando se actualice.",style=MaterialTheme.typography.bodyMedium)
            }
            Row(horizontalArrangement=Arrangement.End,modifier=Modifier.fillMaxWidth()) {
                TextButton(enabled=!saving,onClick={ respond(1) }) { Text("Sí") }
                TextButton(enabled=!saving,onClick={ respond(0) }) { Text("No") }
                TextButton(enabled=!saving,onClick={ respond(null) }) { Text("Ahora no") }
            }
        }
    }
}


@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CrisisQuickScreen(patientId: Long, onBack: () -> Unit, onNavigateToTherapy: (NotchProcessor.NoiseType?) -> Unit) {
    val context=LocalContext.current.applicationContext
    val repository=remember(context) { CrisisRepository(context) }
    var presenting by rememberSaveable(patientId) { mutableStateOf(false) }
    if(presenting) CrisisReviewScreen(patientId,repository,onBack={ presenting=false },onHome=onBack)
    else CrisisQuickContent(patientId,onBack,onNavigateToTherapy,repository,onReview={ presenting=true })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CrisisQuickContent(patientId: Long,onBack: () -> Unit,
    onNavigateToTherapy: (NotchProcessor.NoiseType?) -> Unit,repository: CrisisRepository,onReview: () -> Unit = {},
    sendNow: (suspend (Long,String) -> Unit)? = null) {
    val context=LocalContext.current.applicationContext
    val scope=rememberCoroutineScope()
    var tab by rememberSaveable(patientId) { mutableStateOf(0) }
    var historyLimit by rememberSaveable(patientId) { mutableStateOf(20) }
    val history by remember(patientId,historyLimit) { repository.dao.crisisHistory(patientId,historyLimit+1) }.collectAsState(initial=emptyList())
    val acoustic by remember(patientId) { AppDatabase.getDatabase(context).crisisRecordDao().getCrisisRecordsForPatient(patientId) }.collectAsState(initial=emptyList())
    var intensity by rememberSaveable(patientId) { mutableStateOf(5) }
    var showDetails by rememberSaveable(patientId) { mutableStateOf(false) }
    var showScale by rememberSaveable(patientId) { mutableStateOf(false) }
    var stress by rememberSaveable(patientId) { mutableStateOf("") }
    val entered=remember(stress) {
        runCatching { CrisisEnteredMetrics.fromStress(stress) }
    }
    var duration by rememberSaveable(patientId) { mutableStateOf("") }
    var sleep by rememberSaveable(patientId) { mutableStateOf<String?>(null) }
    val durationValid=duration.isBlank() || duration.toIntOrNull()?.let { it in 1..10080 }==true
    var saving by remember(patientId) { mutableStateOf(false) }
    var savedEventId by rememberSaveable(patientId) { mutableStateOf<String?>(null) }
    val immediate=remember(repository) { CrisisImmediateSend(context,repository) }
    var message by remember(patientId) { mutableStateOf<String?>(null) }
    var sensors by remember(patientId) { mutableStateOf(repository.sensorsEnabled(patientId)) }
    var options by rememberSaveable(patientId) { mutableStateOf(false) }
    var legacy by rememberSaveable(patientId) { mutableStateOf(false) }
    val permissions=rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        sensors=grants.values.any { it }
        repository.enableSensors(patientId,sensors)
    }
    if(legacy) {
        androidx.activity.compose.BackHandler { legacy=false; tab=1 }
        CrisisScreen(patientId,onBack={ legacy=false; tab=1 },onNavigateToTherapy=onNavigateToTherapy)
        return
    }
    Scaffold(topBar={ AppTopBar(title={ Text("Crisis") },navigationIcon={
        IconButton(onClick=onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack,contentDescription="Volver") }
    }) }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding).testTag("crisis_content"),
            contentPadding=PaddingValues(20.dp),verticalArrangement=Arrangement.spacedBy(16.dp)) {
            item(key="sprint_review") {
                TextButton(onClick=onReview,modifier=Modifier.fillMaxWidth()) { Text("Presentar HU-02 · cuenta de pruebas") }
            }
            item(key="noise_action") {
                Card(colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.primaryContainer),modifier=Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(20.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                            Icon(Icons.Default.GraphicEq,null,modifier=Modifier.size(32.dp))
                            Text("Conoce el ruido a tu alrededor",style=MaterialTheme.typography.titleLarge)
                        }
                        Text("Analiza el ambiente durante 10 segundos con el micrófono de tu teléfono.",style=MaterialTheme.typography.bodyMedium)
                        Button(onClick={ legacy=true },enabled=!saving,modifier=Modifier.fillMaxWidth().heightIn(min=56.dp).testTag("analyze_noise")) {
                            Icon(Icons.Default.GraphicEq,null)
                            Spacer(Modifier.width(8.dp))
                            Text("Analizar ruido ambiental",fontWeight=FontWeight.SemiBold)
                        }
                    }
                }
            }
            item(key="tabs") {
                TabRow(selectedTabIndex=tab) {
                    Tab(selected=tab==0,onClick={ tab=0 },text={ Text("Registrar") },modifier=Modifier.testTag("register_tab"))
                    Tab(selected=tab==1,onClick={ tab=1 },text={ Text("Historial") },modifier=Modifier.testTag("history_tab"))
                }
            }
            if(tab==0) {
                item(key="form") {
                    OutlinedCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(20.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                            Text("Registrar una crisis",style=MaterialTheme.typography.titleLarge)
                            DiscreteRatingSlider(value=intensity,onValueChange={ intensity=it },label="Intensidad de la crisis",enabled=!saving,minValue=1)
                            TextButton(onClick={ showScale=!showScale },modifier=Modifier.testTag("crisis_scale_help")) {
                                Text(if(showScale) "Ocultar guía de intensidad" else "¿Qué significa la escala? ▾")
                            }
                            if(showScale) Text("1 · Muy leve: puedes seguir con tus actividades.\n5 · Moderada: dificulta concentrarte.\n10 · Máxima que puedas imaginar: interfiere mucho con tus actividades o descanso.\nValora tu molestia, no los decibeles.",style=MaterialTheme.typography.bodyMedium)
                            TextButton(onClick={ showDetails=!showDetails },modifier=Modifier.testTag("crisis_optional_details")) {
                                Text(if(showDetails) "Ocultar detalles opcionales" else "Añadir duración, sueño y estrés ▾")
                            }
                            if(showDetails) {
                                OutlinedTextField(value=duration,onValueChange={ duration=it },enabled=!saving,
                                    label={ Text("Duración en minutos (opcional)") },singleLine=true,
                                    keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number),
                                    isError=!durationValid,modifier=Modifier.fillMaxWidth().testTag("crisis_duration"),
                                    supportingText={ if(!durationValid) Text("Ingresa entre 1 y 10080 minutos") })
                                Text("Impacto en el sueño (opcional)")
                                listOf("Ninguno","Leve","Moderado","Alto").chunked(2).forEach { labels ->
                                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                                        labels.forEach { label -> FilterChip(selected=sleep==label,
                                            onClick={ sleep=if(sleep==label) null else label },label={ Text(label) },enabled=!saving) }
                                    }
                                }
                                OutlinedTextField(value=stress,onValueChange={ stress=it },enabled=!saving,
                                    label={ Text("Estrés de 0 a 10 (opcional)") },singleLine=true,
                                    keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number),
                                    isError=entered.isFailure,modifier=Modifier.fillMaxWidth().testTag("crisis_stress"),
                                    supportingText={ Text("0 · Sin estrés    10 · Máximo estrés") })
                            }
                            entered.exceptionOrNull()?.message?.let { Text(it,color=MaterialTheme.colorScheme.error) }
                            Text("Puedes guardar tu registro sin conexión. La fecha y la hora se agregan automáticamente.",style=MaterialTheme.typography.bodyMedium)
                            Text("Al guardar confirmas que fue una crisis. Este registro y sus datos se usarán para reentrenar tu modelo personal, igual que tus respuestas Sí o No a las alertas.",style=MaterialTheme.typography.bodyMedium)
                            Text("Las mediciones disponibles se añaden automáticamente si las autorizas en Opciones de captura y avisos. No necesitas ingresarlas.",style=MaterialTheme.typography.bodyMedium)
                            Button(enabled=!saving && patientId>0 && durationValid && entered.isSuccess,onClick={
                                saving=true
                                scope.launch {
                                    try {
                                        val row=requireNotNull(repository.capture(patientId,true,intensity,duration.toIntOrNull(),sleep,entered.getOrThrow()))
                                        savedEventId=row.eventId; tab=1; message=null; duration=""; sleep=null
                                        stress=""
                                    }
                                    catch(e: CancellationException) { throw e }
                                    catch(_: Exception) { message="No se pudo guardar el registro. Intenta de nuevo." }
                                    finally { saving=false }
                                }
                            },modifier=Modifier.fillMaxWidth().heightIn(min=52.dp).testTag("save_crisis")) {
                                Text(if(saving) "Guardando…" else "Guardar crisis")
                            }
                            message?.let { Text(it,color=MaterialTheme.colorScheme.error) }
                        }
                    }
                }
                item(key="capture_options") {
                    TextButton(onClick={ options=!options }) { Text(if(options) "Ocultar opciones de captura" else "Opciones de captura y avisos") }
                    if(options) {
                        Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
                            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                                Text("Usar sensores del teléfono",modifier=Modifier.weight(1f))
                                Switch(checked=sensors,onCheckedChange={ enabled ->
                                    if(enabled) permissions.launch(CrisisSensors.permissions(context))
                                    else { sensors=false; repository.enableSensors(patientId,false) }
                                })
                            }
                            Text("Si lo autorizas, al abrir la app se mide brevemente el ruido y se consulta la ubicación aproximada y el pulso, cuando estén disponibles. Esta captura no conserva audio.",style=MaterialTheme.typography.bodySmall)
                            CrisisHealthOption(patientId,repository)
                        }
                    }
                }
            } else {
                item(key="delivery") { CrisisDeliveryPanel(patientId,repository) }
                item(key="history_header") {
                    Text("Tus crisis registradas",style=MaterialTheme.typography.titleLarge)
                    Text("Cada registro queda guardado en este teléfono, incluso sin conexión.",style=MaterialTheme.typography.bodyMedium)
                }
                if(history.isEmpty()) item(key="empty") {
                    OutlinedCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(20.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                            Text("Aún no tienes crisis registradas",style=MaterialTheme.typography.titleMedium)
                            Text("Cuando guardes una crisis, aparecerá aquí con su fecha e intensidad.")
                            TextButton(onClick={ tab=0 }) { Text("Registrar una crisis") }
                        }
                    }
                }
                items(history.take(historyLimit),key={ "crisis_${it.eventId}" }) { row -> CrisisHistoryCard(row) }
                if(history.size>historyLimit) item(key="more") {
                    TextButton(onClick={ historyLimit+=20 },modifier=Modifier.fillMaxWidth()) { Text("Ver crisis anteriores") }
                }
                if(acoustic.isNotEmpty()) {
                    item(key="noise_header") { Text("Análisis de ruido guardados",style=MaterialTheme.typography.titleLarge) }
                    items(acoustic.take(historyLimit),key={ "noise_${it.id}" }) { row -> AcousticHistoryCard(row) }
                    if(acoustic.size>historyLimit) item(key="more_noise") {
                        TextButton(onClick={ historyLimit+=20 }) { Text("Ver análisis anteriores") }
                    }
                }
            }
            item(key="automatic_sync") {
                if(tab==0) CrisisDeliveryPanel(patientId,repository)
            }
            item(key="notification_permission") { CrisisNotificationOption(patientId) }
        }
    }
    savedEventId?.let { id ->
        CrisisSaveReceipt(patientId,id,repository,onDismiss={ savedEventId=null },
            send={ if(sendNow!=null) sendNow(patientId,id) else immediate.attempt(patientId,id) })
    }
}

@Composable
internal fun CrisisSaveReceipt(pid: Long,id: String,repository: CrisisRepository,onDismiss: () -> Unit,
    feedbackOnly: Boolean=false,send: suspend () -> Unit) {
    val row by remember(pid,id) { repository.dao.watchEvent(pid,id) }.collectAsState(initial=null)
    var waiting by rememberSaveable(pid,id) { mutableStateOf(true) }
    LaunchedEffect(pid,id) {
        if(waiting) try { send() }
        catch(e: CancellationException) { throw e }
        catch(_: Exception) { /* The capture is already durable; only delivery failed. */ }
        finally { waiting=false }
    }
    val sent=row?.synced==true
    val trained=row?.feedbackSynced==true
    val training=row?.feedbackId!=null
    val pending=waiting && !(sent && (!training || trained)) && row?.error==null
    AlertDialog(onDismissRequest=onDismiss,
        title={ Text(when {
            trained && feedbackOnly -> "Modelo personal actualizado"
            trained -> "Guardado y enviado"
            pending && sent && training -> "Actualizando tu modelo personal…"
            pending -> if(feedbackOnly) "Enviando respuesta…" else "Enviando crisis…"
            sent -> "Guardado y enviado"
            feedbackOnly -> "Respuesta guardada"
            else -> "Guardado local"
        }) },
        text={ Column(verticalArrangement=Arrangement.spacedBy(12.dp)) {
            if(pending) LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(when {
                trained -> if(feedbackOnly) "Tu respuesta se envió y se utilizó para reentrenar tu modelo personal." else "Tu crisis se guardó y envió. Modelo personal actualizado: se utilizó este registro y sus datos para reentrenarlo."
                pending && sent && training -> "El registro ya se envió. Estamos solicitando el reentrenamiento con tu respuesta y esperando la confirmación."
                sent && training -> "El registro ya se envió. La actualización de tu modelo sigue pendiente de confirmación y se reintentará. Te avisaremos cuando termine; no necesitas repetir la respuesta."
                sent -> "Tu crisis y las mediciones disponibles se guardaron y enviaron correctamente. Puedes ver el registro en tu historial."
                pending -> "Los datos ya están guardados en este teléfono. Estamos enviándolos para reentrenar tu modelo personal y esperando la confirmación."
                row?.error!=null -> "Tu crisis está guardada en este teléfono, pero el envío necesita revisión. Esperará sincronización. Revisa el estado de envío en el historial; no necesitas volver a registrarla."
                else -> "Los datos y tu respuesta están guardados en este teléfono. No pudimos confirmar el envío; esperará sincronización y el reentrenamiento quedará pendiente hasta entonces. No necesitas volver a registrarlos."
            })
        } },
        confirmButton={ TextButton(onClick=onDismiss) { Text(if(feedbackOnly) "Entendido" else "Ver mi registro") } })
}

@Composable
private fun CrisisNotificationOption(patientId: Long) {
    val context=LocalContext.current
    val owner=LocalLifecycleOwner.current
    val scope=rememberCoroutineScope()
    var enabled by remember { mutableStateOf(CrisisNotifications.enabled(context)) }
    val launcher=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        enabled=CrisisNotifications.enabled(context)
        if(enabled) scope.launch { runCatching { CrisisNotifications(context).flush(patientId) } }
    }
    LaunchedEffect(owner,patientId) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            enabled=CrisisNotifications.enabled(context)
            if(enabled) runCatching { CrisisNotifications(context).flush(patientId) }
            awaitCancellation()
        }
    }
    if(!enabled) Column {
        Text("Los avisos del sistema están desactivados. Los comprobantes seguirán disponibles en el historial.")
        TextButton(onClick={
            val prefs=context.getSharedPreferences("crisis_notice_receipts",android.content.Context.MODE_PRIVATE)
            if(Build.VERSION.SDK_INT>=33 && androidx.core.content.ContextCompat.checkSelfPermission(context,Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED && !prefs.getBoolean("permission_requested",false)) {
                prefs.edit().putBoolean("permission_requested",true).apply()
                launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,context.packageName))
        }) { Text("Activar avisos de sincronización y modelo") }
    }
}

private fun crisisDate(timestamp: Long)=Instant.ofEpochMilli(timestamp).atZone(ZoneId.systemDefault())
    .format(DateTimeFormatter.ofPattern("d MMM yyyy · HH:mm",Locale.forLanguageTag("es-CL")))

private fun receiptDate(timestamp: Long)=Instant.ofEpochMilli(timestamp).atZone(ZoneId.systemDefault())
    .format(DateTimeFormatter.ofPattern("d MMM yyyy · HH:mm:ss",Locale.forLanguageTag("es-CL")))

@Composable
private fun CrisisHistoryCard(row: CrisisEvent) {
    val reviewContext=LocalContext.current.applicationContext
    val isExample=remember(row.eventId) { CrisisReview(reviewContext).isExample(row.patientId,row.eventId) }
    var expanded by rememberSaveable(row.eventId) { mutableStateOf(false) }
    val payload=remember(row.payloadJson) { runCatching { JSONObject(row.payloadJson) }.getOrDefault(JSONObject()) }
    val intensity=if(payload.isNull("intensity")) null else payload.optInt("intensity")
    val metrics=payload.optJSONObject("metrics")?:JSONObject()
    val waiting=!row.synced || (row.feedbackId!=null && !row.feedbackSynced)
    val status=when { row.error!=null -> "Sincronización con error"; waiting -> "Guardado en tu teléfono"; else -> "Confirmado en el servidor" }
    val icon=when { row.error!=null -> Icons.Default.ErrorOutline; waiting -> Icons.Default.CloudUpload; else -> Icons.Default.CloudDone }
    OutlinedCard(Modifier.fillMaxWidth().testTag("crisis_${row.eventId}").clickable { expanded=!expanded }) {
        Column(Modifier.padding(18.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically) {
                Text(if(row.kind=="manual") "Crisis registrada" else "Crisis confirmada",style=MaterialTheme.typography.titleMedium,modifier=Modifier.weight(1f))
                intensity?.let { Surface(color=MaterialTheme.colorScheme.secondaryContainer,shape=MaterialTheme.shapes.small) {
                    Text("$it/10",Modifier.padding(horizontal=12.dp,vertical=6.dp),fontWeight=FontWeight.Bold)
                } }
            }
            if(isExample) Text("Ejemplo de presentación · datos simulados",style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.primary)
            Text(crisisDate(row.capturedAtMs),style=MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically) {
                Icon(icon,null,modifier=Modifier.size(18.dp),tint=MaterialTheme.colorScheme.primary)
                Text(status,style=MaterialTheme.typography.labelLarge)
            }
            Text(if(expanded) "Ocultar detalles" else "Ver detalles",style=MaterialTheme.typography.labelLarge,color=MaterialTheme.colorScheme.primary)
            if(expanded) {
                Text("Ruido relativo: ${CrisisMath.value(metrics,"noise_dbfs")?.let { "${it.toInt()} dBFS" }?:"No registrado"}")
                Text("Pulso: ${CrisisMath.value(metrics,"heart_rate_bpm")?.let { "${it.toInt()} lpm" }?:"No registrado"}")
                val sys=CrisisMath.value(metrics,"systolic_mmhg"); val dia=CrisisMath.value(metrics,"diastolic_mmhg")
                Text("Presión arterial: ${if(sys!=null && dia!=null) "${sys.toInt()}/${dia.toInt()} mmHg" else "No registrada"}")
                Text("Estrés percibido: ${CrisisMath.value(metrics,"stress_0_10")?.let { "${it.toInt()}/10" }?:"No registrado"}")
                Text("Ruido ingresado: ${CrisisMath.value(metrics,"ambient_noise_db_spl")?.let { "$it dB SPL" }?:"No registrado"}")
                Text("Duración: ${row.durationMinutes?.let { "$it min" }?:"No registrada"}")
                Text("Impacto en el sueño: ${row.sleepImpact?:"No registrado"}")
                HorizontalDivider()
                Text("Comprobante de envío",style=MaterialTheme.typography.titleMedium)
                ReceiptDetails(row)
                Text("dBFS indica el nivel relativo del micrófono; no es una medición calibrada de dB SPL.",style=MaterialTheme.typography.bodySmall)
                CrisisMath.value(metrics,"heart_rate_bpm")?.let { Text("Pulso: ${it.toInt()} lpm",style=MaterialTheme.typography.bodySmall) }
            }
            if(row.error!=null) Text("La sincronización necesita revisión. Tu registro no se ha perdido.",style=MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun CrisisDeliveryPanel(patientId: Long, repository: CrisisRepository) {
    val context=LocalContext.current.applicationContext
    val scope=rememberCoroutineScope()
    val state by remember(patientId) { repository.dao.watchState(patientId) }.collectAsState(initial=null)
    val summary by remember(patientId) { repository.dao.deliverySummary(patientId) }
        .collectAsState(initial=CrisisDeliverySummary(0,0,0))
    val receipt by remember(patientId) { repository.dao.latestReceipt(patientId) }.collectAsState(initial=null)
    var details by rememberSaveable(patientId) { mutableStateOf(false) }
    var scheduling by remember(patientId) { mutableStateOf(false) }
    val server=remember(context) { android.net.Uri.parse(ApiRuntime.initialize(context).client.baseUrl).host.orEmpty() }
    OutlinedCard(Modifier.fillMaxWidth().testTag("crisis_delivery_status")) {
        Column(Modifier.padding(18.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
            Text("Estado de envío",style=MaterialTheme.typography.titleLarge)
            Text("Comprueba qué registros recibió el servidor.",style=MaterialTheme.typography.bodyLarge)
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                listOf("Pendientes" to summary.pending,"Confirmados" to summary.confirmed,"Con error" to summary.errors).forEach { (label,count) ->
                    Column(Modifier.weight(1f)) {
                        Text(count.toString(),style=MaterialTheme.typography.headlineMedium,fontWeight=FontWeight.Bold,
                            color=if(label=="Con error" && count>0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                        Text(label,style=MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            Text("Incluye crisis y observaciones automáticas. Un registro pendiente permanece guardado en tu teléfono.",style=MaterialTheme.typography.bodyMedium)
            Text(state?.status?:"Todavía no se ha intentado un envío.",style=MaterialTheme.typography.bodyLarge)
            Text("Última confirmación de recepción: ${state?.lastConfirmedAtMs?.let(::receiptDate)?:"Sin comprobante de envío aún"}",style=MaterialTheme.typography.bodyMedium)
            Text("Última consulta del historial remoto: ${state?.lastVerifiedAtMs?.let(::receiptDate)?:"Sin verificar"}",style=MaterialTheme.typography.bodyMedium)
            Text("Modelo personalizado: ${if((state?.modelVersion?:-1)>0) "versión ${state?.modelVersion}" else "sin respuestas aprendidas aún"}",style=MaterialTheme.typography.bodyMedium)
            val ready=state?.modelJson?.let { runCatching { JSONObject(it).optBoolean("ready",false) }.getOrDefault(false) }?:false
            Text(if(ready) "El modelo personalizado participa en las preguntas al abrir la app." else "Mientras aprende de tus respuestas Sí y No, se usa el detector inicial de cambios.",style=MaterialTheme.typography.bodyMedium)
            Button(onClick={
                scheduling=true
                scope.launch {
                    try {
                        repository.status(patientId,"Solicitud en espera de conexión. Todavía no confirma un envío.")
                        CrisisSyncWorker.enqueue(context,patientId,now=true)
                    } catch(e: CancellationException) { throw e }
                    catch(_: Exception) { repository.status(patientId,"No se pudo programar el envío. Tus registros siguen guardados.") }
                    finally { scheduling=false }
                }
            },enabled=!scheduling,modifier=Modifier.fillMaxWidth().heightIn(min=52.dp).testTag("verify_crisis_delivery")) {
                Text(if(scheduling) "Solicitando…" else "Sincronizar y verificar ahora")
            }
            Text("Este botón usa la conexión disponible. El envío automático espera Wi-Fi y batería suficiente.",style=MaterialTheme.typography.bodyMedium)
            TextButton(onClick={ details=!details }) { Text(if(details) "Ocultar comprobante" else "Ver comprobante técnico") }
            if(details) {
                Text("Servidor: $server",style=MaterialTheme.typography.bodyMedium)
                Text("Último intento de envío: ${state?.lastAttemptAtMs?.let(::receiptDate)?:"No registrado"}")
                Text("Envío: POST /crisis/sync\nVerificación: GET /api/v1/pacientes/{cuenta}/crisis",style=MaterialTheme.typography.bodyMedium)
                receipt?.let { row ->
                    Text("Último registro con comprobante",style=MaterialTheme.typography.titleMedium)
                    ReceiptDetails(row)
                }?:Text("El comprobante aparecerá cuando el servidor confirme un registro o lo devuelva en el historial.")
                Text("Las horas corresponden a este teléfono. El identificador permite comparar el registro con el historial de la API usando una cuenta autorizada.",style=MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun ReceiptDetails(row: CrisisEvent) {
    SelectionContainer { Text("Identificador del registro\n${row.eventId}",style=MaterialTheme.typography.bodyMedium) }
    Text("Último intento de envío: ${row.lastAttemptAtMs?.let(::receiptDate)?:"No registrado en este teléfono"}",style=MaterialTheme.typography.bodyMedium)
    Text("Recepción confirmada: ${row.serverConfirmedAtMs?.let(::receiptDate)?:"Sin comprobante de envío en este teléfono"}",style=MaterialTheme.typography.bodyMedium)
    Text("Encontrado en el historial remoto: ${row.serverVerifiedAtMs?.let(::receiptDate)?:"Sin verificar"}",style=MaterialTheme.typography.bodyMedium)
    if(row.feedbackPending) Text("Tu respuesta a la alerta todavía está pendiente de confirmación.",style=MaterialTheme.typography.bodyMedium)
    row.error?.let { Text(it,style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.error) }
}

@Composable
private fun AcousticHistoryCard(row: CrisisRecord) {
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(18.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Text("Análisis de ruido",style=MaterialTheme.typography.titleMedium)
            Text(crisisDate(row.timestamp),style=MaterialTheme.typography.bodyMedium)
            Text("Nivel estimado por el análisis: ${row.maxDecibels.toInt()} dB",style=MaterialTheme.typography.bodyMedium)
            Text("Guardado en tu teléfono",style=MaterialTheme.typography.labelMedium)
        }
    }
}
