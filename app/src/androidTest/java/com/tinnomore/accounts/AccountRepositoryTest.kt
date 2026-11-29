package com.tinnomore.accounts

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tinnomore.data.account.AccountValidationException
import com.tinnomore.data.account.PasswordHasher
import com.tinnomore.data.db.AppDatabase
import com.tinnomore.data.db.entity.User
import com.tinnomore.data.db.entity.UserRole
import com.tinnomore.data.repository.UserRepository
import kotlinx.coroutines.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AccountRepositoryTest {
    private lateinit var db: AppDatabase
    private lateinit var repository: UserRepository
    private val password = "UnaClave2026!"
    @Before fun openDatabase() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java).build()
        repository = UserRepository(db.userDao())
    }
    @After fun closeDatabase() { db.close() }

    @Test fun registrationCreatesOnlyPatientAndRejectsNormalizedDuplicates() = runBlocking {
        val patient = repository.registerPatient("Ana Pérez", "12.345.678-5", " Ana@Example.COM ", password, password)
        assertTrue(patient.id > 0)
        assertEquals(UserRole.PATIENT, patient.role)
        assertEquals("ana@example.com", patient.email)
        assertNotEquals(password, db.userDao().getUserById(patient.id)!!.password)
        assertEquals(patient.id, repository.login("ANA@example.com", password)?.id)
        rejected("correo") { repository.registerPatient("Otra persona", "11.111.111-1", "ANA@example.com", password, password) }
        rejected("RUT") { repository.registerPatient("Otra persona", "123456785", "other@example.com", password, password) }
        assertEquals(1, db.userDao().getAllUsersSync().size)
    }

    @Test fun concurrentRegistrationsCannotDuplicateEmailOrRut() = runBlocking {
        // Exercise the transactional boundary concurrently with already-hashed credentials.
        val user = User(name = "Concurrente", rut = "12345678-5", email = "concurrent@example.com",
            password = PasswordHasher.hash(password), role = UserRole.ADMIN)
        val outcomes = coroutineScope {
            listOf("concurrent@example.com", "CONCURRENT@example.com").map { email ->
                async(Dispatchers.IO) { runCatching { db.userDao().insertRegisteredPatient(user.copy(email = email)) } }
            }.awaitAll()
        }
        assertEquals(1, outcomes.count { it.isSuccess })
        assertEquals(1, outcomes.count { it.exceptionOrNull() is AccountValidationException })
        assertEquals(UserRole.PATIENT, db.userDao().getAllUsersSync().single().role)
    }

    @Test fun legacyLoginUpgradesInPlaceAndFailedLoginDoesNotModifyCredential() = runBlocking {
        val id = db.userDao().insert(User(name = "Legado", rut = "invalid-demo", email = "legacy@example.com",
            password = "1234", role = UserRole.PATIENT))
        assertNull(repository.login("legacy@example.com", "wrong"))
        assertEquals("1234", db.userDao().getUserById(id)!!.password)
        assertEquals(id, repository.login("LEGACY@example.com", "1234")?.id)
        assertTrue(PasswordHasher.isEncoded(db.userDao().getUserById(id)!!.password))
        assertEquals(id, repository.login("legacy@example.com", "1234")?.id)
    }

    @Test fun profileRequiresPasswordAndPreservesIdRoleAndUnchangedLegacyRut() = runBlocking {
        val id = db.userDao().insert(User(name = "Antes", rut = "demo-invalid", email = "before@example.com",
            password = "1234", role = UserRole.PATIENT))
        rejected("actual es incorrecta") { repository.updateOwnProfile(id, "Después", "demo-invalid", "after@example.com", "bad") }
        val updated = repository.updateOwnProfile(id, "Después", "demo-invalid", "after@example.com", "1234", password)
        assertEquals(id, updated.id)
        assertEquals(UserRole.PATIENT, updated.role)
        assertEquals("demo-invalid", updated.rut)
        assertEquals("Después", updated.name)
        assertNull(repository.login("before@example.com", password))
        assertEquals(id, repository.login("after@example.com", password)?.id)
        assertNull(repository.login("after@example.com", "1234"))
    }

    @Test fun onlyAdminCanResetOrDeleteAndAdminCannotDeleteOwnAccount() = runBlocking {
        val dao = db.userDao()
        val patient = dao.insert(User(name = "Paciente", rut = "12345678-5", email = "patient@example.com", password = "old", role = UserRole.PATIENT))
        val admin = dao.insert(User(name = "Admin", rut = "11111111-1", email = "admin@example.com", password = "old", role = UserRole.ADMIN))
        rejected("administrador") { repository.resetPasswordByAdmin(patient, admin, password, password) }
        rejected("administrador") { repository.deleteByAdmin(patient, admin) }
        rejected("propia cuenta") { repository.deleteByAdmin(admin, admin) }
        repository.resetPasswordByAdmin(admin, patient, password, password)
        assertEquals(patient, repository.login("patient@example.com", password)?.id)
        assertEquals(UserRole.PATIENT, dao.getUserById(patient)!!.role)
        repository.deleteByAdmin(admin, patient)
        assertNull(dao.getUserById(patient))
        assertNotNull(dao.getUserById(admin))
    }

    private suspend fun rejected(fragment: String, action: suspend () -> Unit) {
        try { action(); fail("Expected validation error") }
        catch (error: AccountValidationException) { assertTrue(error.message!!.contains(fragment)) }
    }
}
