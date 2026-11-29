package com.tinnomore.widget

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.glance.GlanceId
import androidx.glance.GlanceTheme
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.compose
import androidx.glance.appwidget.provideContent
import androidx.glance.currentState
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.roundToInt

/** Real Glance -> RemoteViews -> Android rendering, without production accounts or network. */
@RunWith(AndroidJUnit4::class)
class TherapyWidgetRenderTest {
    private class RenderWidget : GlanceAppWidget() {
        override val sizeMode = SizeMode.Exact
        override suspend fun provideGlance(context: Context, id: GlanceId) {
            provideContent { GlanceTheme { TherapyWidgetContent(currentState()) } }
        }
    }

    @Test fun compactWideAndTallRenderFrequencyAndStartControl() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val keys = TherapyWidgetPresentation
        val prefs = mutablePreferencesOf(
            keys.authorized to true, keys.frequency to 4000, keys.active to false,
            keys.paused to false, keys.preparing to false, keys.status to "Lista para comenzar",
            keys.noise to "Ruido rosa", keys.width to "1,0 oct.", keys.volume to "−6,0 dB",
            keys.filter to "Filtro activado"
        )
        val sizes = listOf(
            Triple("compacto", DpSize(160.dp, 180.dp), 1f),
            Triple("normal", DpSize(300.dp, 180.dp), 1f),
            Triple("amplio", DpSize(300.dp, 300.dp), 1f),
            Triple("compacto-letra-grande", DpSize(160.dp, 180.dp), 1.3f),
            Triple("compacto-letra-200", DpSize(160.dp, 180.dp), 2f),
            Triple("normal-letra-200", DpSize(300.dp, 180.dp), 2f),
            Triple("amplio-letra-200", DpSize(300.dp, 300.dp), 2f)
        )
        for ((name, size, fontScale) in sizes) {
            val frequencyText = if (fontScale == 2f) "12000 Hz" else "4000 Hz"
            prefs[keys.frequency] = if (fontScale == 2f) 12000 else 4000
            val configuration = Configuration(app.resources.configuration).apply { this.fontScale = fontScale }
            val context = app.createConfigurationContext(configuration)
            val remote = RenderWidget().compose(context, size = size, state = prefs)
            withContext(Dispatchers.Main) {
                val host = FrameLayout(context)
                val view = remote.apply(context, host)
                host.addView(view)
                val density = context.resources.displayMetrics.density
                val width = (size.width.value * density).roundToInt()
                val height = (size.height.value * density).roundToInt()
                host.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
                host.layout(0, 0, width, height)
                val textViews = descendants(host).filterIsInstance<TextView>().toList()
                val frequency = textViews.single { it.text.toString() == frequencyText }
                val start = textViews.single { it.text.toString() == "Iniciar terapia" }
                val button = generateSequence(start.parent as? View) { it.parent as? View }
                    .first { it.isClickable }
                val buttonBounds = Rect(0, 0, button.width, button.height)
                host.offsetDescendantRectToMyCoords(button, buttonBounds)
                for (text in textViews) {
                    assertTrue("$name: ${text.text} has no measured height", text.height > 0)
                    val bounds = Rect(0, 0, text.width, text.height)
                    host.offsetDescendantRectToMyCoords(text, bounds)
                    assertTrue("$name: ${text.text} falls outside the widget", bounds.top >= 0 && bounds.bottom <= height)
                    if (text !== start) assertTrue("$name: ${text.text} overlaps the start button",
                        bounds.bottom <= buttonBounds.top)
                    for (line in 0 until text.layout.lineCount) {
                        assertEquals("$name: ${text.text} is truncated", 0, text.layout.getEllipsisCount(line))
                    }
                }
                val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                host.draw(Canvas(bitmap))
                val output = File(app.getExternalFilesDir("widget-validation"), "widget-$name.png")
                output.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                bitmap.recycle()
            }
        }
    }

    @Test fun oneRowPlayerShowsFrequencyAndAllPlaybackStatesAtLargeFonts() = runBlocking {
        val app=ApplicationProvider.getApplicationContext<Context>()
        check(app.packageName.endsWith(".apiqa"))
        val keys=TherapyWidgetPresentation
        for((name,size,scale) in listOf(
            Triple("4x1",DpSize(300.dp,80.dp),1f),
            Triple("4x1-minimo",DpSize(250.dp,56.dp),1f),
            Triple("4x1-letra-grande",DpSize(250.dp,56.dp),2f)
        )) for(state in listOf("lista","reproduciendo","pausa","preparando","sin-cuenta")) {
            val active=state in listOf("reproduciendo","pausa","preparando")
            val expected=when(state) {
                "reproduciendo" -> "Pausar"
                "pausa" -> "Reanudar"
                "preparando" -> "Preparando…"
                "sin-cuenta" -> "Abrir app"
                else -> "Iniciar terapia"
            }
            val prefs=mutablePreferencesOf(keys.authorized to (state!="sin-cuenta"),keys.active to active,
                keys.paused to (state=="pausa"),keys.preparing to (state=="preparando"),keys.status to expected,
                keys.noise to "Ruido rosa")
            if(state!="sin-cuenta") prefs[keys.frequency]=12000
            val configuration=Configuration(app.resources.configuration).apply { fontScale=scale }
            val context=app.createConfigurationContext(configuration)
            val remote=RenderWidget().compose(context,size=size,state=prefs)
            withContext(Dispatchers.Main) {
                val host=FrameLayout(context)
                host.addView(remote.apply(context,host))
                val density=context.resources.displayMetrics.density
                val width=(size.width.value*density).roundToInt()
                val height=(size.height.value*density).roundToInt()
                host.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height,View.MeasureSpec.EXACTLY))
                host.layout(0,0,width,height)
                val views=descendants(host).toList()
                val control=views.first { it.contentDescription?.toString()==expected }
                val controlBounds=Rect(0,0,control.width,control.height)
                host.offsetDescendantRectToMyCoords(control,controlBounds)
                assertTrue("$name/$state: control outside widget",controlBounds.top>=0 && controlBounds.bottom<=height)
                assertTrue("$name/$state: control too small",controlBounds.width()>=48*density-1 && controlBounds.height()>=48*density-1)
                if(active) assertTrue(views.any { it.contentDescription?.toString()=="Detener terapia" })
                val texts=views.filterIsInstance<TextView>()
                assertTrue(texts.any { it.text.toString()==if(state=="sin-cuenta") "Tu terapia" else "12000 Hz" })
                for(text in texts) {
                    val bounds=Rect(0,0,text.width,text.height)
                    host.offsetDescendantRectToMyCoords(text,bounds)
                    assertTrue("$name/$state: text outside widget",bounds.top>=0 && bounds.bottom<=height)
                    assertTrue("$name/$state: text overlaps control",bounds.right<=controlBounds.left)
                    for(line in 0 until text.layout.lineCount) assertEquals("$name/$state: ${text.text} truncated",0,text.layout.getEllipsisCount(line))
                }
                val bitmap=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888)
                host.draw(Canvas(bitmap))
                File(app.getExternalFilesDir("widget-validation-043"),"widget-$name-$state.png").outputStream().use {
                    bitmap.compress(Bitmap.CompressFormat.PNG,100,it)
                }
                bitmap.recycle()
            }
        }
    }

    private fun descendants(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (index in 0 until view.childCount) yieldAll(descendants(view.getChildAt(index)))
    }
}
