package com.tinnomore.crisis

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.tinnomore.data.SessionManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Notify each durable feedback receipt once; a model download alone is not new training. */
internal class CrisisNotifications internal constructor(
    context: Context,
    private val db: CrisisDatabase,
    private val activePatient: suspend () -> Long?,
    private val publish: (Long,String,String) -> Boolean
) {
    constructor(context: Context): this(context,CrisisDatabase.get(context),
        { SessionManager(context).savedUserId.first() },
        { pid,kind,text -> post(context,pid,kind,text) })

    private val receipts=context.getSharedPreferences("crisis_notice_receipts",Context.MODE_PRIVATE)

    suspend fun flush(pid: Long) = withContext(Dispatchers.IO) {
        lock.withLock {
            if(pid<=0 || activePatient()!=pid) return@withLock
            val state=db.dao().state(pid)?:return@withLock
            val confirmed=state.lastConfirmedAtMs?:0L
            if(confirmed>receipts.getLong("sync_$pid",0L) &&
                publish(pid,"sync","Sincronización completada. Tus registros o respuestas se enviaron correctamente.")) {
                receipts.edit().putLong("sync_$pid",confirmed).commit()
            }
            for(receipt in db.dao().pendingFeedbackNotices(pid)) {
                if(activePatient()!=pid) break
                if(publish(pid,"model_${receipt.feedbackId}","Modelo actualizado: tu respuesta se envió y se utilizó para reentrenar tu modelo personal (versión ${receipt.modelVersion}).")) {
                    db.dao().feedbackNotified(pid,receipt.feedbackId)
                } else break // Keep denied delivery pending for the next foreground/worker attempt.
            }
        }
    }

    companion object {
        private val lock=Mutex()
        const val CHANNEL="crisis_sync"
        fun enabled(context: Context): Boolean {
            if(Build.VERSION.SDK_INT>=33 && ContextCompat.checkSelfPermission(context,Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED) return false
            val manager=context.getSystemService(NotificationManager::class.java)
            return manager.areNotificationsEnabled() && manager.getNotificationChannel(CHANNEL)?.importance!=NotificationManager.IMPORTANCE_NONE
        }
        private fun post(context: Context,pid: Long,kind: String,text: String): Boolean = runCatching {
            if(!enabled(context)) return false
            val manager=context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(CHANNEL,"Registros de crisis",NotificationManager.IMPORTANCE_LOW))
            val notice=NotificationCompat.Builder(context,CHANNEL)
                .setSmallIcon(android.R.drawable.stat_notify_sync).setContentTitle("TinNoMore").setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setOnlyAlertOnce(true).setAutoCancel(true)
            context.packageManager.getLaunchIntentForPackage(context.packageName)?.let { intent ->
                notice.setContentIntent(PendingIntent.getActivity(context,0,intent,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
            }
            // Stable per feedback ID: retries replace the same notification, different responses do not.
            manager.notify("crisis_${pid}_$kind",0,notice.build())
            true
        }.getOrDefault(false)
    }
}
