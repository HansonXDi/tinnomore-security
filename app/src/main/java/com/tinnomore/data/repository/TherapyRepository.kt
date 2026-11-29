package com.tinnomore.data.repository

import com.tinnomore.data.db.dao.TherapyProfileDao
import com.tinnomore.data.db.dao.TherapySessionDao
import com.tinnomore.data.db.entity.TherapyProfile
import com.tinnomore.data.db.entity.TherapySession
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.withLock
import androidx.room.withTransaction

class TherapyRepository(
    private val sessionDao: TherapySessionDao,
    private val profileDao: TherapyProfileDao
) {
    // ── Historial (HU-21) ────────────────────────────────────────────────────
    fun getRecentSessions(patientId: Long): Flow<List<TherapySession>> =
        sessionDao.getRecentForPatient(patientId)

    suspend fun getLastSession(patientId: Long): TherapySession? =
        sessionDao.getLastForPatient(patientId)

    suspend fun logSession(session: TherapySession): Long = sessionDao.insert(session).also { com.tinnomore.data.remote.ApiSyncWorker.changed() }

    // ── Perfiles (HU-22) ─────────────────────────────────────────────────────
    fun getProfiles(patientId: Long): Flow<List<TherapyProfile>> =
        profileDao.getAllForPatient(patientId)

    suspend fun saveProfile(profile: TherapyProfile): Long = profileDao.insert(profile).also { com.tinnomore.data.remote.ApiSyncWorker.changed() }

    suspend fun updateProfile(profile: TherapyProfile) = profileDao.update(profile).also { com.tinnomore.data.remote.ApiSyncWorker.changed() }

    suspend fun deleteProfile(profile: TherapyProfile) {
        val api=com.tinnomore.data.remote.ApiRuntime.instance
        if(api==null) { profileDao.delete(profile); return }
        api.lock.withLock {
            com.tinnomore.data.remote.ClinicalSync(api).delete("perfiles-sonido",profile.id,profile.patientId)
            api.db.withTransaction {
                api.cache.remove("perfiles-sonido",profile.id)
                profileDao.delete(profile)
            }
        }
    }
}
