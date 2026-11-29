package com.tinnomore.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import com.tinnomore.data.db.entity.TherapySession
import kotlinx.coroutines.flow.Flow

@Dao
interface TherapySessionDao {

    @androidx.room.Insert(onConflict = androidx.room.OnConflictStrategy.REPLACE)
    suspend fun cache(row: TherapySession): Long


    /** HU-21 CA1: últimas 5 terapias reproducidas por el paciente */
    @Query("SELECT * FROM therapy_sessions WHERE patientId = :patientId ORDER BY timestamp DESC LIMIT 5")
    fun getRecentForPatient(patientId: Long): Flow<List<TherapySession>>

    /** HU-07 / HU-24: complete history; the existing five-session shortcut stays unchanged. */
    @Query("SELECT * FROM therapy_sessions WHERE patientId = :patientId AND timestamp >= :fromMs ORDER BY timestamp DESC, id DESC")
    fun getForPatientSince(patientId: Long, fromMs: Long): Flow<List<TherapySession>>

    @Query("SELECT * FROM therapy_sessions WHERE patientId = :patientId ORDER BY timestamp DESC LIMIT 1")
    suspend fun getLastForPatient(patientId: Long): TherapySession?

    @Insert
    suspend fun insert(session: TherapySession): Long
}
