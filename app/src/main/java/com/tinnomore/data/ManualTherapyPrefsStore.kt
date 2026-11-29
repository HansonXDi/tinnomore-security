package com.tinnomore.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.manualTherapyDataStore by preferencesDataStore(name = "manual_therapy_settings")

/**
 * HU-08 CA3/CA6: persiste localmente, por paciente, la frecuencia central y el
 * ancho que el paciente confirma a mano con el botón "Confirmar ajuste".
 *
 * Es un valor DISTINTO de la última predicción ML ([com.tinnomore.viewmodel.AudiometryViewModel.predictedFc],
 * HU-04 CA5/CA6): ese representa "lo último que dijo el modelo", esto
 * representa "lo último que el propio paciente confirmó a mano". HU-08 CA4/CA7
 * piden volver a la predicción ML al desactivar el ajuste manual — por eso
 * conviene mantenerlos separados en vez de pisar el mismo campo.
 *
 * Sigue el mismo patrón que [NotchSettingsStore] (DataStore Preferences), solo
 * que con clave dinámica por patientId ya que cada paciente tiene su propia
 * preferencia.
 */
class ManualTherapyPrefsStore(private val context: Context) {

    private object Keys {
        fun freq(patientId: Long)  = intPreferencesKey("manual_freq_hz_$patientId")
        fun width(patientId: Long) = floatPreferencesKey("manual_width_oct_$patientId")
    }

    /** null = el paciente nunca confirmó una frecuencia manual para este perfil. */
    fun preferredFreqHz(patientId: Long): Flow<Int?> =
        context.manualTherapyDataStore.data.map { it[Keys.freq(patientId)] }

    /** null = el paciente nunca confirmó un ancho manual para este perfil. */
    fun preferredWidthOctaves(patientId: Long): Flow<Float?> =
        context.manualTherapyDataStore.data.map { it[Keys.width(patientId)] }

    suspend fun setPreferredFreqHz(patientId: Long, hz: Int) {
        context.manualTherapyDataStore.edit { it[Keys.freq(patientId)] = hz }
    }

    suspend fun setPreferredWidthOctaves(patientId: Long, octaves: Float) {
        context.manualTherapyDataStore.edit { it[Keys.width(patientId)] = octaves }
    }

    suspend fun setPreferredAdjustments(patientId: Long, hz: Int?, octaves: Float?) {
        context.manualTherapyDataStore.edit {
            hz?.let { value -> it[Keys.freq(patientId)] = value }
            octaves?.let { value -> it[Keys.width(patientId)] = value }
        }
    }
}
