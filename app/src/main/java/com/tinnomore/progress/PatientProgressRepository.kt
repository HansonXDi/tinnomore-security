package com.tinnomore.progress

import com.tinnomore.crisis.CrisisDao
import com.tinnomore.data.db.dao.CrisisRecordDao
import com.tinnomore.data.db.dao.SymptomDao
import com.tinnomore.data.db.dao.TherapySessionDao
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

/** Read-only projection across the two existing databases: no copies or new storage schema. */
class PatientProgressRepository(
    private val therapyDao: TherapySessionDao,
    private val crisisDao: CrisisDao,
    private val noiseDao: CrisisRecordDao,
    private val symptomDao: SymptomDao,
    private val clock: () -> Long = System::currentTimeMillis
) {
    fun watch(patientId: Long, window: ProgressWindow): Flow<PatientProgress> {
        require(patientId > 0)
        return combine(
            therapyDao.getForPatientSince(patientId, window.fromMs),
            crisisDao.recordsSince(patientId, window.fromMs),
            noiseDao.getCrisisRecordsForPatientBetween(patientId, window.fromMs, Long.MAX_VALUE),
            symptomDao.getSymptomsForPatientBetween(patientId, window.fromMs, Long.MAX_VALUE)
        ) { therapies, crises, noise, symptoms ->
            // The window has a live upper bound at each emission, so a just-saved record appears immediately.
            PatientProgress.fromRecords(patientId, window.copy(throughMs = clock()),
                therapies, crises, noise, symptoms)
        }
    }
}
