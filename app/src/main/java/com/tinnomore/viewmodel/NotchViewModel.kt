package com.tinnomore.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.tinnomore.data.ManualTherapyPrefsStore
import com.tinnomore.data.db.AppDatabase
import com.tinnomore.data.db.entity.TherapyProfile
import com.tinnomore.data.db.entity.TherapySession
import com.tinnomore.data.repository.TherapyRepository
import com.tinnomore.service.TherapyPlaybackService
import com.tinnomore.util.NotchProcessor
import com.tinnomore.util.NotchProcessor.NoiseType
import com.tinnomore.widget.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

sealed class NotchGenState {
    object Idle : NotchGenState()
    object Generating : NotchGenState()
    data class Ready(val freqHz: Int, val noise: NoiseType) : NotchGenState()
    data class Error(val msg: String) : NotchGenState()
}

/** Keeps the existing screen API; playback belongs to the foreground service (HU-23). */
class NotchViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application
    private val repo = TherapyRepository(AppDatabase.getDatabase(app).therapySessionDao(), AppDatabase.getDatabase(app).therapyProfileDao())
    private val manual = ManualTherapyPrefsStore(app)
    private val widgetStore = TherapyWidgetStore(app)
    private var currentPatientId = -1L
    private var patientLoad: kotlinx.coroutines.Job? = null
    private val _selectedFreq = MutableStateFlow(4000)
    val selectedFreq = _selectedFreq.asStateFlow()
    private val _noiseType = MutableStateFlow(NoiseType.PINK)
    val noiseType = _noiseType.asStateFlow()
    private val _volumeDb = MutableStateFlow(-6f)
    val volumeDb = _volumeDb.asStateFlow()
    private val _widthOctaves = MutableStateFlow(1f)
    val widthOctaves = _widthOctaves.asStateFlow()
    private val _notchEnabled = MutableStateFlow(true)
    val notchEnabled = _notchEnabled.asStateFlow()
    private val _earMode = MutableStateFlow(NotchProcessor.NotchEarMode.BOTH)
    val earMode = _earMode.asStateFlow()
    private val _confirmedFreq = MutableStateFlow<Int?>(null)
    val confirmedFreq = _confirmedFreq.asStateFlow()
    private val _confirmedWidth = MutableStateFlow<Float?>(null)
    val confirmedWidth = _confirmedWidth.asStateFlow()
    private val _isPlaying = MutableStateFlow(false)
    val isPlaying = _isPlaying.asStateFlow()
    private val _isPaused = MutableStateFlow(false)
    val isPaused = _isPaused.asStateFlow()
    private val _elapsedSeconds = MutableStateFlow(0)
    val elapsedSeconds = _elapsedSeconds.asStateFlow()
    private val _hasFrequencyConfigured = MutableStateFlow(false)
    val hasFrequencyConfigured = _hasFrequencyConfigured.asStateFlow()
    private val _blockedNoFrequency = MutableStateFlow(false)
    val blockedNoFrequency = _blockedNoFrequency.asStateFlow()
    private val _genState = MutableStateFlow<NotchGenState>(NotchGenState.Idle)
    val genState = _genState.asStateFlow()
    val availableFrequencies = listOf(250, 500, 750, 1000, 1500, 2000, 3000, 4000, 6000, 8000, 10000, 12000)

    init { viewModelScope.launch { TherapyPlaybackState.state.collect { reflect(it) } } }
    private fun reflect(s: TherapyPlaybackSnapshot) {
        val own = currentPatientId > 0 && s.config?.patientId == currentPatientId
        _isPlaying.value = own && s.playing
        _isPaused.value = own && s.paused
        _elapsedSeconds.value = if (own) s.elapsedSeconds else 0
        _genState.value = when {
            own && s.generating -> NotchGenState.Generating
            own && s.playing -> NotchGenState.Ready(s.config!!.frequencyHz, s.config.noise)
            s.error != null -> NotchGenState.Error(s.error)
            else -> NotchGenState.Idle
        }
        if (own && s.customTitle == null) applyConfig(s.config!!)
    }
    private fun applyConfig(c: TherapyAudioConfig) {
        _selectedFreq.value = c.frequencyHz; _noiseType.value = c.noise; _volumeDb.value = c.volumeDb
        _widthOctaves.value = c.widthOctaves; _notchEnabled.value = c.notchEnabled; _earMode.value = c.earMode
        _hasFrequencyConfigured.value = true
    }
    private fun config() = TherapyAudioConfig(currentPatientId, _selectedFreq.value, _widthOctaves.value,
        _volumeDb.value, _noiseType.value, _notchEnabled.value, _earMode.value)

    fun setPatient(patientId: Long) {
        if (currentPatientId == patientId) { reflect(TherapyPlaybackState.state.value); return }
        currentPatientId = patientId
        _hasFrequencyConfigured.value = false
        _confirmedFreq.value = null; _confirmedWidth.value = null
        _selectedFreq.value = 4000; _noiseType.value = NoiseType.PINK; _volumeDb.value = -6f
        _widthOctaves.value = 1f; _notchEnabled.value = true; _earMode.value = NotchProcessor.NotchEarMode.BOTH
        reflect(TherapyPlaybackState.state.value)
        patientLoad = viewModelScope.launch {
            val frequency = manual.preferredFreqHz(patientId).first()
            val width = manual.preferredWidthOctaves(patientId).first()
            val saved = widgetStore.load(patientId)
            if (currentPatientId != patientId) return@launch
            _confirmedFreq.value = frequency; _confirmedWidth.value = width
            val live = TherapyPlaybackState.state.value.takeIf { it.customTitle == null }?.config?.takeIf { it.patientId == patientId }
            (live ?: saved)?.let(::applyConfig)
            reflect(TherapyPlaybackState.state.value)
        }
    }
    fun confirmManualFrequency(patientId: Long) {
        if (patientId != currentPatientId) return
        _hasFrequencyConfigured.value = true
        _confirmedFreq.value = _selectedFreq.value
        val confirmed = config()
        widgetStore.save(confirmed)
        viewModelScope.launch { manual.setPreferredFreqHz(patientId, confirmed.frequencyHz) }
    }
    fun confirmManualWidth(patientId: Long) {
        if (patientId != currentPatientId) return
        _confirmedWidth.value = _widthOctaves.value
        if (_hasFrequencyConfigured.value) widgetStore.save(config())
        val width = _widthOctaves.value
        viewModelScope.launch { manual.setPreferredWidthOctaves(patientId, width) }
    }
    suspend fun saveManualAdjustments(patientId: Long, saveFrequency: Boolean, saveWidth: Boolean) {
        require(patientId == currentPatientId && patientId > 0)
        val selected=config()
        require(selected.valid())
        manual.setPreferredAdjustments(patientId,selected.frequencyHz.takeIf { saveFrequency },
            selected.widthOctaves.takeIf { saveWidth })
        if(saveFrequency || _hasFrequencyConfigured.value) widgetStore.save(selected)
        if(patientId != currentPatientId) return
        if(saveFrequency) { _confirmedFreq.value=selected.frequencyHz; _hasFrequencyConfigured.value=true }
        if(saveWidth) _confirmedWidth.value=selected.widthOctaves
    }
    /** Explicit confirmation from comparison; no audio starts and the audiogram is preserved. */
    suspend fun saveComparedFrequency(patientId: Long, hz: Int) {
        require(hz in 250..12000)
        setPatient(patientId)
        patientLoad?.join()
        require(com.tinnomore.data.SessionManager(app).savedUserId.first() == patientId) { "Tu sesión cambió." }
        require(currentPatientId == patientId)
        setFrequency(hz)
        saveManualAdjustments(patientId, saveFrequency = true, saveWidth = false)
        com.tinnomore.data.NotchSettingsStore(app).setFrequency(hz)
    }
    fun markFrequencyPredicted() { _hasFrequencyConfigured.value = true }
    /** Opening the screen must not replace a live widget session with an older prediction. */
    fun applyPredictedFrequency(hz: Int) { if (!_hasFrequencyConfigured.value) setFrequency(hz) }
    fun dismissFrequencyBlock() { _blockedNoFrequency.value = false }
    fun setFrequency(hz: Int) {
        if (hz !in 125..16000) return
        if (_selectedFreq.value != hz) stop()
        _selectedFreq.value = hz; _hasFrequencyConfigured.value = true
    }
    fun setNoiseType(type: NoiseType) { if (type != _noiseType.value) { stop(); _noiseType.value = type } }
    fun setVolume(db: Float) { _volumeDb.value = db.coerceIn(-60f, 0f); TherapyPlaybackService.setVolume(app, _volumeDb.value) }
    fun setWidthOctaves(octaves: Float) {
        val clamped = octaves.coerceIn(0.1f, 3f)
        if (clamped != _widthOctaves.value) { stop(); _widthOctaves.value = clamped }
    }
    fun setNotchEnabled(enabled: Boolean) { if (enabled != _notchEnabled.value) { stop(); _notchEnabled.value = enabled } }
    fun setEarMode(mode: NotchProcessor.NotchEarMode) { if (mode != _earMode.value) { stop(); _earMode.value = mode } }
    fun play() {
        if (!_hasFrequencyConfigured.value || currentPatientId <= 0) { _blockedNoFrequency.value = true; return }
        val c = config()
        if (!c.valid()) return
        widgetStore.save(c)
        TherapyPlaybackService.play(app, c)
    }
    fun pause() { if (_isPlaying.value) TherapyPlaybackService.command(app, TherapyPlaybackService.PAUSE) }
    fun resume() { if (_isPlaying.value) TherapyPlaybackService.command(app, TherapyPlaybackService.RESUME) }
    fun stop() {
        val s = TherapyPlaybackState.state.value
        if (s.config?.patientId == currentPatientId) TherapyPlaybackService.stopForLogout(app)
        _isPlaying.value = false; _isPaused.value = false; _elapsedSeconds.value = 0; _genState.value = NotchGenState.Idle
    }
    fun loadAndPlay(freqHz: Int, width: Float = _widthOctaves.value, db: Float = _volumeDb.value, noise: NoiseType = _noiseType.value) {
        _selectedFreq.value = freqHz; _widthOctaves.value = width.coerceIn(0.1f, 3f)
        _volumeDb.value = db.coerceIn(-60f, 0f); _noiseType.value = noise; _hasFrequencyConfigured.value = true
        play()
    }
    fun recentSessions(patientId: Long): Flow<List<TherapySession>> = repo.getRecentSessions(patientId)
    fun profiles(patientId: Long): Flow<List<TherapyProfile>> = repo.getProfiles(patientId)
    fun saveCurrentAsProfile(patientId: Long, name: String, iconKey: String, colorHex: String) {
        if (patientId != currentPatientId || !_hasFrequencyConfigured.value) { _blockedNoFrequency.value = true; return }
        val c = config()
        widgetStore.save(c)
        viewModelScope.launch { repo.saveProfile(TherapyProfile(patientId = patientId, name = name, iconKey = iconKey,
            colorHex = colorHex, notchFrequency = c.frequencyHz, widthOctaves = c.widthOctaves,
            intensityDb = c.volumeDb, noiseType = c.noise.name)) }
    }
    fun updateProfile(profile: TherapyProfile, name: String, iconKey: String, colorHex: String) {
        if (profile.patientId != currentPatientId) return
        viewModelScope.launch { repo.updateProfile(profile.copy(name = name, iconKey = iconKey, colorHex = colorHex)) }
    }
    fun updateProfileWithCurrentAudio(profile: TherapyProfile, name: String, iconKey: String, colorHex: String) {
        if (profile.patientId != currentPatientId || !_hasFrequencyConfigured.value) return
        val c = config()
        widgetStore.save(c)
        viewModelScope.launch { repo.updateProfile(profile.copy(name = name, iconKey = iconKey, colorHex = colorHex,
            notchFrequency = c.frequencyHz, widthOctaves = c.widthOctaves, intensityDb = c.volumeDb, noiseType = c.noise.name)) }
    }
    fun deleteProfile(profile: TherapyProfile) { if (profile.patientId == currentPatientId) viewModelScope.launch {
        try { repo.deleteProfile(profile) } catch(e: Exception) {
            if(e is kotlinx.coroutines.CancellationException) throw e
            com.tinnomore.data.remote.ApiRuntime.instance?.status?.value=com.tinnomore.data.remote.apiMessage(e)
        }
    } }
    fun samplePlaybackWindow(sizeFrames: Int = 1024): FloatArray? =
        if (TherapyPlaybackState.state.value.config?.patientId == currentPatientId) TherapyPlaybackState.sample(sizeFrames) else null
    // ViewModel destruction intentionally does not stop background therapy.
}
