package com.tinnomore.sprint3

import android.app.*
import android.content.*
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.tinnomore.MainActivity
import com.tinnomore.R
import com.tinnomore.data.SessionManager
import com.tinnomore.data.db.AppDatabase
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import java.time.*

object ReminderTime {
    fun next(hour: Int, minute: Int, now: ZonedDateTime): ZonedDateTime {
        require(hour in 0..23 && minute in 0..59)
        val today = now.toLocalDate().atTime(hour, minute).atZone(now.zone)
        return if(today.isAfter(now)) today else now.toLocalDate().plusDays(1).atTime(hour, minute).atZone(now.zone)
    }
}

object TherapyReminders {
    const val ACTION = "com.tinnomore.THERAPY_REMINDER"
    private const val ID = 9103
    fun store(context: Context) = context.getSharedPreferences("therapy_reminders", Context.MODE_PRIVATE)
    fun enabled(context: Context, id: Long) = store(context).getBoolean("enabled_$id", false)
    fun hour(context: Context, id: Long) = store(context).getInt("hour_$id", 20)
    fun minute(context: Context, id: Long) = store(context).getInt("minute_$id", 0)
    fun exactAvailable(context: Context) = Build.VERSION.SDK_INT < 31 || context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()
    private fun pending(context: Context, id: Long) = PendingIntent.getBroadcast(context, 9103,
        Intent(context, TherapyReminderReceiver::class.java).setAction(ACTION).putExtra("patient", id),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    fun configure(context: Context, id: Long, enabled: Boolean, hour: Int, minute: Int) {
        require(id > 0 && hour in 0..23 && minute in 0..59)
        store(context).edit().putBoolean("enabled_$id", enabled).putInt("hour_$id", hour).putInt("minute_$id", minute).apply()
        schedule(context, id)
    }
    fun cancel(context: Context) {
        context.getSystemService(AlarmManager::class.java).cancel(pending(context, 0))
        NotificationManagerCompat.from(context).cancel(ID)
    }
    fun schedule(context: Context, id: Long) {
        cancel(context)
        if(!enabled(context,id)) return
        val at = ReminderTime.next(hour(context,id), minute(context,id), ZonedDateTime.now()).toInstant().toEpochMilli()
        val alarms = context.getSystemService(AlarmManager::class.java)
        // 0.5.10: en Android 14 el permiso de alarmas exactas viene desactivado por defecto y antes
        // el recordatorio simplemente no se programaba. Ahora, sin ese permiso, se usa una alarma
        // normal (puede llegar unos minutos tarde) en vez de no avisar.
        try {
            if(exactAvailable(context)) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,at,pending(context,id))
            else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,at,pending(context,id))
        } catch (_: SecurityException) {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,at,pending(context,id))
        }
    }
    suspend fun restore(context: Context) {
        val id = SessionManager(context).savedUserId.first()
        if(id == null) cancel(context) else schedule(context,id)
    }
    fun completed(context: Context, id: Long, at: Long = System.currentTimeMillis()) {
        val day = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalDate().toString()
        val previous = store(context).getString("completed_$id",null)
        if(previous == null || day >= previous) store(context).edit().putString("completed_$id",day).apply()
        if(day == LocalDate.now().toString()) NotificationManagerCompat.from(context).cancel(ID)
    }
    suspend fun deliver(context: Context, id: Long) {
        if(SessionManager(context).savedUserId.first() != id || !enabled(context,id)) return
        schedule(context,id)
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        if(store(context).getString("completed_$id",null) == today.toString()) return
        if(SessionManager(context).savedUserId.first() != id) return
        post(context)
    }

    /** 0.5.10: aviso inmediato para comprobar en el teléfono que las notificaciones llegan. */
    fun sendTest(context: Context): Boolean = post(context, test = true)

    private fun post(context: Context, test: Boolean = false): Boolean {
        val nm = NotificationManagerCompat.from(context)
        nm.createNotificationChannel(NotificationChannel("therapy_reminders", "Recordatorios de terapia", NotificationManager.IMPORTANCE_HIGH))
        if(!nm.areNotificationsEnabled()) return false
        val intent = Intent(context,MainActivity::class.java).setAction("com.tinnomore.OPEN_THERAPY")
            .putExtra("sprint_destination","therapy").addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val tap = PendingIntent.getActivity(context,ID,intent,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return try { nm.notify(ID,NotificationCompat.Builder(context,"therapy_reminders").setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(if(test) "Aviso de prueba" else "Tu recordatorio de terapia")
            .setContentText(if(test) "Así llegarán tus recordatorios de terapia." else "Abre TinNoMore para revisar e iniciar tu terapia.")
            .setPriority(NotificationCompat.PRIORITY_HIGH).setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setContentIntent(tap).setAutoCancel(true).build()); true } catch (_: SecurityException) { false }
    }
}

class TherapyReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val result = goAsync()
        CoroutineScope(SupervisorJob()+Dispatchers.IO).launch {
            try { withTimeout(8000) {
                if(intent.action == TherapyReminders.ACTION) TherapyReminders.deliver(context,intent.getLongExtra("patient",0))
                else TherapyReminders.restore(context)
            } } catch (_: Exception) {
                // A receiver cannot leave an uncaught coroutine after its process is resumed.
                // The next foreground resume restores scheduling from saved preferences.
            } finally { result.finish() }
        }
    }
}
