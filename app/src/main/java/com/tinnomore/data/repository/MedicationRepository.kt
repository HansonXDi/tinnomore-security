package com.tinnomore.data.repository

import com.tinnomore.data.db.dao.MedicationDao
import com.tinnomore.data.db.entity.MedicationEntry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.withLock
import androidx.room.withTransaction

class MedicationRepository(private val dao: MedicationDao) {

    fun getMedicationsForPatient(patientId: Long): Flow<List<MedicationEntry>> =
        dao.getMedicationsForPatient(patientId)

    fun getMedicationsForPatientBetween(patientId: Long, from: Long, to: Long): Flow<List<MedicationEntry>> =
        dao.getMedicationsForPatientBetween(patientId, from, to)

    suspend fun addMedication(medication: MedicationEntry): Long = dao.insert(medication).also { com.tinnomore.data.remote.ApiSyncWorker.changed() }

    suspend fun updateMedication(medication: MedicationEntry) = dao.update(medication).also { com.tinnomore.data.remote.ApiSyncWorker.changed() }

    suspend fun deleteMedication(medication: MedicationEntry): Int {
        val api=com.tinnomore.data.remote.ApiRuntime.instance
        if(api==null) return dao.delete(medication)
        return api.lock.withLock {
            com.tinnomore.data.remote.ClinicalSync(api).delete("tratamientos",medication.id,medication.patientId)
            api.db.withTransaction {
                api.cache.remove("tratamientos",medication.id)
                dao.delete(medication)
            }
        }
    }
}
