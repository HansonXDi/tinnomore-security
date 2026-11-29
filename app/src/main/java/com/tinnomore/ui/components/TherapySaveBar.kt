package com.tinnomore.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontWeight
import java.util.Locale

/** A fixed action outside the scrollable settings, with the exact values being saved. */
@Composable
fun TherapySaveBar(frequency: Int?,width: Float?,pending: Boolean,saving: Boolean,
    message: String?,onSave: ()->Unit,modifier: Modifier = Modifier,valid: Boolean = true) {
    Surface(modifier.fillMaxWidth().testTag("therapy_save_bar"),tonalElevation=4.dp,shadowElevation=6.dp) {
        Column(Modifier.padding(horizontal=16.dp,vertical=10.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
            val details=listOfNotNull(frequency?.let { "$it Hz" },width?.let { "${String.format(Locale.forLanguageTag("es-CL"),"%.2f",it)} octavas" }).joinToString(" · ")
            Text(details,style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold,
                textAlign=TextAlign.Center,modifier=Modifier.fillMaxWidth().testTag("therapy_save_values"))
            Button(onClick=onSave,enabled=pending && !saving && valid,
                modifier=Modifier.fillMaxWidth().heightIn(min=52.dp).testTag("save_therapy_adjustments")) {
                if(!pending && !saving && valid) { Icon(Icons.Default.Check,null); Spacer(Modifier.width(8.dp)) }
                Text(when { saving -> "Guardando…"; !valid -> "Revisa los ajustes"; !pending -> "Ajustes guardados"; else -> "Guardar ajustes" })
            }
            message?.let { Text(it,style=MaterialTheme.typography.bodySmall,
                textAlign=TextAlign.Center,modifier=Modifier.fillMaxWidth()) }
        }
    }
}
