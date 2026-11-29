package com.tinnomore.widget

import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import android.util.TypedValue
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalSize
import androidx.glance.LocalContext
import androidx.glance.action.Action
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.background
import androidx.glance.currentState
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextStyle
import com.tinnomore.MainActivity
import com.tinnomore.R
import com.tinnomore.service.TherapyPlaybackService
import java.util.Locale

/** Music-player layout at 4x1; larger existing widgets keep their responsive layouts. */
class TherapyGlanceWidget : GlanceAppWidget() {
    override val stateDefinition = PreferencesGlanceStateDefinition
    override val sizeMode = SizeMode.Responsive(setOf(
        DpSize(250.dp, 56.dp), DpSize(300.dp, 80.dp),
        DpSize(160.dp, 180.dp), DpSize(300.dp, 180.dp), DpSize(300.dp, 300.dp)
    ))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        // Re-read real playback after process death: never restore a persisted "playing" flag.
        TherapyWidgetPresentation.refresh(context, id)
        provideContent { GlanceTheme { TherapyWidgetContent(currentState()) } }
    }
}

internal object TherapyWidgetPresentation {
    val authorized = booleanPreferencesKey("authorized")
    val frequency = intPreferencesKey("frequency_hz")
    val active = booleanPreferencesKey("active")
    val paused = booleanPreferencesKey("paused")
    val preparing = booleanPreferencesKey("preparing")
    val status = stringPreferencesKey("status")
    val noise = stringPreferencesKey("noise")
    val width = stringPreferencesKey("width")
    val filter = stringPreferencesKey("filter")
    val volume = stringPreferencesKey("volume")

    suspend fun refresh(context: Context, glanceId: GlanceId) {
        val widgetId = GlanceAppWidgetManager(context).getAppWidgetId(glanceId)
        val store = TherapyWidgetStore(context)
        val patient = store.activePatient()
        if (store.owner(widgetId) <= 0 && patient != null) store.bind(widgetId, patient)
        val owner = store.owner(widgetId)
        val canUse = patient != null && owner == patient
        val playback = TherapyPlaybackState.state.value
        val playing = canUse && playback.config?.patientId == owner && (playback.playing || playback.generating)
        val config = if (playing) playback.config else if (canUse) store.load(owner) else null
        updateAppWidgetState(context, glanceId) { prefs ->
            // Clear presentation data when the widget's account is no longer active.
            prefs.clear()
            prefs[authorized] = canUse
            prefs[active] = playing
            prefs[paused] = playing && playback.paused
            prefs[preparing] = playing && playback.generating
            prefs[status] = when {
                !canUse -> "Inicia sesión en la cuenta de este widget."
                playback.error != null -> playback.error
                config == null -> "Elige tu frecuencia en la app."
                playing && playback.generating -> "Preparando sonido…"
                playing && playback.paused -> "Terapia en pausa"
                playing -> "Terapia en curso"
                else -> "Lista para comenzar"
            }
            config?.let {
                prefs[frequency] = it.frequencyHz
                prefs[noise] = if(playing && playback.customTitle != null) playback.customTitle else "Ruido ${it.noise.label.lowercase(Locale.getDefault())}"
                prefs[width] = if(playing && playback.customTitle != null) "Audio personalizado" else "${decimal(it.widthOctaves)} oct."
                prefs[volume] = "${decimal(it.volumeDb)} dB"
                prefs[filter] = if (it.notchEnabled) "Filtro activado" else "Sin filtro"
            }
        }
    }

    private fun decimal(value: Float) = String.format(Locale.getDefault(), "%.1f", value)
}

@Composable
internal fun TherapyWidgetContent(prefs: Preferences) {
    val keys = TherapyWidgetPresentation
    val context = LocalContext.current
    val compact = LocalSize.current.width < 300.dp
    val tall = !compact && LocalSize.current.height >= 300.dp
    val largeText = context.resources.configuration.fontScale >= 1.5f
    val frequency = prefs[keys.frequency]
    val ready = prefs[keys.authorized] == true && frequency != null
    val playing = prefs[keys.active] == true
    val preparing = prefs[keys.preparing] == true
    val paused = prefs[keys.paused] == true
    val open = actionStartActivity<MainActivity>()
    val label = when {
        !ready -> "Abrir app"
        preparing -> "Preparando…"
        playing && !paused -> "Pausar"
        playing -> "Reanudar"
        else -> "Iniciar terapia"
    }
    val command = when {
        playing && !paused -> TherapyPlaybackService.PAUSE
        playing -> TherapyPlaybackService.RESUME
        else -> TherapyPlaybackService.PLAY
    }

    if (LocalSize.current.height < 120.dp) {
        TherapyPlayerStrip(prefs,ready,playing,preparing,paused,label,command,open)
        return
    }

    Column(
        modifier = GlanceModifier.fillMaxSize().appWidgetBackground()
            .background(GlanceTheme.colors.widgetBackground).cornerRadius(16.dp).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (!largeText) Row(GlanceModifier.fillMaxWidth().clickable(open), verticalAlignment = Alignment.CenterVertically) {
            Text(if (compact) {
                if (context.resources.configuration.fontScale > 1.15f) "Terapia" else "Terapia sonora"
            } else "TinNoMore · Terapia sonora",
                modifier = GlanceModifier.defaultWeight(),
                style = TextStyle(color = GlanceTheme.colors.onSurface, fontSize = 16.sp, fontWeight = FontWeight.Medium),
                maxLines = 1)
            if (!compact) Image(ImageProvider(R.drawable.widget_sound_wave), contentDescription = null,
                modifier = GlanceModifier.size(24.dp), colorFilter = ColorFilter.tint(GlanceTheme.colors.primary))
        }

        Column(GlanceModifier.fillMaxWidth().defaultWeight(), verticalAlignment = Alignment.CenterVertically) {
            if (frequency != null) {
                if (tall) Text("Frecuencia de tu terapia", style = TextStyle(
                    color = GlanceTheme.colors.onSurfaceVariant, fontSize = 16.sp))
                Text("$frequency Hz", style = TextStyle(color = GlanceTheme.colors.primary,
                    // Numeric values must remain complete even in a small widget at 200% text.
                    // Fit only this display value; labels and actions keep the user's font scale.
                    fontSize = frequencyTextSize(context, "$frequency Hz", LocalSize.current.width.value - 32,
                        if (compact) 24 else if (tall) 40 else 34),
                    fontWeight = FontWeight.Bold), maxLines = 1)
                if (!largeText || tall) Text(if (playing) prefs[keys.status].orEmpty() else prefs[keys.noise].orEmpty(),
                    style = TextStyle(color = GlanceTheme.colors.onSurface, fontSize = 15.sp), maxLines = 1)
                if (tall && !largeText) {
                    Image(ImageProvider(R.drawable.widget_sound_wave), contentDescription = null,
                        modifier = GlanceModifier.fillMaxWidth().height(36.dp).padding(top = 8.dp, bottom = 8.dp),
                        colorFilter = ColorFilter.tint(GlanceTheme.colors.primary))
                    Row(GlanceModifier.fillMaxWidth()) {
                        Detail("Ancho de banda", prefs[keys.width].orEmpty(), GlanceModifier.defaultWeight())
                        Detail("Nivel de sonido", prefs[keys.volume].orEmpty(), GlanceModifier.defaultWeight())
                    }
                }
            } else {
                val message = prefs[keys.status] ?: "Abre la app para configurar tu terapia."
                Text(if (largeText && compact) {
                    if (prefs[keys.authorized] == true) "Tu terapia" else "Tu cuenta"
                } else message,
                    modifier = GlanceModifier.semantics { contentDescription = message },
                    style = TextStyle(color = GlanceTheme.colors.onSurface, fontSize = if (largeText && compact) 14.sp else 16.sp),
                    maxLines = if (compact && !largeText) 3 else 2)
            }
        }

        Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val mainAction = if (ready) actionRunCallback<TherapyWidgetControl>(actionParametersOf(TherapyWidgetControl.commandKey to command)) else open
            if (compact && playing) {
                IconControl(
                    icon = if (paused) R.drawable.widget_play else R.drawable.widget_pause,
                    label = label,
                    action = mainAction,
                    enabled = !preparing,
                    modifier = GlanceModifier.defaultWeight()
                )
            } else {
                TherapyButton(label, mainAction, !preparing, GlanceModifier.defaultWeight(),
                    height = when {
                        largeText && compact -> 80
                        compact && context.resources.configuration.fontScale > 1.15f -> 64
                        largeText -> 56
                        else -> 48
                    })
            }
            if (playing) {
                Box(GlanceModifier.width(8.dp)) {}
                IconControl(R.drawable.widget_stop, "Detener terapia",
                    actionRunCallback<TherapyWidgetControl>(actionParametersOf(TherapyWidgetControl.commandKey to TherapyPlaybackService.STOP)),
                    enabled = true, modifier = GlanceModifier.width(48.dp), secondary = true)
            }
        }
    }
}

@Composable
private fun TherapyPlayerStrip(prefs: Preferences,ready: Boolean,playing: Boolean,preparing: Boolean,
    paused: Boolean,label: String,command: String,open: Action) {
    val keys=TherapyWidgetPresentation
    val size=LocalSize.current
    val context=LocalContext.current
    val fontScale=context.resources.configuration.fontScale
    val showArtwork=size.width>=300.dp && fontScale<1.5f
    val showSubtitle=fontScale<1.3f && size.height>=72.dp
    val verticalPadding=((size.height.value-48f)/2f).coerceIn(0f,16f)
    val frequency=prefs[keys.frequency]
    val value=frequency?.let { "$it Hz" } ?: "Tu terapia"
    val action=if(ready) actionRunCallback<TherapyWidgetControl>(actionParametersOf(TherapyWidgetControl.commandKey to command)) else open
    Row(GlanceModifier.fillMaxSize().appWidgetBackground()
        .background(GlanceTheme.colors.widgetBackground).cornerRadius(24.dp)
        .padding(horizontal=16.dp,vertical=verticalPadding.dp),verticalAlignment=Alignment.CenterVertically) {
        if(showArtwork) {
            Box(GlanceModifier.size(40.dp).cornerRadius(12.dp)
                .background(GlanceTheme.colors.secondaryContainer).clickable(open),contentAlignment=Alignment.Center) {
                Image(ImageProvider(R.drawable.widget_sound_wave),"Abrir terapia sonora",
                    modifier=GlanceModifier.size(28.dp),colorFilter=ColorFilter.tint(GlanceTheme.colors.onSecondaryContainer))
            }
            Box(GlanceModifier.width(12.dp)) {}
        }
        Column(GlanceModifier.defaultWeight().clickable(open),verticalAlignment=Alignment.CenterVertically) {
            Text(value,maxLines=1,style=TextStyle(color=GlanceTheme.colors.onSurface,fontWeight=FontWeight.Bold,
                fontSize=frequencyTextSize(context,value,
                    size.width.value-32-(if(showArtwork) 52 else 0)-(if(playing) 104 else 48)-8,20)),
                modifier=GlanceModifier.semantics {
                    contentDescription="$value. ${prefs[keys.status].orEmpty()}. ${prefs[keys.noise].orEmpty()}"
                })
            if(showSubtitle) Text(when {
                !ready -> "Abrir app"
                preparing -> "Preparando…"
                playing && paused -> "En pausa"
                playing -> "En curso"
                else -> "Iniciar terapia"
            },maxLines=1,style=TextStyle(color=GlanceTheme.colors.onSurfaceVariant,fontSize=14.sp))
        }
        Box(GlanceModifier.width(8.dp)) {}
        IconControl(if(playing && !paused) R.drawable.widget_pause else R.drawable.widget_play,
            label,action,!preparing,GlanceModifier.width(48.dp))
        if(playing) {
            Box(GlanceModifier.width(8.dp)) {}
            IconControl(R.drawable.widget_stop,"Detener terapia",
                actionRunCallback<TherapyWidgetControl>(actionParametersOf(TherapyWidgetControl.commandKey to TherapyPlaybackService.STOP)),
                true,GlanceModifier.width(48.dp),secondary=true)
        }
    }
}

@Composable
private fun Detail(label: String, value: String, modifier: GlanceModifier) {
    Column(modifier) {
        Text(label, style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 14.sp), maxLines = 1)
        Text(value, style = TextStyle(color = GlanceTheme.colors.onSurface, fontSize = 18.sp, fontWeight = FontWeight.Medium), maxLines = 1)
    }
}

@Composable
private fun TherapyButton(label: String, action: Action, enabled: Boolean, modifier: GlanceModifier, height: Int) {
    Box(modifier.height(height.dp).cornerRadius(24.dp)
        .background(if (enabled) GlanceTheme.colors.primary else GlanceTheme.colors.surfaceVariant)
        .then(if (enabled) GlanceModifier.clickable(action) else GlanceModifier)
        .padding(horizontal = 6.dp), contentAlignment = Alignment.Center) {
        Text(label, style = TextStyle(
            color = if (enabled) GlanceTheme.colors.onPrimary else GlanceTheme.colors.onSurfaceVariant,
            fontSize = 16.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center), maxLines = 2)
    }
}

private fun frequencyTextSize(context: Context, text: String, widthDp: Float, preferredSp: Int): TextUnit {
    val metrics = context.resources.displayMetrics
    val paint = Paint().apply { typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD) }
    val widthPx = widthDp * metrics.density
    for (size in preferredSp downTo 12) {
        paint.textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, size.toFloat(), metrics)
        if (paint.measureText(text) <= widthPx) return size.sp
    }
    return 12.sp
}

@Composable
private fun IconControl(icon: Int, label: String, action: Action, enabled: Boolean,
    modifier: GlanceModifier, secondary: Boolean = false) {
    Box(modifier.height(48.dp).cornerRadius(24.dp)
        .background(if (secondary || !enabled) GlanceTheme.colors.secondaryContainer else GlanceTheme.colors.primary)
        .then(if (enabled) GlanceModifier.clickable(action) else GlanceModifier)
        .semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        Image(ImageProvider(icon), contentDescription = null, modifier = GlanceModifier.size(24.dp),
            colorFilter = ColorFilter.tint(if (secondary || !enabled) GlanceTheme.colors.onSecondaryContainer else GlanceTheme.colors.onPrimary))
    }
}

/** The service repeats the owner check, including if the account changed after this callback. */
class TherapyWidgetControl : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val action = parameters[commandKey] ?: return
        if (action !in setOf(TherapyPlaybackService.PLAY, TherapyPlaybackService.PAUSE,
                TherapyPlaybackService.RESUME, TherapyPlaybackService.STOP)) return
        val widgetId = GlanceAppWidgetManager(context).getAppWidgetId(glanceId)
        val store = TherapyWidgetStore(context)
        val patient = store.activePatient()
        if (patient != null && store.owner(widgetId) == patient) {
            TherapyPlaybackService.pending(context, action, widgetId).send()
        } else {
            TherapyWidgetPresentation.refresh(context, glanceId)
            TherapyGlanceWidget().update(context, glanceId)
        }
    }

    companion object { val commandKey = ActionParameters.Key<String>("therapy_command") }
}

