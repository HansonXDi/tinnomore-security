package com.tinnomore.ui.screen.patient

import androidx.compose.animation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tinnomore.service.TherapyPlaybackService
import com.tinnomore.util.FrequencyPredictor
import com.tinnomore.util.NotchProcessor
import com.tinnomore.widget.TherapyPlaybackState
import kotlin.math.roundToInt

val NOTCH_MINI_PLAYER_HEIGHT = 64.dp

/** One surface for generated therapy and already filtered files, across patient screens. */
@Composable
fun NotchTherapyMiniPlayer(patientId:Long,modifier:Modifier=Modifier,visible:Boolean=true) {
    val context=LocalContext.current
    val state by TherapyPlaybackState.state.collectAsState()
    val config=state.config
    AnimatedVisibility(
        visible=visible && config?.patientId==patientId && (state.playing || state.generating),
        enter=fadeIn()+slideInVertically(initialOffsetY={it}),
        exit=fadeOut()+slideOutVertically(targetOffsetY={it}),
        modifier=modifier
    ) {
        val time="%02d:%02d".format(state.elapsedSeconds/60,state.elapsedSeconds%60)
        val notchInfo=when {
            config?.notchEnabled != true -> "sin filtro"
            config.earMode == NotchProcessor.NotchEarMode.DISABLE_LEFT -> "filtro en oído derecho"
            config.earMode == NotchProcessor.NotchEarMode.DISABLE_RIGHT -> "filtro en oído izquierdo"
            else -> "Filtro en ${FrequencyPredictor.freqLabel(config.frequencyHz)}"
        }
        val description=state.customTitle ?: "Ruido ${config?.noise?.label} • $notchInfo • ${config?.volumeDb?.roundToInt()} dB"
        val status=when {
            state.generating -> "Preparando audio…"
            state.paused -> "Pausado · $time"
            state.customTitle != null -> "Audio personalizado · $time"
            else -> "Terapia en curso · $time"
        }
        Surface(Modifier.fillMaxWidth().heightIn(min=NOTCH_MINI_PLAYER_HEIGHT).testTag("therapy_mini_player"),
            color=if(com.tinnomore.ui.theme.isTinDarkTheme()) MaterialTheme.colorScheme.secondaryContainer else Color(0xFF3F7D6F),
            contentColor=Color.White,shadowElevation=8.dp,shape=RoundedCornerShape(topStart=14.dp,topEnd=14.dp)) {
            Row(Modifier.fillMaxWidth().padding(horizontal=14.dp,vertical=6.dp),verticalAlignment=Alignment.CenterVertically) {
                Icon(if(state.customTitle!=null) Icons.Default.MusicNote else Icons.Default.GraphicEq,null,Modifier.size(22.dp))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(status,fontWeight=FontWeight.Bold,style=MaterialTheme.typography.labelLarge,maxLines=2,overflow=TextOverflow.Ellipsis)
                    Text(description,style=MaterialTheme.typography.bodySmall,maxLines=2,overflow=TextOverflow.Ellipsis)
                }
                if(!state.generating) IconButton(onClick={TherapyPlaybackService.command(context,if(state.paused) TherapyPlaybackService.RESUME else TherapyPlaybackService.PAUSE)}) {
                    Icon(if(state.paused) Icons.Default.PlayArrow else Icons.Default.Pause,if(state.paused) "Reanudar" else "Pausar")
                }
                IconButton(onClick={TherapyPlaybackService.command(context,TherapyPlaybackService.STOP)}) { Icon(Icons.Default.Stop,"Detener") }
            }
        }
    }
}

