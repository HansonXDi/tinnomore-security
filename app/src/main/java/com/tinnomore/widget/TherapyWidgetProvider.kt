package com.tinnomore.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Keep the receiver component name so previously installed widgets survive the update. */
class TherapyWidgetProvider : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = TherapyGlanceWidget()

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == REFRESH) updateAsync(context) else super.onReceive(context, intent)
    }

    override fun onDeleted(context: Context, ids: IntArray) {
        ids.forEach { TherapyWidgetStore(context).remove(it) }
        super.onDeleted(context, ids)
    }

    private fun updateAsync(context: Context) {
        val pending = goAsync()
        scope.launch {
            try { refreshAll(context.applicationContext) }
            catch (_: Exception) { android.util.Log.w("TherapyWidget", "Widget update will retry on the next refresh") }
            finally { pending.finish() }
        }
    }

    companion object {
        private const val REFRESH = "com.tinnomore.widget.REFRESH"
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val updates = Mutex()

        fun refresh(context: Context) {
            context.sendBroadcast(Intent(context, TherapyWidgetProvider::class.java).setAction(REFRESH))
        }

        internal suspend fun refreshAll(context: Context) = updates.withLock {
            val manager = AppWidgetManager.getInstance(context)
            val glanceManager = GlanceAppWidgetManager(context)
            manager.getAppWidgetIds(ComponentName(context, TherapyWidgetProvider::class.java)).forEach { widgetId ->
                val glanceId = glanceManager.getGlanceIdBy(widgetId)
                TherapyWidgetPresentation.refresh(context, glanceId)
                TherapyGlanceWidget().update(context, glanceId)
            }
        }
    }
}
