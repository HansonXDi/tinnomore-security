package com.tinnomore.sprint3

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.repeatOnLifecycle

data class HelpStep(val title: String, val text: String)
val LocalScreenHelp = staticCompositionLocalOf { "general" }
val LocalTutorialUser = staticCompositionLocalOf<Long?> { null }
object HelpContent {
    private fun step(title: String, body: String) = HelpStep(title, body)
    fun steps(screen: String): List<HelpStep> = when(screen) {
        "medication" -> listOf(step("Registro de medicamentos", "Anota el tratamiento indicado por tu profesional y revisa las fechas. Esta pantalla organiza tus registros; no prescribe dosis ni cambios de tratamiento."))
        "patient_detail" -> listOf(step("Métricas del paciente", "Consulta las pestañas y filtra por fechas. Los datos están disponibles mientras el vínculo esté aceptado y vigente; actualiza desde el botón central para revisar cambios."))
        "guided_audiometry" -> listOf(step("Prueba guiada", "Sigue las instrucciones de cada paso. Usa un entorno tranquilo y auriculares. Si el sonido molesta, detén la prueba con Volver. Revisa los resultados antes de guardarlos; son un acercamiento orientativo."))
        "therapy" -> listOf(step("Configura tu terapia", "Elige el sonido y revisa la frecuencia y el ancho de banda. Confirma los cambios con Guardar ajustes."), step("Tú controlas el sonido", "Iniciar reproduce la terapia; Pausar y Detener están disponibles en el reproductor. Usa un nivel cómodo y detén el audio si causa molestias."), step("Tus archivos", "En Audios personalizados puedes elegir un MP3 o WAV, escuchar una vista previa y guardar una copia con el filtro."))
        "audiometry" -> listOf(step("Registra una audiometría", "Introduce los valores de tu examen o importa una imagen. Elige el oído y revisa cada valor antes de guardarlo."), step("Compara la frecuencia", "Comparar con mi tinnitus abre un tono ajustable. No empieza a sonar hasta que pulses Reproducir pitido. Es una orientación y no reemplaza una evaluación profesional."))
        "symptoms" -> listOf(step("Registra cómo te sientes", "Indica intensidad, duración y efecto sobre sueño y concentración. Guarda el registro para verlo en tu historial."))
        "crisis" -> listOf(step("Registra una crisis", "Completa el formulario rápido. Primero se guarda en este teléfono y después se intenta enviar a la API."), step("Comprueba el resultado", "El comprobante distingue guardado local, envío pendiente y confirmación de la API. Las respuestas Sí y No ayudan al modelo personal."))
        "profile" -> listOf(step("Tu perfil y reportes", "Revisa tu progreso, cambia tus datos o foto y exporta los registros por fechas en PDF o CSV."))
        "edit_profile" -> listOf(step("Actualiza tus datos", "Revisa los campos de tu cuenta y pulsa Guardar cambios para confirmar. Si vuelves sin guardar, se conserva la información anterior."))
        "settings" -> listOf(step("Personaliza TinNoMore", "Aquí puedes elegir la apariencia, activar los recordatorios diarios de terapia y acceder a la biblioteca. Los recordatorios también están en Terapias."))
        "specialist_notices" -> listOf(step("Solicitudes de pacientes", "Revisa quién solicita vincularse contigo. Aceptar habilita la consulta de sus registros; Rechazar mantiene sus datos sin compartir."))
        "connections" -> listOf(step("Solicita una vinculación", "Busca un especialista por nombre, RUT o correo. Revisa sus datos antes de enviar la solicitud."))
        "specialist" -> listOf(step("Solicitudes y pacientes", "Revisa las solicitudes de vinculación. Solo los vínculos aceptados y vigentes permiten consultar métricas."))
        "library" -> listOf(step("Lectura a tu medida", "Elige una categoría o artículo. Puedes ampliar el texto y activar alto contraste sin cambiar la apariencia del resto de la app."))
        "export" -> listOf(step("Exporta tus registros", "Elige fechas y formato. Con conexión se consultan los datos del servidor; sin conexión se usan los registros de este teléfono. El archivo indica el origen."))
        "register" -> listOf(step("Crea tu cuenta", "Completa tus datos y revisa tu correo y RUT antes de confirmar. Usa una contraseña que no compartas con otras personas."))
        "admin" -> listOf(step("Administración", "Busca una cuenta por nombre, RUT o correo. Revisa cuidadosamente el rol antes de cambiarlo."))
        "login" -> listOf(step("Accede a tu cuenta", "Ingresa tu correo y contraseña. Si aún no tienes cuenta, usa Registrarse. Nunca compartas tu contraseña con otras personas."))
        "history" -> listOf(step("Consulta tu historial", "Revisa los registros y sus fechas. El botón central de la barra permite solicitar una actualización desde el servidor."))
        "compare" -> listOf(step("Escucha y compara", "Empieza con un volumen bajo. Ajusta la frecuencia con el control o el campo numérico. Detén el tono cuando termines. Si deseas usar esa frecuencia en Terapias, pulsa Usar como frecuencia central y confirma."))
        "custom_audio" -> listOf(step("Prepara tu audio", "Selecciona un MP3 o WAV de hasta 50 MB y 20 minutos. Revisa la frecuencia confirmada, procesa y guarda el resultado en WAV dentro de TinNoMore."))
        "photo" -> listOf(step("Cambia tu foto", "Elige una imagen, toma una foto o selecciona un icono. Arrastra y pellizca la imagen para recortarla; pulsa Guardar para confirmar o Cancelar para descartar. También puedes borrar tu foto para volver a la inicial de tu nombre."))
        else -> listOf(step("Bienvenido a TinNoMore", "Inicio reúne tu perfil, historial y accesos principales. Usa la barra inferior para entrar a Audición, Terapias o Síntomas. El botón rojo abre Crisis."), step("Ayuda en cada pantalla", "Cada sección muestra su explicación la primera vez que entras. Puedes volver a leerla con el botón ?."))
    }
}

@Composable
fun HelpButton(screen: String = LocalScreenHelp.current) {
    val userId = LocalTutorialUser.current
    val store = rememberSprintPreferences()
    // Automatic help belongs to this visit, not a restored navigation entry.
    var show by remember(userId, screen) { mutableStateOf(false) }
    val owner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    LaunchedEffect(userId, screen, owner) {
        owner.lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
            if (userId != null && screen !in setOf("login", "photo", "specialist_notices") && !store.tutorialSeen(userId, screen)) {
                // Claim the first visit before showing, so recreation cannot show it twice.
                store.markTutorialSeen(userId, screen)
                show = true
            } else if(userId != null && store.tutorialSeen(userId, screen) && !show) {
                // An interrupted first visit counts as seen; dependent prompts may continue.
                store.finishTutorial(userId, screen)
            }
            kotlinx.coroutines.awaitCancellation()
        }
    }
    DisposableEffect(userId, screen) { onDispose { if(show) userId?.let { store.finishTutorial(it, screen) } } }
    IconButton(onClick = { show = true },modifier=Modifier.semantics { contentDescription="Ayuda de esta pantalla" }) { Text("?", style = MaterialTheme.typography.titleLarge, modifier = Modifier) }
    if (show) TutorialDialog(screen) { userId?.let { store.finishTutorial(it, screen) }; show = false }
}

@Composable
fun TutorialDialog(screen: String, onFinished: () -> Unit) {
    val steps = HelpContent.steps(screen)
    var index by rememberSaveable(screen) { mutableIntStateOf(0) }
    val currentIndex = index.coerceIn(0, steps.lastIndex)
    AlertDialog(onDismissRequest = onFinished, title = { Text(steps[currentIndex].title) },
        text = { Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("Paso ${currentIndex+1} de ${steps.size}", style = MaterialTheme.typography.labelLarge)
            Text(steps[currentIndex].text)
        } }, confirmButton = { TextButton(onClick = { if (currentIndex == steps.lastIndex) onFinished() else index++ }) { Text(if(currentIndex == steps.lastIndex) "Terminar" else "Siguiente") } },
        dismissButton = { if (currentIndex < steps.lastIndex) TextButton(onClick = onFinished) { Text("Omitir") } })
}

@Composable
fun FirstUseTutorial(userId: Long, screen: String = "general") {
    val store = rememberSprintPreferences()
    var show by rememberSaveable(userId, screen) { mutableStateOf(!store.tutorialDone(userId, screen)) }
    if(show) TutorialDialog(screen) { store.finishTutorial(userId, screen); show = false }
}
