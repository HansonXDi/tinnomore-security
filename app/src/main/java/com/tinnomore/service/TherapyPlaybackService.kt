package com.tinnomore.service

import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.media.*
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.*
import androidx.core.content.ContextCompat
import com.tinnomore.MainActivity
import com.tinnomore.data.SessionManager
import com.tinnomore.data.db.AppDatabase
import com.tinnomore.data.db.entity.UserRole
import com.tinnomore.util.NotchProcessor
import com.tinnomore.widget.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.json.JSONObject
import kotlin.math.pow
import java.io.File
import java.util.UUID

/** The sole owner of local therapy audio, shared by app, notification and widget. */
@OptIn(ExperimentalCoroutinesApi::class)
class TherapyPlaybackService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val timer = AudibleTimer { SystemClock.elapsedRealtime() }
    private var generation: Job? = null
    private var writer: Job? = null
    private var ticker: Job? = null
    private var command: Job? = null
    private var sequence = 0L
    private var track: AudioTrack? = null
    private var buffer: ShortArray? = null
    private var customPlayer: MediaPlayer? = null
    private var customFile: File? = null
    private var config: TherapyAudioConfig? = null
    private var sessionId: Long? = null
    private var startedAt = 0L
    private lateinit var journal: TherapySessionJournal
    private lateinit var audioManager: AudioManager
    private lateinit var mediaSession: MediaSession
    private lateinit var focus: AudioFocusRequest
    private val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) { pausePlayback() }
    }

    override fun onCreate() {
        super.onCreate()
        journal = TherapySessionJournal(this)
        audioManager = getSystemService(AudioManager::class.java)
        focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(attributes)
            .setWillPauseWhenDucked(true).setOnAudioFocusChangeListener { change ->
                if (change != AudioManager.AUDIOFOCUS_GAIN) pausePlayback()
            }.build()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Terapia sonora", NotificationManager.IMPORTANCE_LOW))
        mediaSession = MediaSession(this, "TinNoMore therapy").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPause() = pausePlayback()
                override fun onPlay() { command(this@TherapyPlaybackService, RESUME) }
                override fun onStop() = finishPlayback()
            })
            isActive = true
        }
        ContextCompat.registerReceiver(this, noisyReceiver, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED)
        TherapyPlaybackState.sampleProvider = ::sample
        scope.launch {
            SessionManager(this@TherapyPlaybackService).savedUserId.flatMapLatest { id ->
                if(id==null) flowOf(null) else AppDatabase.getDatabase(this@TherapyPlaybackService).userDao().observeUserById(id)
            }.collectLatest { user ->
                if (config != null && (config?.patientId != user?.id || user?.role != UserRole.PATIENT)) finishPlayback()
            }
        }
        // A killed process never resumes playback. Remove only abandoned playback copies.
        File(cacheDir,"custom_playback").listFiles()?.filter { System.currentTimeMillis()-it.lastModified()>24*60*60*1000L }?.forEach { it.delete() }
        persist(journal.pendingIds())
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Required immediately, before DataStore/Room access or DSP generation.
        if(Build.VERSION.SDK_INT>=29) startForeground(NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        else startForeground(NOTIFICATION_ID, notification())
        val currentSequence = ++sequence
        command?.cancel()
        command = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val staged = intent?.getStringExtra(EXTRA_FILE)?.let(::File)?.canonicalFile
                ?.takeIf { it.parentFile == File(cacheDir,"custom_playback").canonicalFile && it.name.endsWith(".wav") }
            try {
                val store = TherapyWidgetStore(this@TherapyPlaybackService)
                val patient = store.activePatient()
                val widgetId = intent?.getIntExtra(EXTRA_WIDGET, -1) ?: -1
                if (patient == null || (widgetId >= 0 && store.owner(widgetId) != patient)) {
                    // A stale widget must not pause/stop another account's active therapy.
                    val message="Abre la aplicación e inicia sesión en la cuenta del widget."
                    if(config==null) fail(message)
                    else android.widget.Toast.makeText(this@TherapyPlaybackService,message,android.widget.Toast.LENGTH_LONG).show()
                    return@launch
                }
                if (currentSequence != sequence) return@launch
                when (intent?.action) {
                    PLAY -> {
                        val requested = intent.getStringExtra(EXTRA_CONFIG)?.let { TherapyWidgetStore.decode(JSONObject(it)) }
                            ?: store.load(patient)
                        if (requested == null) {
                            fail("Abre la aplicación para configurar tu terapia primero.")
                        } else if (requested.patientId != patient || !requested.valid()) {
                            fail("Abre la aplicación para revisar la configuración de terapia.")
                        } else if (currentSequence == sequence) {
                            if (customPlayer == null && config == requested && TherapyPlaybackState.state.value.playing) resumePlayback()
                            else startPlayback(requested)
                        }
                    }
                    PLAY_CUSTOM -> {
                        val requested = intent.getStringExtra(EXTRA_CONFIG)?.let { TherapyWidgetStore.decode(JSONObject(it)) }
                        if(staged == null || !staged.isFile || requested == null || requested.patientId != patient || !requested.valid()) {
                            fail("No se pudo abrir tu audio. Selecciónalo de nuevo.")
                        } else {
                            // The WAV is already filtered: never apply the global filter a second time.
                            com.tinnomore.data.NotchSettingsStore(this@TherapyPlaybackService).setEnabled(false)
                            GlobalNotchService.stop(this@TherapyPlaybackService)
                            ensureActive()
                            startCustomPlayback(requested,staged,intent.getStringExtra(EXTRA_TITLE) ?: "Audio personalizado")
                        }
                    }
                    PAUSE -> pausePlayback()
                    RESUME -> if (config?.patientId == patient) resumePlayback() else finishPlayback()
                    STOP -> finishPlayback()
                    VOLUME -> {
                        val db = intent.getFloatExtra(EXTRA_VOLUME, -6f).coerceIn(-60f, 0f)
                        if(customPlayer != null) return@launch // The file retains unity gain; device volume is available.
                        config = config?.copy(volumeDb = db)
                        config?.let { store.save(it) }
                        track?.setVolume(10f.pow(db / 20f))
                        publish()
                    }
                    else -> finishPlayback()
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { fail("No se pudo iniciar la terapia. Abre la aplicación e inténtalo de nuevo.") }
            finally { if(staged != customFile) staged?.delete() }
        }
        // Never restart playback automatically after OS process death or boot.
        return START_NOT_STICKY
    }

    private fun startPlayback(next: TherapyAudioConfig) {
        releaseAudio()
        config = next
        TherapyWidgetStore(this).save(next)
        TherapyPlaybackState.mutable.value = TherapyPlaybackSnapshot(config = next, generating = true)
        updateSurfaces()
        generation = scope.launch {
            try {
                // DSP gain stays neutral; AudioTrack applies the selected gain exactly once.
                val pcm = withContext(Dispatchers.Default) {
                    NotchProcessor.generate(this@TherapyPlaybackService, next.noise, next.frequencyHz,
                        0f, next.widthOctaves, next.notchEnabled, next.earMode)
                }
                ensureActive()
                if (TherapyWidgetStore(this@TherapyPlaybackService).activePatient() != next.patientId) {
                    finishPlayback(); return@launch
                }
                if (audioManager.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                    fail("Otro audio está usando el dispositivo. Intenta iniciar la terapia nuevamente.")
                    return@launch
                }
                val min = AudioTrack.getMinBufferSize(NotchProcessor.SAMPLE_RATE,
                    AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
                val audio = AudioTrack.Builder().setAudioAttributes(attributes).setAudioFormat(AudioFormat.Builder()
                    .setSampleRate(NotchProcessor.SAMPLE_RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
                    .setBufferSizeInBytes(min.coerceAtLeast(4096) * 4).setTransferMode(AudioTrack.MODE_STREAM).build()
                track = audio
                buffer = pcm
                audio.setVolume(10f.pow(next.volumeDb / 20f))
                audio.play()
                sessionId = journal.newId()
                startedAt = System.currentTimeMillis()
                timer.start()
                TherapyPlaybackState.mutable.value = TherapyPlaybackSnapshot(config = next, playing = true)
                writer = scope.launch(Dispatchers.IO) {
                    try {
                        var offset = 0
                        while (isActive) {
                            if (TherapyPlaybackState.state.value.paused) { delay(30); continue }
                            val count = minOf(4096, pcm.size - offset)
                            val written = audio.write(pcm, offset, count, AudioTrack.WRITE_NON_BLOCKING)
                            if (written < 0) { withContext(Dispatchers.Main) { fail("Se interrumpió el audio. Intenta iniciar la terapia nuevamente.") }; break }
                            if (written == 0) delay(10) else offset = (offset + written) % pcm.size
                        }
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: IllegalStateException) {
                        // stop/release may overlap a nonblocking write on the audio thread.
                        if (isActive) withContext(Dispatchers.Main) { fail("Se interrumpió el audio. Inténtalo nuevamente.") }
                    }
                }
                ticker = scope.launch {
                    while (isActive) { delay(1000); checkpoint(); publish(updateWidget = false) }
                }
                publish()
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { fail("No se pudo reproducir la terapia. Inténtalo nuevamente.") }
        }
    }

    private fun startCustomPlayback(next: TherapyAudioConfig, file: File, title: String) {
        releaseAudio()
        config = next
        customFile = file
        TherapyPlaybackState.mutable.value = TherapyPlaybackSnapshot(config=next,generating=true,customTitle=title)
        updateSurfaces()
        try {
            val player = MediaPlayer()
            customPlayer = player
            player.setAudioAttributes(attributes)
            player.setWakeMode(this,PowerManager.PARTIAL_WAKE_LOCK)
            player.setVolume(1f,1f)
            player.setDataSource(file.path)
            player.setOnPreparedListener { ready ->
                if(customPlayer !== ready) return@setOnPreparedListener
                if(audioManager.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                    fail("Otro audio está usando el dispositivo. Intenta nuevamente.")
                } else {
                    ready.start()
                    timer.start()
                    TherapyPlaybackState.mutable.value = TherapyPlaybackSnapshot(config=next,playing=true,
                        customTitle=title,durationSeconds=(ready.duration/1000).coerceAtLeast(1))
                    ticker = scope.launch { while(isActive) { delay(1000); publish(updateWidget=false) } }
                    publish()
                }
            }
            player.setOnCompletionListener { if(customPlayer === it) finishPlayback() }
            player.setOnErrorListener { failed,_,_ ->
                if(customPlayer === failed) fail("No se pudo reproducir el archivo. Selecciónalo de nuevo.")
                true
            }
            player.prepareAsync()
        } catch(_: Exception) { fail("No se pudo reproducir el archivo. Selecciónalo de nuevo.") }
    }

    private fun pausePlayback() {
        if (TherapyPlaybackState.state.value.generating) { finishPlayback(); return }
        if ((track == null && customPlayer == null) || TherapyPlaybackState.state.value.paused) return
        track?.pause()
        customPlayer?.pause()
        timer.pause()
        checkpoint()
        TherapyPlaybackState.mutable.value = TherapyPlaybackState.state.value.copy(paused = true)
        audioManager.abandonAudioFocusRequest(focus)
        publish()
    }

    private fun resumePlayback() {
        if ((track == null && customPlayer == null) || !TherapyPlaybackState.state.value.paused) return
        if (audioManager.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return
        track?.play()
        customPlayer?.start()
        timer.start()
        TherapyPlaybackState.mutable.value = TherapyPlaybackState.state.value.copy(paused = false)
        publish()
    }

    private fun checkpoint() { val id = sessionId ?: return; val c = config ?: return; journal.checkpoint(id, c, startedAt, timer.elapsedMs()) }

    private fun releaseAudio() {
        generation?.cancel(); generation = null
        ticker?.cancel(); ticker = null
        writer?.cancel(); writer = null
        timer.pause()
        checkpoint()
        val finishedId = sessionId
        sessionId = null
        if (finishedId != null) persist(setOf(finishedId))
        runCatching { track?.pause(); track?.flush(); track?.release() }
        track = null; buffer = null
        val previousPlayer = customPlayer
        customPlayer = null
        runCatching { previousPlayer?.release() }
        customFile?.delete(); customFile = null
        timer.reset()
        audioManager.abandonAudioFocusRequest(focus)
    }

    private fun persist(ids: Set<Long>) {
        persistenceScope.launch {
            runCatching { journal.recover(ids) }.onFailure {
                // Keep the checkpoint for the next service start if storage is temporarily unavailable.
                android.util.Log.w("TherapyPlayback", "Therapy checkpoint retained for retry")
            }
        }
    }

    private fun finishPlayback() {
        releaseAudio()
        config = null
        TherapyPlaybackState.mutable.value = TherapyPlaybackSnapshot()
        updateSurfaces()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }
    private fun fail(message: String) {
        finishPlayback()
        TherapyPlaybackState.mutable.value = TherapyPlaybackSnapshot(error = message)
        TherapyWidgetProvider.refresh(this)
        android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_LONG).show()
    }
    private fun publish(updateWidget: Boolean = true) {
        TherapyPlaybackState.mutable.value = TherapyPlaybackState.state.value.copy(config = config,
            elapsedSeconds = if(customPlayer != null) runCatching { customPlayer!!.currentPosition / 1000 }.getOrDefault(0)
                else (timer.elapsedMs() / 1000).toInt())
        updateSurfaces(updateWidget)
    }
    private fun updateSurfaces(updateWidget: Boolean = true) {
        val s = TherapyPlaybackState.state.value
        mediaSession.setMetadata(MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE,s.customTitle ?: "Terapia sonora")
            .putString(MediaMetadata.METADATA_KEY_ARTIST,"TinNoMore")
            .putLong(MediaMetadata.METADATA_KEY_DURATION,if(s.customTitle != null) s.durationSeconds*1000L else -1L).build())
        mediaSession.setPlaybackState(PlaybackState.Builder().setActions(PlaybackState.ACTION_PLAY or
            PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_STOP)
            .setState(when { s.generating -> PlaybackState.STATE_BUFFERING; !s.playing -> PlaybackState.STATE_STOPPED;
                s.paused -> PlaybackState.STATE_PAUSED; else -> PlaybackState.STATE_PLAYING }, s.elapsedSeconds * 1000L, if (s.paused) 0f else 1f).build())
        if (s.playing || s.generating) getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification())
        if (updateWidget) TherapyWidgetProvider.refresh(this)
    }
    private fun notification(): Notification {
        val s = TherapyPlaybackState.state.value
        val open = PendingIntent.getActivity(this, 900, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val builder = Notification.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(s.customTitle ?: "TinNoMore · Terapia sonora")
            .setContentText(when { s.generating -> "Preparando terapia…"; s.paused -> "En pausa · ${s.config?.frequencyHz ?: ""} Hz";
                s.playing -> "Reproduciendo · ${s.config?.frequencyHz ?: ""} Hz"; else -> "Preparando terapia…" })
            .setContentIntent(open).setOnlyAlertOnce(true).setOngoing(s.playing && !s.paused)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
        if (!s.generating) builder.addAction(Notification.Action.Builder(
            android.graphics.drawable.Icon.createWithResource(this, if (s.paused) android.R.drawable.ic_media_play else android.R.drawable.ic_media_pause),
            if (s.paused) "Reanudar" else "Pausar", pending(this, if (s.paused) RESUME else PAUSE)).build())
        builder.addAction(Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel),
            "Detener", pending(this, STOP)).build())
        builder.setStyle(Notification.MediaStyle().setMediaSession(mediaSession.sessionToken).setShowActionsInCompactView(0))
        builder.setDeleteIntent(pending(this, STOP))
        return builder.build()
    }
    private fun sample(size: Int): FloatArray? {
        val pcm = buffer ?: return null
        val audio = track ?: return null
        val frames = pcm.size / 2
        if (frames == 0) return null
        val head = runCatching { audio.playbackHeadPosition.toLong() and 0xffffffffL }.getOrDefault(0)
        return FloatArray(size) { i -> val f = ((head + i) % frames).toInt(); (pcm[f * 2] + pcm[f * 2 + 1]) / 65536f }
    }
    override fun onDestroy() {
        sequence++
        releaseAudio()
        scope.cancel()
        unregisterReceiver(noisyReceiver)
        mediaSession.release()
        TherapyPlaybackState.sampleProvider = null
        if (TherapyPlaybackState.state.value.error == null) TherapyPlaybackState.mutable.value = TherapyPlaybackSnapshot()
        TherapyWidgetProvider.refresh(this)
        super.onDestroy()
    }
    companion object {
        const val PLAY = "com.tinnomore.therapy.PLAY"
        private const val PLAY_CUSTOM = "com.tinnomore.therapy.PLAY_CUSTOM"
        private const val EXTRA_FILE = "custom_file"
        private const val EXTRA_TITLE = "custom_title"
        const val PAUSE = "com.tinnomore.therapy.PAUSE"
        const val RESUME = "com.tinnomore.therapy.RESUME"
        const val STOP = "com.tinnomore.therapy.STOP"
        private const val VOLUME = "com.tinnomore.therapy.VOLUME"
        private const val EXTRA_CONFIG = "config"
        const val EXTRA_WIDGET = "widget"
        private const val EXTRA_VOLUME = "volume"
        private const val CHANNEL = "therapy_playback"
        private const val NOTIFICATION_ID = 2301
        private val persistenceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        fun play(context: Context, config: TherapyAudioConfig) {
            require(config.valid())
            ContextCompat.startForegroundService(context, Intent(context, TherapyPlaybackService::class.java)
                .setAction(PLAY).putExtra(EXTRA_CONFIG, TherapyWidgetStore.encode(config).toString()))
        }
        /** The service owns this copy, so closing the editor can safely discard its preview. */
        suspend fun playCustom(context: Context, patientId: Long, file: File, frequency: Int) {
            val directory = File(context.cacheDir,"custom_playback").apply { mkdirs() }
            val staged = File(directory,"${UUID.randomUUID()}.wav")
            var handedOff = false
            try {
                require(TherapyWidgetStore(context).activePatient() == patientId) { "Tu sesión cambió." }
                withContext(Dispatchers.IO) {
                    file.inputStream().use { input -> staged.outputStream().use { output ->
                        val buffer = ByteArray(64*1024)
                        while(true) { ensureActive(); val size=input.read(buffer); if(size<0) break; output.write(buffer,0,size) }
                    } }
                }
                currentCoroutineContext().ensureActive()
                // Complete transfer atomically with respect to a departing Compose screen.
                withContext(NonCancellable + Dispatchers.Main.immediate) {
                    require(TherapyWidgetStore(context).activePatient() == patientId) { "Tu sesión cambió." }
                    val c=TherapyAudioConfig(patientId,frequency,volumeDb=0f)
                    require(c.valid())
                    ContextCompat.startForegroundService(context,Intent(context,TherapyPlaybackService::class.java)
                        .setAction(PLAY_CUSTOM).putExtra(EXTRA_CONFIG,TherapyWidgetStore.encode(c).toString())
                        .putExtra(EXTRA_FILE,staged.path).putExtra(EXTRA_TITLE,file.nameWithoutExtension))
                    handedOff=true
                }
            } finally { if(!handedOff) staged.delete() }
        }
        fun command(context: Context, action: String) { ContextCompat.startForegroundService(context, Intent(context, TherapyPlaybackService::class.java).setAction(action)) }
        fun setVolume(context: Context, db: Float) {
            if (TherapyPlaybackState.state.value.playing) context.startService(Intent(context, TherapyPlaybackService::class.java)
                .setAction(VOLUME).putExtra(EXTRA_VOLUME, db))
        }
        fun stopForLogout(context: Context) { context.stopService(Intent(context, TherapyPlaybackService::class.java)); TherapyWidgetProvider.refresh(context) }
        fun pending(context: Context, action: String, widgetId: Int = -1): PendingIntent = PendingIntent.getForegroundService(
            context, (action.hashCode() * 31) + widgetId, Intent(context, TherapyPlaybackService::class.java).setAction(action)
                .setData(android.net.Uri.parse("tinnomore://therapy/$widgetId/${action.substringAfterLast('.')}"))
                .putExtra(EXTRA_WIDGET, widgetId), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }
}
