package com.tinnomore.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** Snap instead of truncating float ticks (8.999999 must remain the ninth point). */
internal fun ratingFromSlider(value: Float): Int = value.roundToInt().coerceIn(0,10)

@Composable
fun DiscreteRatingSlider(value: Int,onValueChange: (Int)->Unit,label: String,
    enabled: Boolean = true,modifier: Modifier = Modifier,minValue: Int=0) {
    require(minValue in 0..9)
    val selected=value.coerceIn(minValue,10)
    Column(modifier.fillMaxWidth()) {
        Text(label,style=MaterialTheme.typography.titleSmall)
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.SpaceBetween) {
            OutlinedIconButton(onClick={ onValueChange(selected-1) },enabled=enabled && selected>minValue,
                modifier=Modifier.size(48.dp)) {
                Icon(Icons.Default.Remove,contentDescription="Disminuir $label")
            }
            Text("$selected / 10",style=MaterialTheme.typography.titleLarge,
                color=MaterialTheme.colorScheme.onSurface)
            OutlinedIconButton(onClick={ onValueChange(selected+1) },enabled=enabled && selected<10,
                modifier=Modifier.size(48.dp)) {
                Icon(Icons.Default.Add,contentDescription="Aumentar $label")
            }
        }
        Slider(value=selected.toFloat(),onValueChange={ onValueChange(ratingFromSlider(it).coerceAtLeast(minValue)) },
            valueRange=minValue.toFloat()..10f,steps=9-minValue,enabled=enabled,modifier=Modifier.fillMaxWidth().semantics {
                contentDescription=label; stateDescription="$selected de 10"
            })
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
            Text(if(minValue==0) "0 · Ninguno" else "$minValue · Muy leve",style=MaterialTheme.typography.bodySmall)
            Text("10 · Máximo",style=MaterialTheme.typography.bodySmall)
        }
    }
}
