package com.tinnomore.crisis

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.tinnomore.data.remote.ApiRuntime
import com.tinnomore.ui.components.AppTopBar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CrisisReviewScreen(pid: Long,repository: CrisisRepository,onBack: () -> Unit,onHome: () -> Unit) {
    val context=LocalContext.current.applicationContext
    val review=remember(context) { CrisisReview(context) }
    val revision by CrisisReview.changes.collectAsState()
    val enabled=remember(pid,revision) { review.active(pid) }
    val scope=rememberCoroutineScope()
    val state by remember(pid) { repository.dao.watchState(pid) }.collectAsState(initial=null)
    val id=remember(pid,revision) { review.latestId(pid) }
    val event by remember(pid,id) { id?.let { repository.dao.watchEvent(pid,it) }?:flowOf(null) }.collectAsState(initial=null)
    val summary by remember(pid) { repository.dao.deliverySummary(pid) }.collectAsState(initial=CrisisDeliverySummary(0,0,0))
    val model=state?.modelJson?.let(::JSONObject)
    val proof=remember(pid,revision) { review.receipt(pid) }
    val replay=remember(pid,revision) { review.replay(pid) }
    var step by rememberSaveable(pid) { mutableIntStateOf(if(proof!=null) 2 else 0) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf(false) }
    var agreed by remember { mutableStateOf(false) }
    var technical by remember { mutableStateOf(false) }
    fun run(action: suspend () -> Unit) {
        if(busy) return
        busy=true; error=null
        scope.launch {
            try { action() }
            catch(e: CancellationException) { throw e }
            catch(e: Exception) { error=e.message?:"No se pudo completar. Los registros se conservan." }
            finally { busy=false }
        }
    }
    BackHandler { onBack() }
    Scaffold(topBar={ AppTopBar(title={ Text("Presentar HU-02") },navigationIcon={
        IconButton(onClick=onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack,"Volver") }
    }) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement=Arrangement.spacedBy(16.dp)) {
            ReviewCard("Datos de ejemplo · API real") {
                if(!enabled) {
                    Text("Recorre los cuatro criterios desde la misma app. Registro, envío y aprendizaje usan el flujo real.")
                    Text("La alerta usa ruido y pulso ficticios. No se reproduce sonido ni se provoca una crisis.")
                }
                if(enabled) {
                    Text("Presentación activa para esta cuenta de pruebas (máximo 4 horas).",color=MaterialTheme.colorScheme.primary)
                    TextButton(onClick={ run { review.disable(pid,repository) } },enabled=!busy) { Text("Salir del modo presentación") }
                } else Button(onClick={ confirm=true },enabled=!busy,modifier=Modifier.fillMaxWidth()) { Text("Activar en cuenta de pruebas") }
            }
            TabRow(selectedTabIndex=step) {
                repeat(4) { index -> Tab(selected=step==index,onClick={ step=index },text={ Text("CA${index+1}") }) }
            }
            error?.let { Text(it,color=MaterialTheme.colorScheme.error) }
            if(step==0) ReviewCard("1 · Guardado local") {
                Text("Sin internet, vuelve a Registrar y guarda una crisis ficticia. Muestra el pop-up Guardado local y su registro en Historial.")
                Text("Los sensores del formulario siguen siendo los del teléfono; un dato ausente no se inventa.")
                OutlinedButton(onClick=onBack,modifier=Modifier.fillMaxWidth()) { Text("Ir al formulario e historial") }
            }
            if(step==1) ReviewCard("2 · Recepción en la API") {
                Text("Pendientes: ${summary.pending} · Confirmados: ${summary.confirmed} · Con error: ${summary.errors}")
                Text(state?.status?:"Sin comprobante aún.")
                Text("Última confirmación: ${reviewDate(state?.lastConfirmedAtMs)}")
                Text("CA2 automático: recupera Wi-Fi sin consumo medido y deja batería suficiente. Android decide cuándo ejecutar el trabajo.")
                Button(onClick={ run {
                    repository.status(pid,"Envío solicitado. Esperando respuesta de la API.")
                    CrisisSyncWorker.enqueue(context,pid,now=true)
                } },enabled=!busy,modifier=Modifier.fillMaxWidth().heightIn(min=52.dp)) { Text("Sincronizar con la API") }
                Text("Este botón acelera el envío usando la conexión disponible; no demuestra por sí solo la planificación automática.",style=MaterialTheme.typography.bodySmall)
            }
            if(step==2) ReviewCard("3 · Aprendizaje personalizado") {
                val counts=model?.optJSONArray("label_counts")
                val no=counts?.optInt(0)?:0; val yes=counts?.optInt(1)?:0
                Text(if(model==null) "Primero recupera el modelo con el botón de sincronización." else "Versión ${model.optInt("version")} · $yes respuestas Sí · $no respuestas No",style=MaterialTheme.typography.titleMedium)
                Text(if(model?.optBoolean("ready")==true) "Preparado para participar en las alertas normales." else "En aprendizaje: requiere 20 respuestas y al menos 5 de cada clase para participar en alertas normales.")
                Text("Cada crisis manual nueva confirma un episodio (Sí). Tanto ese registro como un Sí/No a una alerta actualizan el modelo de esta cuenta cuando el servidor confirma el feedback.")
                Button(onClick={ run { CrisisSyncWorker.enqueue(context,pid,now=true) } },enabled=!busy,modifier=Modifier.fillMaxWidth()) { Text("Enviar respuesta y actualizar") }
                Text(state?.status?:"Esperando conexión.",style=MaterialTheme.typography.bodyMedium)
                if(proof!=null) {
                    Text("Última respuesta confirmada de la presentación",style=MaterialTheme.typography.titleMedium)
                    val after=proof.getJSONObject("after")
                    val before=proof.optJSONObject("before")
                    Text("Respuesta de /crisis/feedback recibida: ${reviewDate(proof.optLong("received_at_ms"))}")
                    Text(if(proof.optBoolean("applied")) "La API confirmó una actualización aplicada." else "La API reconoció una respuesta ya aplicada; no volvió a entrenar.")
                    if(before!=null) {
                        Text("Versión antes / después: ${before.optInt("version")} → ${after.optInt("version")}")
                        Text("Cambio de pesos e intercepto: ${decimal(CrisisReviewMath.weightChange(before,after),6)}")
                        if(after.optInt("version")-before.optInt("version")!=1) Text("La comparación puede incluir actualizaciones anteriores o de otro dispositivo.",style=MaterialTheme.typography.bodySmall)
                        if(event?.eventId==proof.optString("event_id")) {
                            val payload=JSONObject(event!!.payloadJson)
                            val m=payload.getJSONObject("metrics"); val minute=payload.getInt("minute_of_day")
                            Text("Puntaje para la misma entrada: ${decimal(CrisisReviewMath.rawScore(before,m,minute))} → ${decimal(CrisisReviewMath.rawScore(after,m,minute))}")
                        }
                    }
                    Text("El puntaje muestra el efecto de la actualización; no es precisión ni una probabilidad clínica validada.",style=MaterialTheme.typography.bodySmall)
                    OutlinedButton(onClick={ run { review.repeatFeedback(pid,repository) } },enabled=enabled && !busy,modifier=Modifier.fillMaxWidth()) { Text("Comprobar que no entrena dos veces") }
                    replay?.let {
                        Text(if(!it.optBoolean("applied")) "Mismo feedback: aplicado = false. La API no repitió el entrenamiento. Versión devuelta: ${it.optInt("version")}." else "La API indicó una actualización: revisar el comprobante antes de afirmar idempotencia.")
                    }
                }
                Text("Precisión clínica: aún no evaluada. Se necesita un conjunto independiente de episodios y momentos sin crisis; estas respuestas ficticias no sirven para acreditarla.")
            }
            if(step==3) ReviewCard("4 · Patrón y alerta al abrir Inicio") {
                Text("Referencia sintética: ruido -55 dBFS y pulso 70 lpm, 20 lecturas. Ejemplo: -15 dBFS y 125 lpm. HRV, pasos y ubicación quedan ausentes.")
                Text("Se ejecuta el detector inicial real (umbral 3). La referencia es exclusiva del ejemplo y no reemplaza el historial local normal.")
                Button(onClick={ run { review.arm(pid,repository); onHome() } },enabled=enabled && model!=null && !busy,
                    modifier=Modifier.fillMaxWidth().heightIn(min=56.dp)) { Text("Preparar alerta y volver a Inicio") }
                Text("En Inicio aparecerá la pregunta marcada como demostración. Responde Sí o No y vuelve aquí para sincronizar y mostrar el aprendizaje. Ahora no no genera una etiqueta.")
                Text("El ejemplo permite repetir sin esperar 6 horas. En el uso normal se mantienen los intervalos y el modelo preparado participa en la decisión.",style=MaterialTheme.typography.bodySmall)
                event?.let { row ->
                    Text("Último ejemplo: desviación ${row.anomalyScore?.let { decimal(it) }?:"sin dato"} · umbral 3")
                    Text("Registro: ${if(row.synced) "recepción confirmada" else "pendiente de envío"}")
                    Text("Respuesta: ${when { row.feedbackSynced -> "confirmada por la API"; row.feedbackPending -> "guardada, pendiente de envío"; row.alertPending -> "pendiente en Inicio"; else -> "sin etiqueta" }}")
                    row.error?.let { Text(it,color=MaterialTheme.colorScheme.error) }
                }
            }
            TextButton(onClick={ technical=!technical }) { Text(if(technical) "Ocultar comprobante técnico" else "Ver comprobante técnico") }
            if(technical) ReviewCard("Trazabilidad") {
                val session=runCatching { ApiRuntime.initialize(context).current() }.getOrNull()
                SelectionContainer { Text("Servidor: ${session?.baseUrl?:"Sesión no disponible"}\nCuenta de pruebas: ${session?.remoteId?:"Sin sesión"}\nEvento: ${event?.eventId?:"Sin ejemplo"}\nFeedback: ${proof?.optString("feedback_id")?:"Sin respuesta"}") }
                Text("POST /crisis/sync → POST /crisis/feedback\nNo se muestran credenciales ni tokens.")
                Text("Los pesos y los contadores mostrados proceden del modelo que devolvió la API. La referencia de ejemplo se calcula localmente; se envía la observación simulada, no veinte medidas físicas.")
            }
            Spacer(Modifier.height(12.dp))
        }
    }
    if(confirm) AlertDialog(onDismissRequest={ if(!busy) confirm=false },title={ Text("Cuenta exclusiva de pruebas") },text={
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)) {
            Text("Los ejemplos y tus respuestas se enviarán a la API real y modificarán el modelo de la cuenta conectada. Usa una cuenta sin datos de pacientes reales. No se eliminan datos al salir.")
            Row { Checkbox(checked=agreed,onCheckedChange={ agreed=it }); Text("Confirmo que esta cuenta es exclusivamente para la presentación.",Modifier.padding(top=12.dp)) }
        }
    },confirmButton={ TextButton(onClick={ run { review.enable(pid); confirm=false } },enabled=agreed && !busy) { Text("Activar presentación") } },
        dismissButton={ TextButton(onClick={ confirm=false },enabled=!busy) { Text("Cancelar") } })
}

@Composable
private fun ReviewCard(title: String,content: @Composable ColumnScope.() -> Unit) {
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(18.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
            Text(title,style=MaterialTheme.typography.titleLarge)
            content()
        }
    }
}

private fun decimal(value: Double,places: Int=3)=String.format(Locale.forLanguageTag("es-CL"),"%.${places}f",value)
private fun reviewDate(at: Long?)=at?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("dd/MM HH:mm:ss")) }?:"Sin comprobante"
