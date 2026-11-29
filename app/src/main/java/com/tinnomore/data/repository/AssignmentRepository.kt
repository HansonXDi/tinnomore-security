package com.tinnomore.data.repository

import com.tinnomore.data.db.dao.PatientSpecialistAssignmentDao
import com.tinnomore.data.db.dao.UserDao
import com.tinnomore.data.db.entity.PatientSpecialistAssignment
import com.tinnomore.data.db.entity.User
import kotlinx.coroutines.flow.Flow

class AssignmentRepository(private val dao: PatientSpecialistAssignmentDao, private val userDao: UserDao, private val api: com.tinnomore.data.remote.ApiRuntime? = null) {

    fun getPatientsForSpecialist(specialistId: Long): Flow<List<User>> =
        dao.getPatientsForSpecialist(specialistId)

    fun getSpecialistsForPatient(patientId: Long): Flow<List<User>> =
        dao.getSpecialistsForPatient(patientId)

    fun getAllAssignments(): Flow<List<PatientSpecialistAssignment>> =
        dao.getAllAssignments()

    fun watchAccess(specialistId: Long, patientId: Long): Flow<Boolean> = dao.watchAccess(specialistId,patientId)

    suspend fun assignByAdmin(actorId: Long, patientId: Long, specialistId: Long) =
        if (api != null) api.assign(actorId,patientId,specialistId,false) else dao.assignAsAdmin(actorId,patientId,specialistId)

    suspend fun unassignByAdmin(actorId: Long, patientId: Long, specialistId: Long) =
        if (api != null) api.assign(actorId,patientId,specialistId,true) else dao.unassignAsAdmin(actorId,patientId,specialistId)

    suspend fun unlinkByPatient(actorId: Long, specialistId: Long) =
        if (api != null) api.assign(actorId,actorId,specialistId,true) else dao.unlinkAsPatient(actorId,specialistId)
}
