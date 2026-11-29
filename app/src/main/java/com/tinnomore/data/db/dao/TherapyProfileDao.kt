package com.tinnomore.data.db.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import com.tinnomore.data.db.entity.TherapyProfile
import kotlinx.coroutines.flow.Flow

@Dao
interface TherapyProfileDao {

    @androidx.room.Insert(onConflict = androidx.room.OnConflictStrategy.REPLACE)
    suspend fun cache(row: TherapyProfile): Long


    /** HU-22 CA1: todos los perfiles guardados por el paciente */
    @Query("SELECT * FROM therapy_profiles WHERE patientId = :patientId ORDER BY createdAt DESC")
    fun getAllForPatient(patientId: Long): Flow<List<TherapyProfile>>

    @Insert
    suspend fun insert(profile: TherapyProfile): Long

    @Update
    suspend fun update(profile: TherapyProfile)

    @Delete
    suspend fun delete(profile: TherapyProfile)
}
