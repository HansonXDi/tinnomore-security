package com.tinnomore.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.media.AudioManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import androidx.core.app.NotificationCompat
import com.tinnomore.MainActivity
import com.tinnomore.R
import com.tinnomore.data.NotchSettingsStore
import com.tinnomore.util.GlobalNotchEffect
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive

/**
 * Servicio en foreground para el efecto global, cuando la salida y el
 * fabricante permiten aplicar DynamicsProcessing a la sesión cero.
 *
 * Por qué un foreground service y no algo más liviano:
 *  - El [android.media.audiofx.DynamicsProcessing] enganchado a audioSession=0
 *    vive mientras exista el proceso que lo creó. Si Android mata el proceso
 *    en background (lo cual hace agresivamente sin foreground service), el
 *    efecto se libera y el notch global desaparece sin que el usuario se
 *    entere.
 *  - Requiere notificación persistente (Android obliga a esto desde API 26)
 *    para que quede claro que hay un proceso corriendo en background.
 *
 * Se inicia/detiene desde GlobalNotchViewModel según el toggle en Ajustes /
 * pantalla de terapia. Al volver a abrir la app, el ViewModel puede restaurar
 * la preferencia; el servicio usa START_NOT_STICKY.
 */
class GlobalNotchService : Service() {

    private data class NotchLiveConfig(
        val enabled: Boolean,
        val freqHz: Int,
        val depthDb: Float,
        val widthOctaves: Float,
        val sampleRate: Int
    )

    companion object {
        const val CHANNEL_ID = "global_notch_channel"
        const val NOTIFICATION_ID = 4821

        const val EXTRA_FREQ_HZ = "freq_hz"
        const val EXTRA_DEPTH_DB = "depth_db"
        const val EXTRA_WIDTH_OCTAVES = "width_octaves"

        fun start(context: Context, freqHz: Int, depthDb: Float, widthOctaves: Float) {
            val intent = Intent(context, GlobalNotchService::class.java).apply {
                putExtra(EXTRA_FREQ_HZ, freqHz)
                putExtra(EXTRA_DEPTH_DB, depthDb)
                putExtra(EXTRA_WIDTH_OCTAVES, widthOctaves)
            }
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, GlobalNotchService::class.java))
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var settingsJob: Job? = null
    private var monitorJob: Job? = null
    private lateinit var settingsStore: NotchSettingsStore
    private lateinit var audioManager: AudioManager
    private val outputRate = MutableStateFlow(48000)
    private fun readOutputRate() = audioManager.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)
        ?.toIntOrNull()?.takeIf { it in 8000..192000 } ?: 48000
    private val routes = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) { outputRate.value = readOutputRate() }
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) { outputRate.value = readOutputRate() }
    }

    override fun onCreate() {
        super.onCreate()
        settingsStore = NotchSettingsStore(applicationContext)
        audioManager = getSystemService(AudioManager::class.java)
        outputRate.value = readOutputRate()
        audioManager.registerAudioDeviceCallback(routes, null)
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val freq = intent?.getIntExtra(EXTRA_FREQ_HZ, 4000) ?: 4000
        val depth = intent?.getFloatExtra(EXTRA_DEPTH_DB, -24f) ?: -24f
        val width = intent?.getFloatExtra(EXTRA_WIDTH_OCTAVES, 1f) ?: 1f

        startForeground(NOTIFICATION_ID, buildNotification(freq))

        if (GlobalNotchEffect.isSupported) {
            GlobalNotchEffect.start(freq, depth, width, outputRate.value)
        }
        if(!GlobalNotchEffect.isActive) {
            scope.launch { settingsStore.setEnabled(false); stopSelf() }
            return START_NOT_STICKY
        }
        monitorJob?.cancel()
        monitorJob = scope.launch {
            while(kotlinx.coroutines.currentCoroutineContext().isActive) {
                kotlinx.coroutines.delay(1000)
                if(!GlobalNotchEffect.isActive) {
                    if (GlobalNotchEffect.error.value == null) GlobalNotchEffect.error.value=GlobalNotchEffect.FAILURE
                    settingsStore.setEnabled(false);stopSelf();break
                }
            }
        }

        // Escucha cambios posteriores de frecuencia/profundidad/ancho/activación
        // (ej. el usuario cambia la frecuencia o el ancho del notch mientras el
        // modo global sigue activo) y reconfigura el efecto en caliente.
        settingsJob?.cancel()
        settingsJob = scope.launch {
            combine(
                settingsStore.enabled,
                settingsStore.freqHz,
                settingsStore.depthDb,
                settingsStore.widthOctaves,
                outputRate
            ) { enabled, hz, db, w, rate -> NotchLiveConfig(enabled, hz, db, w, rate) }
                .distinctUntilChanged()
                .collect { cfg ->
                    if (!cfg.enabled) {
                        stopSelf()
                        return@collect
                    }
                    GlobalNotchEffect.update(cfg.freqHz, cfg.depthDb, cfg.widthOctaves, cfg.sampleRate)
                    if (!GlobalNotchEffect.isActive) {
                        settingsStore.setEnabled(false)
                        stopSelf()
                        return@collect
                    }
                    updateNotification(cfg.freqHz)
                }
        }

        return START_NOT_STICKY
    }

    override fun onDestroy() {
        settingsJob?.cancel()
        monitorJob?.cancel()
        audioManager.unregisterAudioDeviceCallback(routes)
        scope.cancel()
        GlobalNotchEffect.release()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Terapia de notch (global)",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Estado del efecto experimental en segundo plano"
                setShowBadge(false)
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(freqHz: Int): Notification {
        val pendingIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Filtro de audio experimental")
            .setContentText("${freqHz} Hz · Compatibilidad depende del dispositivo")
            .setSmallIcon(R.drawable.ic_notification)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun updateNotification(freqHz: Int) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIFICATION_ID, buildNotification(freqHz))
    }
}
