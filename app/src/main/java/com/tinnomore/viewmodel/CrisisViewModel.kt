package com.tinnomore.viewmodel

import android.annotation.SuppressLint
import android.app.Application
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.tinnomore.data.db.AppDatabase
import com.tinnomore.data.db.entity.CrisisRecord
import com.tinnomore.data.repository.CrisisRepository
import com.tinnomore.util.SoundLevelMeter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.io.RandomAccessFile

// ─── Estado de la pantalla de crisis ────────────────────────────────────────
enum class CrisisState {
    IDLE,          // esperando que el usuario pulse el botón
    RECORDING,     // grabando audio (10 segundos)
    ANALYZING,     // procesando el archivo grabado
    SAFE,          // ambiente dentro del rango seguro (0-85 dB)
    DANGEROUS,     // ambiente peligroso (> 85 dB)
    NO_PERMISSION  // sin permiso de micrófono
}

data class CrisisResult(
    val decibels: Float,            // 0.5.13: nivel equivalente (Leq) en dB(A) aproximados
    val isSafe: Boolean,
    val therapyIntensity: Float?,   // intensidad modificada si el ambiente es peligroso
    val message: String,
    val maxDecibels: Float = decibels, // máximo de bloques de 125 ms, dB(A) aproximados
    val saturated: Boolean = false     // el micrófono llegó a su tope: el nivel real puede ser mayor
)

/**
 * ViewModel que implementa HU-01 (botón de crisis + grabación 10 s)
 * y HU-02 (análisis de decibelios → modificación de terapia).
 *
 * Criterios cubiertos:
 *  HU-01-1: al pulsar Crisis → graba con micrófono durante 10 segundos
 *  HU-01-2: sin permiso → estado NO_PERMISSION con mensaje
 *  HU-01-3: guarda el archivo de audio localmente al finalizar
 *  HU-02-1: detecta nuevo archivo y analiza decibelios
 *  HU-02-2: decibelios fuera de rango seguro → modifica intensidad + advertencia
 *  HU-02-3: decibelios en rango seguro → muestra terapias sin modificar
 */
class CrisisViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = CrisisRepository(
        AppDatabase.getDatabase(application).crisisRecordDao()
    )

    private val _state = MutableStateFlow(CrisisState.IDLE)
    val state: StateFlow<CrisisState> = _state.asStateFlow()

    private val _result = MutableStateFlow<CrisisResult?>(null)
    val result: StateFlow<CrisisResult?> = _result.asStateFlow()

    private val _progress = MutableStateFlow(0f)   // 0.0 → 1.0
    val progress: StateFlow<Float> = _progress.asStateFlow()

    private val _elapsedSeconds = MutableStateFlow(0)
    val elapsedSeconds: StateFlow<Int> = _elapsedSeconds.asStateFlow()

    @Volatile private var audioRecord: AudioRecord? = null
    private var audioFile: File? = null
    private var recordingJob: Job? = null

    companion object {
        const val RECORDING_DURATION_MS = 10_000L
        const val SAMPLE_RATE = 44_100       // tasa que el CDD exige a todos los teléfonos
        const val WARM_UP_MS = 300
        const val SAFE_DB_THRESHOLD = 85f   // rango seguro definido en el documento: 0-100 dB,
                                             // pero > 85 dB requiere protección auditiva
    }

    // ─── HU-01 ──────────────────────────────────────────────────────────────

    /**
     * Inicia la grabación (llamar sólo cuando el permiso ya fue concedido).
     *
     * 0.5.13: PCM de 16 bits con AudioRecord (fuente VOICE_RECOGNITION, sin control automático de
     * ganancia) y nivel equivalente ponderado A; antes era el pico de MediaRecorder.maxAmplitude.
     * El audio se guarda como WAV (HU-01-3).
     */
    @SuppressLint("MissingPermission")
    fun startRecording(patientId: Long, filesDir: File) {
        _state.value = CrisisState.RECORDING
        _progress.value = 0f
        _elapsedSeconds.value = 0
        val file = File(filesDir, "crisis_${System.currentTimeMillis()}.wav").also { audioFile = it }

        recordingJob = viewModelScope.launch {
            val meter = try {
                withContext(Dispatchers.IO) { record(file) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                // HU-01-2: sin permiso o micrófono ocupado por otra app
                null
            } finally {
                releaseRecorder()
            }
            if (meter == null) { _state.value = CrisisState.NO_PERMISSION; return@launch }
            _progress.value = 1f
            analyzeAndSave(patientId, meter)
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun record(file: File): SoundLevelMeter? = kotlinx.coroutines.coroutineScope {
        val rate = SAMPLE_RATE
        val minBuffer = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minBuffer <= 0) return@coroutineScope null
        val recorder = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, rate,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuffer, rate / 5 * 2))
        if (recorder.state != AudioRecord.STATE_INITIALIZED) { recorder.release(); return@coroutineScope null }
        audioRecord = recorder
        val meter = SoundLevelMeter(rate)
        val buffer = ShortArray(rate / 20)                       // 50 ms
        val total = (rate * RECORDING_DURATION_MS / 1000).toInt()
        val warmUp = rate * WARM_UP_MS / 1000                    // se descarta el arranque del micrófono
        var read = 0
        RandomAccessFile(file, "rw").use { out ->
            out.setLength(0); out.write(ByteArray(44))           // cabecera WAV, se completa al final
            recorder.startRecording()
            if (recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) return@coroutineScope null
            val bytes = java.nio.ByteBuffer.allocate(buffer.size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            while (isActive && read < total + warmUp) {
                val n = recorder.read(buffer, 0, buffer.size)
                if (n < 0) return@coroutineScope null
                if (n == 0) continue
                val skip = (warmUp - read).coerceIn(0, n)
                if (skip < n) {
                    val chunk = if (skip == 0) buffer else buffer.copyOfRange(skip, n)
                    val count = n - skip
                    meter.process(chunk, count)
                    bytes.clear(); for (k in 0 until count) bytes.putShort(chunk[k]); out.write(bytes.array(), 0, count * 2)
                }
                read += n
                val recorded = (read - warmUp).coerceAtLeast(0)
                _progress.value = recorded.toFloat() / total
                _elapsedSeconds.value = recorded / rate
            }
            recorder.stop()
            writeWavHeader(out, rate, (out.length() - 44).toInt())
        }
        meter
    }

    private fun writeWavHeader(out: RandomAccessFile, rate: Int, dataBytes: Int) {
        val h = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        h.put("RIFF".toByteArray()); h.putInt(36 + dataBytes); h.put("WAVE".toByteArray())
        h.put("fmt ".toByteArray()); h.putInt(16); h.putShort(1); h.putShort(1); h.putInt(rate); h.putInt(rate * 2)
        h.putShort(2); h.putShort(16); h.put("data".toByteArray()); h.putInt(dataBytes)
        out.seek(0); out.write(h.array())
    }

    /** Llama cuando el sistema niega el permiso RECORD_AUDIO. */
    fun onPermissionDenied() {
        _state.value = CrisisState.NO_PERMISSION
    }

    // ─── HU-02 ──────────────────────────────────────────────────────────────

    private suspend fun analyzeAndSave(patientId: Long, meter: SoundLevelMeter) {
        _state.value = CrisisState.ANALYZING

        // Nivel equivalente de los 10 s (energía promedio), ponderado A. Es lo que se compara con
        // el límite de 85 dB(A): un golpe aislado sube el máximo, pero no vuelve peligroso el ambiente.
        val decibels = meter.leq()
        val maxDecibels = meter.lmax()
        val saturated = meter.saturated

        val isSafe = decibels <= SAFE_DB_THRESHOLD

        val therapyIntensity: Float?
        val message: String

        if (isSafe) {
            // HU-02-3: ambiente seguro
            therapyIntensity = null
            message = "El ruido del ambiente no es dañino para tus oídos " +
                    "(promedio de ${decibels.toInt()} dB(A))."
            _state.value = CrisisState.SAFE
        } else {
            // HU-02-2: decibelios fuera del rango seguro → modificar intensidad
            // La intensidad extra escala linealmente entre 0.1 y 1.0
            // según cuánto supere el umbral (máximo razonable +35 dB)
            therapyIntensity = ((decibels - SAFE_DB_THRESHOLD) / 35f).coerceIn(0.1f, 1.0f)
            message = "El ruido ambiental promedio (${decibels.toInt()} dB(A)) " +
                    "puede dañar tus oídos si te expones por un rato largo. " +
                    "Se recomienda alejarte del ruido o usar protectores de oído."
            _state.value = CrisisState.DANGEROUS
        }

        _result.value = CrisisResult(decibels, isSafe, therapyIntensity, message, maxDecibels, saturated)

        // Persistir registro de crisis
        repository.saveCrisisRecord(
            CrisisRecord(
                patientId = patientId,
                audioFilePath = audioFile?.absolutePath,
                maxDecibels = decibels,
                therapyModified = !isSafe,
                modifiedIntensity = therapyIntensity
            )
        )
    }

    // ─── Helpers ────────────────────────────────────────────────────────────

    fun reset() {
        recordingJob?.cancel()
        releaseRecorder()
        _state.value = CrisisState.IDLE
        _result.value = null
        _progress.value = 0f
        _elapsedSeconds.value = 0
    }

    private fun releaseRecorder() {
        val r = audioRecord ?: return
        audioRecord = null
        try { if (r.recordingState == AudioRecord.RECORDSTATE_RECORDING) r.stop() } catch (_: Exception) {}
        try { r.release() } catch (_: Exception) {}
    }

    override fun onCleared() {
        super.onCleared()
        recordingJob?.cancel()
        releaseRecorder()
    }
}
