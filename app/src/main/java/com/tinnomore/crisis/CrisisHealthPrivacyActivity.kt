package com.tinnomore.crisis

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.tinnomore.ui.theme.TinNoMoreTheme

/** Permission rationale contains no account information and is safe to open without a session. */
class CrisisHealthPrivacyActivity: ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { TinNoMoreTheme {
            Surface(Modifier.fillMaxSize()) {
                Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
                    verticalArrangement=Arrangement.spacedBy(16.dp)) {
                    Text("Tus datos de salud en TinNoMore",style=MaterialTheme.typography.headlineSmall)
                    Text("La conexión con Health Connect es opcional. Puedes registrar crisis y usar TinNoMore sin conceder estos permisos.")
                    Text("Qué datos consultamos",style=MaterialTheme.typography.titleMedium)
                    Text("Solo solicitamos lectura de pulso y presión arterial. Al abrir Inicio o guardar una crisis, consultamos mediciones de los últimos 5 minutos que un dispositivo compatible haya compartido. No incluimos entradas manuales o de origen de medición desconocido. No escribimos ni borramos datos en Health Connect.")
                    Text("Para qué se usan",style=MaterialTheme.typography.titleMedium)
                    Text("Los valores disponibles se incorporan al registro de crisis de la cuenta que conectaste. Se guardan en el teléfono y se sincronizan con el servidor de TinNoMore. Junto con tu confirmación o registro de crisis, permiten actualizar tu modelo personal y apoyar las alertas. No se usan para publicidad.")
                    Text("Quién puede verlos",style=MaterialTheme.typography.titleMedium)
                    Text("Se aplican los mismos permisos que a tus registros: tú, los administradores autorizados y el especialista con un vínculo vigente. Conecta únicamente los datos que te pertenecen.")
                    Text("Tú controlas el acceso",style=MaterialTheme.typography.titleMedium)
                    Text("Puedes dejar de incluirlos desde Crisis → Opciones de captura y avisos, o revocar los permisos en Health Connect. Esto detiene las nuevas lecturas; los registros que ya guardaste y el aprendizaje previo se conservan como parte de tu historial.")
                    Button(onClick={ finish() },modifier=Modifier.fillMaxWidth()) { Text("Volver") }
                }
            }
        } }
    }
}
