package com.tinnomore.viewmodel

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.tinnomore.data.api.TinnitusApi
import com.tinnomore.data.api.TinnitusApiResult
import com.tinnomore.data.db.AppDatabase
import com.tinnomore.data.db.entity.AudiometryProfile
import com.tinnomore.data.repository.AudiometryRepository
import com.tinnomore.ml.TinnitusOfflinePredictor
import com.tinnomore.util.FrequencyPredictor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.toRequestBody

// ── Estado del análisis ML ────────────────────────────────────────────────────
sealed class ServerAnalysisState {
    object Idle    : ServerAnalysisState()
    object Loading : ServerAnalysisState()
    data class Success(val result: TinnitusApiResult) : ServerAnalysisState()
    data class Error(val message: String)             : ServerAnalysisState()
}

class AudiometryViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = AudiometryRepository(
        AppDatabase.getDatabase(application).audiometryDao()
    )

    val frequencies = FrequencyPredictor.FREQUENCIES

    private val defaultThresholds get() = frequencies.associateWith { 20 }

    // ── Oído afectado ─────────────────────────────────────────────────────────
    private val _affectedEar = MutableStateFlow<String?>(null)
    val affectedEar: StateFlow<String?> = _affectedEar.asStateFlow()

    // ── Umbrales ──────────────────────────────────────────────────────────────
    private val _thresholds = MutableStateFlow<Map<Int, Int>>(defaultThresholds)
    val thresholds: StateFlow<Map<Int, Int>> = _thresholds.asStateFlow()

    // ── Frecuencia central ML ─────────────────────────────────────────────────
    private val _mlPredictedFc = MutableStateFlow<Int?>(null)
    val predictedFc: StateFlow<Int?> = _mlPredictedFc.asStateFlow()

    // ── Estados auxiliares ────────────────────────────────────────────────────
    private val _savedProfile = MutableStateFlow<AudiometryProfile?>(null)
    val savedProfile: StateFlow<AudiometryProfile?> = _savedProfile.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private val _serverState = MutableStateFlow<ServerAnalysisState>(ServerAnalysisState.Idle)
    val serverState: StateFlow<ServerAnalysisState> = _serverState.asStateFlow()

    // ── Estado de análisis por imagen ─────────────────────────────────────────
    private val _imageAnalysisState = MutableStateFlow<ServerAnalysisState>(ServerAnalysisState.Idle)
    val imageAnalysisState: StateFlow<ServerAnalysisState> = _imageAnalysisState.asStateFlow()

    /** URI de la imagen seleccionada/tomada (para mostrar preview) */
    private val _selectedImageUri = MutableStateFlow<Uri?>(null)
    val selectedImageUri: StateFlow<Uri?> = _selectedImageUri.asStateFlow()

    // ── Compatibilidad ────────────────────────────────────────────────────────
    val left : StateFlow<Map<Int, Int>> get() = _thresholds
    val right: StateFlow<Map<Int, Int>> get() = _thresholds

    // ─── Selección de oído ────────────────────────────────────────────────────

    fun selectEar(ear: String?) {
        imageJob?.cancel()
        _importPreview.value=null
        _imageAnalysisState.value=ServerAnalysisState.Idle
        _affectedEar.value = ear
    }

    // ─── Edición de umbrales ──────────────────────────────────────────────────

    fun setThreshold(freq: Int, db: Int) {
        _thresholds.value = _thresholds.value.toMutableMap().also { it[freq] = db }
    }

    fun setLeftThreshold(freq: Int, db: Int)  = setThreshold(freq, db)
    fun setRightThreshold(freq: Int, db: Int) = setThreshold(freq, db)

    // ─── URI de imagen ────────────────────────────────────────────────────────

    fun setSelectedImage(uri: Uri?) {
        imageJob?.cancel()
        _importPreview.value=null
        _selectedImageUri.value = uri
        _imageAnalysisState.value = ServerAnalysisState.Idle
    }

    // ─── Guardar y analizar con valores numéricos ─────────────────────────────

    private val _savedEvent = MutableStateFlow<AudiometryProfile?>(null)
    val savedEvent = _savedEvent.asStateFlow()
    fun consumeSavedEvent() { _savedEvent.value = null }
    private val _importPreview = MutableStateFlow<com.tinnomore.sprint3.ImportedAudiogram?>(null)
    val importPreview = _importPreview.asStateFlow()
    private var saveJob: kotlinx.coroutines.Job? = null
    private var imageJob: kotlinx.coroutines.Job? = null
    private var loadJob: kotlinx.coroutines.Job? = null
    private var loadedPatient: Long? = null

    fun saveAndPredict(patientId: Long) {
        if(saveJob?.isActive == true) return
        val ear = _affectedEar.value
        if(ear !in listOf("LEFT","RIGHT")) { _message.value="Selecciona el oído."; return }
        val data = _thresholds.value.toMap()
        if(frequencies.any { data[it] !in -10..120 }) { _message.value="Completa todos los umbrales entre -10 y 120 dB."; return }
        saveJob=viewModelScope.launch {
            _serverState.value=ServerAnalysisState.Loading
            try {
                val session=com.tinnomore.data.SessionManager(getApplication())
                require(session.savedUserId.first()==patientId) { "Tu sesión cambió. Vuelve a ingresar." }
                val values=data.mapValues{it.value.toFloat()}.toMutableMap()
                values.putIfAbsent(3000,((data[2000]!!+data[4000]!!)/2f))
                values.putIfAbsent(6000,((data[4000]!!+data[8000]!!)/2f))
                val result=withContext(Dispatchers.Default) { TinnitusOfflinePredictor.predict(getApplication(),values) }
                val fc=if(result.tinnitus) result.central_freq_hz else null
                require(session.savedUserId.first()==patientId) { "Tu sesión cambió. Vuelve a ingresar." }
                val encoded=FrequencyPredictor.serializeChannelData(data)
                val profile=AudiometryProfile(patientId=patientId,affectedEar=ear!!,channelData=encoded,
                    leftChannelData=if(ear=="LEFT")encoded else "",rightChannelData=if(ear=="RIGHT")encoded else "",
                    mlPredictedFc=fc,predictedFc=fc?:4000)
                val saved=profile.copy(id=repository.saveProfile(profile))
                _savedProfile.value=saved;_mlPredictedFc.value=fc;_savedEvent.value=saved
                _serverState.value=ServerAnalysisState.Success(result)
                _message.value="Audiometría guardada en este teléfono. Revisa el resultado orientativo."
            } catch(e:kotlinx.coroutines.CancellationException){throw e}
            catch(e:Exception){_serverState.value=ServerAnalysisState.Error(com.tinnomore.data.remote.apiMessage(e))}
        }
    }

    fun analyzeImageAudiogram(context: Context, imageUri: Uri, patientId: Long, calibration: com.tinnomore.sprint3.AudiogramCalibration? = null) {
        imageJob?.cancel()
        val ear=_affectedEar.value ?: return
        _importPreview.value=null
        imageJob=viewModelScope.launch {
            _imageAnalysisState.value=ServerAnalysisState.Loading
            try {
                val session=com.tinnomore.data.SessionManager(getApplication())
                require(session.savedUserId.first()==patientId) { "Tu sesión cambió. Vuelve a ingresar." }
                val result=com.tinnomore.sprint3.AudiogramImporter.read(context.applicationContext,imageUri,ear,calibration)
                require(session.savedUserId.first()==patientId) { "Tu sesión cambió. Vuelve a ingresar." }
                if(_selectedImageUri.value==imageUri && _affectedEar.value==ear) _importPreview.value=result
                _imageAnalysisState.value=ServerAnalysisState.Idle
            }catch(e:kotlinx.coroutines.CancellationException){throw e}
            catch(e:Exception){_imageAnalysisState.value=ServerAnalysisState.Error(e.message?:"No se pudo leer la imagen. Usa una fotografía más clara.")}
        }
    }
    fun dismissImport() { _importPreview.value=null }
    fun confirmImport(values:Map<Int,Int>) {
        val preview=_importPreview.value ?: return
        require(preview.ear==_affectedEar.value && values.keys==frequencies.toSet() && values.values.all{it in -10..120})
        _thresholds.value=values
        _importPreview.value=null
        _message.value="Valores revisados. Pulsa Guardar audiometría para confirmar el registro."
    }

    fun loadLatestProfile(patientId: Long) {
        loadJob?.cancel()
        imageJob?.cancel()
        saveJob?.cancel()
        loadedPatient=patientId
        _selectedImageUri.value=null
        _imageAnalysisState.value=ServerAnalysisState.Idle
        _serverState.value=ServerAnalysisState.Idle
        _message.value=null
        _savedProfile.value=null
        _savedEvent.value=null
        _mlPredictedFc.value=null
        _thresholds.value=defaultThresholds
        _affectedEar.value=null
        _importPreview.value=null
        loadJob=viewModelScope.launch {
            val profile = repository.getLatestForPatient(patientId) ?: return@launch
            if(loadedPatient != patientId) return@launch
            _savedProfile.value = profile
            _affectedEar.value  = profile.affectedEar.ifBlank { "LEFT" }
            _mlPredictedFc.value = profile.mlPredictedFc

            val channelStr = profile.channelData.ifBlank {
                if (profile.affectedEar == "RIGHT") profile.rightChannelData
                else profile.leftChannelData
            }
            _thresholds.value = FrequencyPredictor.parseChannelData(channelStr)
                .ifEmpty { defaultThresholds }
        }
    }

    fun clearMessage()          { _message.value = null }
    fun clearServerState()      { _serverState.value = ServerAnalysisState.Idle }
    fun clearImageAnalysisState() { _imageAnalysisState.value = ServerAnalysisState.Idle }
}
