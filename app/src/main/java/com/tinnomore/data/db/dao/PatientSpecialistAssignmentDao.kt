package com.tinnomore.data.db.dao

import androidx.room.*
import com.tinnomore.data.db.entity.PatientSpecialistAssignment
import com.tinnomore.data.db.entity.User
import kotlinx.coroutines.flow.Flow

@Dao
interface PatientSpecialistAssignmentDao {
    @Query("DELETE FROM patient_specialist_assignments WHERE patientId IN (SELECT localId FROM api_users) OR specialistId IN (SELECT localId FROM api_users)")
    suspend fun clearRemoteAssignments()


    /** HU-05-1: pacientes asignados a un especialista, ordenados por nombre */
    @Query("""
        SELECT users.* FROM users
        INNER JOIN patient_specialist_assignments
            ON users.id = patient_specialist_assignments.patientId
        WHERE patient_specialist_assignments.specialistId = :specialistId
          AND users.role = 'PATIENT'
          AND EXISTS(SELECT 1 FROM users actor WHERE actor.id=:specialistId AND actor.role='SPECIALIST')
        ORDER BY users.name ASC
    """)
    fun getPatientsForSpecialist(specialistId: Long): Flow<List<User>>

    @Query("""
        SELECT users.* FROM users
        INNER JOIN patient_specialist_assignments
            ON users.id = patient_specialist_assignments.specialistId
        WHERE patient_specialist_assignments.patientId = :patientId
          AND users.role = 'SPECIALIST'
        ORDER BY users.name ASC
    """)
    fun getSpecialistsForPatient(patientId: Long): Flow<List<User>>

    @Query("SELECT * FROM patient_specialist_assignments")
    fun getAllAssignments(): Flow<List<PatientSpecialistAssignment>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(assignment: PatientSpecialistAssignment): Long

    @Query("DELETE FROM patient_specialist_assignments WHERE patientId = :patientId AND specialistId = :specialistId")
    suspend fun delete(patientId: Long, specialistId: Long)

    @Query("SELECT role FROM users WHERE id=:id")
    suspend fun roleOf(id: Long): String?

    @Query("""SELECT EXISTS(SELECT 1 FROM patient_specialist_assignments a
        JOIN users p ON p.id=a.patientId JOIN users s ON s.id=a.specialistId
        WHERE a.patientId=:patientId AND a.specialistId=:specialistId
        AND p.role='PATIENT' AND s.role='SPECIALIST')""")
    fun watchAccess(specialistId: Long, patientId: Long): Flow<Boolean>

    @Transaction
    suspend fun assignAsAdmin(actorId: Long, patientId: Long, specialistId: Long) {
        require(roleOf(actorId)=="ADMIN") { "Solo el administrador puede vincular cuentas" }
        require(roleOf(patientId)=="PATIENT" && roleOf(specialistId)=="SPECIALIST") { "Selecciona un paciente y un especialista válidos" }
        insert(PatientSpecialistAssignment(patientId=patientId,specialistId=specialistId))
    }

    @Transaction
    suspend fun unassignAsAdmin(actorId: Long, patientId: Long, specialistId: Long) {
        require(roleOf(actorId)=="ADMIN") { "Solo el administrador puede gestionar vínculos ajenos" }
        delete(patientId,specialistId)
    }

    @Transaction
    suspend fun unlinkAsPatient(actorId: Long, specialistId: Long) {
        require(roleOf(actorId)=="PATIENT") { "Inicia sesión como paciente" }
        delete(actorId,specialistId)
    }
}
