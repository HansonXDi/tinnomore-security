package com.tinnomore.access

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tinnomore.data.db.AppDatabase
import com.tinnomore.data.db.entity.*
import com.tinnomore.data.repository.AssignmentRepository
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AssignmentAccessTest {
    @Test fun rolesLinkRevocationAndMedicalRecordsPreserved() = runBlocking {
        val db=Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(),AppDatabase::class.java).build()
        try {
            val users=db.userDao()
            suspend fun create(role: UserRole,n: String)=users.insert(User(name=n,rut=n,email="$n@test.cl",password="test",role=role))
            val admin=create(UserRole.ADMIN,"admin")
            val patient=create(UserRole.PATIENT,"patient")
            val other=create(UserRole.PATIENT,"other")
            val specialist=create(UserRole.SPECIALIST,"specialist")
            val anotherSpecialist=create(UserRole.SPECIALIST,"another")
            val repo=AssignmentRepository(db.patientSpecialistAssignmentDao(),users)
            assertFalse(repo.watchAccess(specialist,patient).first())
            assertTrue(runCatching { repo.assignByAdmin(patient,patient,specialist) }.isFailure)
            assertTrue(runCatching { repo.assignByAdmin(admin,patient,other) }.isFailure)
            repo.assignByAdmin(admin,patient,specialist)
            repo.assignByAdmin(admin,patient,specialist) // retry is idempotent
            assertEquals(1,repo.getAllAssignments().first().size)
            assertEquals(listOf(patient),repo.getPatientsForSpecialist(specialist).first().map { it.id })
            assertTrue(repo.watchAccess(specialist,patient).first())
            assertFalse(repo.watchAccess(anotherSpecialist,patient).first())
            db.therapySessionDao().insert(TherapySession(patientId=patient,notchFrequency=4000,intensityDb=-12f,durationSeconds=60))
            assertTrue(runCatching { repo.unassignByAdmin(other,patient,specialist) }.isFailure)
            repo.unlinkByPatient(other,specialist) // may only remove own links
            assertTrue(repo.watchAccess(specialist,patient).first())
            val revocation=async(start=CoroutineStart.UNDISPATCHED) {
                withTimeout(5000) { repo.watchAccess(specialist,patient).first { !it } }
            }
            repo.unlinkByPatient(patient,specialist)
            assertFalse(revocation.await())
            assertTrue(repo.getPatientsForSpecialist(specialist).first().isEmpty())
            assertEquals(1,db.therapySessionDao().getRecentForPatient(patient).first().size)
            repo.assignByAdmin(admin,patient,specialist)
            repo.unassignByAdmin(admin,patient,specialist)
            assertFalse(repo.watchAccess(specialist,patient).first())
        } finally { db.close() }
    }
}
