package com.tinnomore.viewmodel

import android.app.Application
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.tinnomore.data.api.HeadphoneEqApi
import com.tinnomore.data.api.HeadphoneEqResult
import com.tinnomore.data.api.HeadphoneListResult
import com.tinnomore.data.api.HeadphonePreset
import com.tinnomore.util.AudiometryNoiseGenerator
import com.tinnomore.util.FrequencyPredictor
import com.tinnomore.util.HeadphoneEqEffect
import com.tinnomore.util.ParametricEqProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Pasos del flujo de audiometría autoadministrada (ver especificación de producto). */
enum class AudiometryTestStep {
    CALIBRATION,     // Paso 1a: entorno silencioso + auriculares conectados
    EQ_CALIBRATION,  // Paso 1b: detección/elección del modelo y ecualización
    RISK_WARNING,    // Paso 2a: advertencia de riesgo auditivo + checkbox
    INSTRUCTIONS,    // Paso 2b: explicación del procedimiento
    TESTING,         // Paso 2c: prueba por frecuencia/nivel
    RESULTS          // Paso 3: vista previa del audiograma + guardar
}

/** Estado de la búsqueda/selección del perfil de ecualización del auricular. */
sealed class EqSelectionState {
    object Idle : EqSelectionState()
    object Loading : EqSelectionState()
    data class Applied(val profile: ParametricEqProfile, val isPreset: Boolean) : EqSelectionState()
    data class NotFound(val query: String) : EqSelectionState()
    data class Error(val message: String) : EqSelectionState()
}

class AudiometryTestViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application

    companion object {
        /**
         * Niveles de prueba en dB, en el orden en que se especifican para el
         * procedimiento: se parte de -5 dB y se sube de a poco hasta 80 dB,
         * que es el tope de la prueba (ver AudiometryNoiseGenerator por la
         * nota sobre calibración física pendiente).
         */
        val LEVELS_DB = listOf(-5, 0, 5, 10, 15, 20, 30, 40, 50, 60, 70, 80)
    }

    val frequencies: List<Int> = FrequencyPredictor.FREQUENCIES

    // ── Paso actual ─────────────────────────────────────────────────────────
    private val _step = MutableStateFlow(AudiometryTestStep.CALIBRATION)
    val step: StateFlow<AudiometryTestStep> = _step.asStateFlow()

    // ── Paso 1a: auriculares ──────────────────────────────────────────────────
    private val _headphonesConnected = MutableStateFlow(false)
    val headphonesConnected: StateFlow<Boolean> = _headphonesConnected.asStateFlow()

    /** Nombre de modelo detectado automáticamente (si el sistema lo reporta), o null. */
    private val _detectedHeadphoneName = MutableStateFlow<String?>(null)
    val detectedHeadphoneName: StateFlow<String?> = _detectedHeadphoneName.asStateFlow()

    // ── Paso 1b: ecualización por auricular ──────────────────────────────────
    private val _eqState = MutableStateFlow<EqSelectionState>(EqSelectionState.Idle)
    val eqState: StateFlow<EqSelectionState> = _eqState.asStateFlow()

    /** true si el usuario ya descartó el modelo detectado y quiere buscar manualmente. */
    private val _manualSearchMode = MutableStateFlow(false)
    val manualSearchMode: StateFlow<Boolean> = _manualSearchMode.asStateFlow()

    /** Listado completo de auriculares soportados (para filtrar en el propio dispositivo mientras se escribe). */
    private val _headphoneModels = MutableStateFlow<List<String>>(emptyList())
    val headphoneModels: StateFlow<List<String>> = _headphoneModels.asStateFlow()

    private val _modelsLoading = MutableStateFlow(false)
    val modelsLoading: StateFlow<Boolean> = _modelsLoading.asStateFlow()

    private val _modelsError = MutableStateFlow<String?>(null)
    val modelsError: StateFlow<String?> = _modelsError.asStateFlow()

    /** Perfil de EQ activo para compensar el auricular durante la prueba (null = sin ecualizar). */
    private var activeEqProfile: ParametricEqProfile? = null

    // ── Paso 2a: advertencia de riesgo ───────────────────────────────────────
    private val _riskAcknowledged = MutableStateFlow(false)
    val riskAcknowledged: StateFlow<Boolean> = _riskAcknowledged.asStateFlow()

    // ── Paso 2c: progreso de la prueba ───────────────────────────────────────
    private val _currentFreqIndex = MutableStateFlow(0)
    val currentFreqIndex: StateFlow<Int> = _currentFreqIndex.asStateFlow()

    private val _currentLevelIndex = MutableStateFlow(0)
    val currentLevelIndex: StateFlow<Int> = _currentLevelIndex.asStateFlow()

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    /** true cuando ya sonó al menos una vez el nivel actual (habilita respuesta) */
    private val _canRespond = MutableStateFlow(false)
    val canRespond: StateFlow<Boolean> = _canRespond.asStateFlow()

    private val _thresholds = MutableStateFlow<Map<Int, Int>>(emptyMap())
    val thresholds: StateFlow<Map<Int, Int>> = _thresholds.asStateFlow()

    /** Frecuencias en las que el usuario no llegó a oír ni siquiera el nivel máximo (80 dB). */
    private val _noResponseFreqs = MutableStateFlow<Set<Int>>(emptySet())
    val noResponseFreqs: StateFlow<Set<Int>> = _noResponseFreqs.asStateFlow()

    val currentFrequency: Int get() = frequencies[_currentFreqIndex.value.coerceIn(0, frequencies.lastIndex)]
    val currentLevel: Int get() = LEVELS_DB[_currentLevelIndex.value.coerceIn(0, LEVELS_DB.lastIndex)]

    // ── Internals de audio ────────────────────────────────────────────────
    private var audioTrack: AudioTrack? = null
    private var playJob: Job? = null
    private var deviceCallback: AudioDeviceCallback? = null

    /**
     * Sesión de audio compartida por todos los AudioTrack de la prueba,
     * necesaria para que HeadphoneEqEffect (un efecto atado a una sesión,
     * no a un buffer puntual) equalice cada ráfaga que se reproduce.
     * 0 = ninguna sesión activa.
     */
    private var testSessionId: Int = 0

    init {
        registerHeadphoneWatcher()
    }

    // ─── Paso 1: detección de auriculares ─────────────────────────────────

    private fun registerHeadphoneWatcher() {
        val am = app.getSystemService(AudioManager::class.java) ?: return
        refreshHeadphoneState(am)

        val callback = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
                refreshHeadphoneState(am)
            }
            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
                refreshHeadphoneState(am)
            }
        }
        am.registerAudioDeviceCallback(callback, null)
        deviceCallback = callback
    }

    private fun refreshHeadphoneState(am: AudioManager) {
        val headphoneTypes = setOf(
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_HEARING_AID
        )
        val devices = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .filter { it.type in headphoneTypes }
        _headphonesConnected.value = devices.isNotEmpty()

        // El nombre de producto que reporta el sistema no siempre coincide
        // exactamente con la nomenclatura de AutoEq/la API de ecualización,
        // pero sirve como punto de partida razonable para confirmar o
        // corregir manualmente en el paso de ecualización.
        val reportedName = devices
            .mapNotNull { it.productName?.toString()?.trim() }
            .firstOrNull { it.isNotBlank() && !it.equals("Unknown", ignoreCase = true) }
        _detectedHeadphoneName.value = reportedName
    }

    // ─── Paso 1b: ecualización por auricular ───────────────────────────────

    /** El usuario confirma que el modelo detectado automáticamente es correcto. */
    fun confirmDetectedHeadphone() {
        val name = _detectedHeadphoneName.value ?: return
        lookupEq(name)
    }

    /** El usuario quiere escribir el modelo a mano en vez de usar el detectado. */
    fun startManualSearch() {
        _manualSearchMode.value = true
        _eqState.value = EqSelectionState.Idle
        loadHeadphoneModelsIfNeeded()
    }

    /**
     * Trae el listado completo de auriculares (https://api.tinnomore.xyz/auriculares)
     * una sola vez, para que la búsqueda manual pueda filtrar localmente en
     * cada tecla en vez de golpear la red por cada carácter tipeado.
     */
    private fun loadHeadphoneModelsIfNeeded() {
        if (_headphoneModels.value.isNotEmpty() || _modelsLoading.value) return
        viewModelScope.launch {
            _modelsLoading.value = true
            _modelsError.value = null
            when (val result = HeadphoneEqApi.listAll()) {
                is HeadphoneListResult.Success -> _headphoneModels.value = result.models
                is HeadphoneListResult.Error -> _modelsError.value = result.message
            }
            _modelsLoading.value = false
        }
    }

    /** Última consulta hecha a la API, para poder reintentarla sin que el usuario deba retipearla. */
    private var lastEqQuery: String? = null

    /** Busca un modelo (detectado o escrito a mano) contra la API de ecualización. */
    fun lookupEq(query: String) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return
        lastEqQuery = trimmed
        _eqState.value = EqSelectionState.Loading
        viewModelScope.launch {
            when (val result = HeadphoneEqApi.lookup(trimmed)) {
                is HeadphoneEqResult.Found -> {
                    activeEqProfile = result.profile
                    _eqState.value = EqSelectionState.Applied(result.profile, isPreset = false)
                }
                is HeadphoneEqResult.NotFound -> {
                    _eqState.value = EqSelectionState.NotFound(trimmed)
                }
                is HeadphoneEqResult.Error -> {
                    _eqState.value = EqSelectionState.Error(result.message)
                }
            }
        }
    }

    /** Repite la última búsqueda (después de un error de red, por ejemplo). */
    fun retryLastEqLookup() {
        lastEqQuery?.let { lookupEq(it) }
    }

    /** El usuario elige uno de los 3 preajustes básicos (in-ear / on-ear / over-ear). */
    fun applyPreset(preset: HeadphonePreset) {
        val profile = preset.toProfile()
        activeEqProfile = profile
        _eqState.value = EqSelectionState.Applied(profile, isPreset = true)
    }

    /** Descarta el perfil de EQ elegido para volver a intentar (cambiar de modelo/preajuste). */
    fun resetEqSelection() {
        activeEqProfile = null
        _eqState.value = EqSelectionState.Idle
    }

    fun proceedFromEqCalibration() {
        if (_eqState.value is EqSelectionState.Applied) {
            _step.value = AudiometryTestStep.RISK_WARNING
        }
    }

    // ─── Navegación entre pasos ────────────────────────────────────────────

    fun proceedFromCalibration() {
        if (_headphonesConnected.value) {
            _step.value = AudiometryTestStep.EQ_CALIBRATION
            // Precargamos el listado en segundo plano: si el modelo detectado
            // se rechaza, la búsqueda manual ya tiene los datos listos.
            loadHeadphoneModelsIfNeeded()
        }
    }

    fun setRiskAcknowledged(checked: Boolean) {
        _riskAcknowledged.value = checked
    }

    fun proceedFromRiskWarning() {
        if (_riskAcknowledged.value) _step.value = AudiometryTestStep.INSTRUCTIONS
    }

    fun startTesting() {
        _currentFreqIndex.value = 0
        _currentLevelIndex.value = 0
        _thresholds.value = emptyMap()
        _noResponseFreqs.value = emptySet()
        _canRespond.value = false
        activateHeadphoneEq()
        _step.value = AudiometryTestStep.TESTING
    }

    /**
     * Activa la compensación por auricular elegida en la calibración como un
     * efecto de audio del sistema (ver HeadphoneEqEffect), atado a una
     * sesión de audio nueva que todos los AudioTrack de la prueba compartirán
     * (ver playBuffer). Se llama justo al empezar la prueba en sí, no antes.
     */
    private fun activateHeadphoneEq() {
        val profile = activeEqProfile ?: return
        val am = app.getSystemService(AudioManager::class.java) ?: return
        val sessionId = am.generateAudioSessionId()
        testSessionId = sessionId
        HeadphoneEqEffect.applyEq(profile, sessionId)
    }

    /** Apaga y libera el efecto de ecualización del sistema (fin de la prueba, salida o reinicio). */
    private fun deactivateHeadphoneEq() {
        HeadphoneEqEffect.release()
        testSessionId = 0
    }

    /** Sale de la prueba a mitad de camino: corta cualquier sonido y apaga la ecualización. */
    fun exitTest() {
        stopPlayback()
        deactivateHeadphoneEq()
    }

    fun restart() {
        stopPlayback()
        deactivateHeadphoneEq()
        _riskAcknowledged.value = false
        _currentFreqIndex.value = 0
        _currentLevelIndex.value = 0
        _thresholds.value = emptyMap()
        _noResponseFreqs.value = emptySet()
        _canRespond.value = false
        _manualSearchMode.value = false
        _eqState.value = EqSelectionState.Idle
        activeEqProfile = null
        lastEqQuery = null
        _step.value = AudiometryTestStep.CALIBRATION
    }

    // ─── Paso 2c: reproducción y respuestas ────────────────────────────────

    fun playCurrentTone() {
        if (_isPlaying.value) return
        val freq = currentFrequency
        val level = currentLevel
        _canRespond.value = false
        viewModelScope.launch(Dispatchers.Default) {
            try {
                val buf = AudiometryNoiseGenerator.generateBurst(app, freq, level)
                withContext(Dispatchers.Main) { playBuffer(buf) }
            } catch (_: Exception) {
                withContext(Dispatchers.Main) {
                    _isPlaying.value = false
                    _canRespond.value = true
                }
            }
        }
    }

    /** El usuario pide escuchar el mismo nivel/frecuencia otra vez. */
    fun onReplay() {
        if (_isPlaying.value) return
        playCurrentTone()
    }

    /** El usuario dice que sí oyó el sonido: se registra el umbral y se pasa a la siguiente frecuencia. */
    fun onHeard() {
        if (_isPlaying.value) return
        recordThreshold(currentFrequency, currentLevel)
        advanceToNextFrequency()
    }

    /**
     * El usuario dice que no oyó el sonido: sube un escalón de nivel, salvo
     * que ya estuviera en el máximo (80 dB) — en ese caso se registra la
     * frecuencia como "sin respuesta" y se avanza a la siguiente, empezando
     * de nuevo en -5 dB.
     */
    fun onNotHeard() {
        if (_isPlaying.value) return
        val isMaxLevel = _currentLevelIndex.value >= LEVELS_DB.lastIndex
        if (isMaxLevel) {
            _noResponseFreqs.value = _noResponseFreqs.value + currentFrequency
            recordThreshold(currentFrequency, currentLevel)
            advanceToNextFrequency()
        } else {
            _currentLevelIndex.value += 1
            _canRespond.value = false
            playCurrentTone()
        }
    }

    /** true si hay algo a lo que retroceder (un nivel más bajo o una frecuencia anterior). */
    val canGoBack: Boolean
        get() = _currentLevelIndex.value > 0 || _currentFreqIndex.value > 0

    /**
     * Permite al usuario rehacer la prueba: si ya subió de nivel en la
     * frecuencia actual, vuelve un escalón más abajo; si está en el primer
     * nivel, retrocede a la frecuencia anterior (descartando el umbral que
     * se le había registrado) para repetirla desde -5 dB.
     */
    fun goBack() {
        if (_isPlaying.value) return
        if (_currentLevelIndex.value > 0) {
            _currentLevelIndex.value -= 1
            _canRespond.value = false
            playCurrentTone()
        } else if (_currentFreqIndex.value > 0) {
            val prevIndex = _currentFreqIndex.value - 1
            val prevFreq = frequencies[prevIndex]
            _thresholds.value = _thresholds.value - prevFreq
            _noResponseFreqs.value = _noResponseFreqs.value - prevFreq
            _currentFreqIndex.value = prevIndex
            _currentLevelIndex.value = 0
            _canRespond.value = false
            playCurrentTone()
        }
    }

    private fun recordThreshold(freq: Int, level: Int) {
        _thresholds.value = _thresholds.value.toMutableMap().also { it[freq] = level }
    }

    private fun advanceToNextFrequency() {
        stopPlayback()
        val nextIndex = _currentFreqIndex.value + 1
        if (nextIndex >= frequencies.size) {
            deactivateHeadphoneEq()
            _step.value = AudiometryTestStep.RESULTS
        } else {
            _currentFreqIndex.value = nextIndex
            _currentLevelIndex.value = 0
            _canRespond.value = false
            playCurrentTone()
        }
    }

    // ─── Manejo de AudioTrack (ráfaga única de ~3 s, MODE_STATIC) ──────────

    private fun playBuffer(buf: ShortArray) {
        stopPlayback()
        try {
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(AudiometryNoiseGenerator.SAMPLE_RATE)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .build()
                )
                .setBufferSizeInBytes(buf.size * 2)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .also { builder ->
                    // Todas las ráfagas de la prueba comparten la misma sesión
                    // de audio para que HeadphoneEqEffect (atado a esa sesión)
                    // equalice también este AudioTrack.
                    if (testSessionId != 0) builder.setSessionId(testSessionId)
                }
                .build()

            track.write(buf, 0, buf.size)
            track.play()
            audioTrack = track
            _isPlaying.value = true

            playJob = viewModelScope.launch {
                delay(AudiometryNoiseGenerator.DURATION_MS)
                _isPlaying.value = false
                _canRespond.value = true
            }
        } catch (_: Exception) {
            _isPlaying.value = false
            _canRespond.value = true
        }
    }

    private fun stopPlayback() {
        playJob?.cancel()
        playJob = null
        try {
            audioTrack?.pause()
            audioTrack?.flush()
            audioTrack?.release()
        } catch (_: Exception) {
        }
        audioTrack = null
        _isPlaying.value = false
    }

    override fun onCleared() {
        super.onCleared()
        stopPlayback()
        deactivateHeadphoneEq()
        deviceCallback?.let {
            val am = app.getSystemService(AudioManager::class.java)
            try { am?.unregisterAudioDeviceCallback(it) } catch (_: Exception) {}
        }
    }
}
