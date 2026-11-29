package com.tinnomore.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.audiometryPromptDataStore by preferencesDataStore(name = "audiometry_prompt")

/**
 * Recuerda, por paciente, si ya se le ofreció alguna vez el test de
 * audiometría guiado — para sólo sugerírselo espontáneamente la primera vez
 * que entra a la pantalla de audiometría (antes incluso de elegir un oído).
 */
class AudiometryPromptStore(private val context: Context) {

    private fun key(patientId: Long) = booleanPreferencesKey("guided_test_prompted_$patientId")

    fun hasBeenPrompted(patientId: Long): Flow<Boolean> =
        context.audiometryPromptDataStore.data.map { it[key(patientId)] ?: false }

    suspend fun markPrompted(patientId: Long) {
        context.audiometryPromptDataStore.edit { it[key(patientId)] = true }
    }
}
