package com.tinnomore.data.db

import android.content.Context
import androidx.room.*
import com.tinnomore.data.remote.*
import com.tinnomore.data.db.dao.*
import com.tinnomore.data.db.entity.*

@Database(
    entities = [
        User::class,
        SymptomEntry::class,
        AudiometryProfile::class,
        CrisisRecord::class,
        TherapySession::class,
        TherapyProfile::class,
        PatientSpecialistAssignment::class,
        MedicationEntry::class, ApiUserLink::class, ApiRecordLink::class
    ],
    // v3 = base, v4 = +MedicationEntry (equipo síntomas/medicamentos),
    // v5 = +TherapyProfile (este chat). v6 = fusión de ambas ramas.
    // HU06/17/18/24 reuse this schema. Preserve accounts and medical records.
    version = 7,
    exportSchema = true
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {

    abstract fun apiCacheDao(): ApiCacheDao

    abstract fun userDao(): UserDao
    abstract fun symptomDao(): SymptomDao
    abstract fun audiometryDao(): AudiometryDao
    abstract fun crisisRecordDao(): CrisisRecordDao
    abstract fun patientSpecialistAssignmentDao(): PatientSpecialistAssignmentDao
    abstract fun medicationDao(): MedicationDao
    abstract fun therapySessionDao(): TherapySessionDao
    abstract fun therapyProfileDao(): TherapyProfileDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "tinnomore.db"
                )
                    .addMigrations(*LegacyDatabaseMigrations.all, API_MIGRATION)
                    .build()
                    .also { INSTANCE = it }
            }
        }

        /**
         * Inserta datos de demostración si la base de datos está vacía.
         * Incluye un paciente, una especialista y un admin listos para probar.
         */
        suspend fun seedIfEmpty(db: AppDatabase) {
            val existing = db.userDao().getAllUsersSync()
            if (existing.isNotEmpty()) return

            // Usuarios demo
            val patientId1 = db.userDao().insert(
                User(name = "Juan Pérez", rut = "12.345.678-9",
                    email = "paciente@demo.com", password = "1234", role = UserRole.PATIENT)
            )
            val patientId2 = db.userDao().insert(
                User(name = "Ana González", rut = "9.876.543-2",
                    email = "paciente2@demo.com", password = "1234", role = UserRole.PATIENT)
            )
            db.userDao().insert(
                User(name = "Ivan Bustos", rut = "11.111.111-1",
                    email = "paciente3@demo.com", password = "1234", role = UserRole.PATIENT)

            )
            db.userDao().insert(
                User(name = "Juan Gaete", rut = "11.111.111-2",
                    email = "paciente4@demo.com", password = "1234", role = UserRole.PATIENT)

            )
            val specialistId1 = db.userDao().insert(
                User(name = "Carlos Muñoz", rut = "11.111.111-1",
                    email = "especialista@demo.com", password = "1234", role = UserRole.SPECIALIST)
            )
            db.userDao().insert(
                User(name = "Admin Sistema", rut = "00.000.000-0",
                    email = "admin@demo.com", password = "admin", role = UserRole.ADMIN)
            )

            // HU-05-1: pacientes asignados al especialista demo
            db.patientSpecialistAssignmentDao().insert(
                PatientSpecialistAssignment(patientId = patientId1, specialistId = specialistId1)
            )
            db.patientSpecialistAssignmentDao().insert(
                PatientSpecialistAssignment(patientId = patientId2, specialistId = specialistId1)
            )

            // Síntomas de demostración para paciente 1
            val now = System.currentTimeMillis()
            val day = 86_400_000L
            listOf(
                Triple(8, 60, now - 6 * day),
                Triple(5, 30, now - 5 * day),
                Triple(7, 90, now - 4 * day),
                Triple(4, 20, now - 3 * day),
                Triple(6, 45, now - 2 * day),
                Triple(3, 15, now - 1 * day),
                Triple(5, 40, now - 3 * 3600_000L)
            ).forEach { (intensity, duration, ts) ->
                db.symptomDao().insert(
                    SymptomEntry(
                        patientId = patientId1,
                        timestamp = ts,
                        intensity = intensity,
                        durationMinutes = duration,
                        sleepImpact = intensity - 1,
                        concentrationImpact = intensity
                    )
                )
            }

            // Síntomas de demostración para paciente 2
            listOf(
                Triple(3, 20, now - 5 * day),
                Triple(6, 50, now - 3 * day),
                Triple(4, 35, now - 1 * day)
            ).forEach { (intensity, duration, ts) ->
                db.symptomDao().insert(
                    SymptomEntry(
                        patientId = patientId2,
                        timestamp = ts,
                        intensity = intensity,
                        durationMinutes = duration,
                        sleepImpact = intensity,
                        concentrationImpact = intensity - 1
                    )
                )
            }

            // Exposición a ruido / crisis de demostración para paciente 1
            listOf(
                Triple(78f, false, now - 4 * day),
                Triple(92f, true, now - 2 * day)
            ).forEach { (db_, modified, ts) ->
                db.crisisRecordDao().insert(
                    CrisisRecord(
                        patientId = patientId1,
                        timestamp = ts,
                        audioFilePath = null,
                        maxDecibels = db_,
                        therapyModified = modified,
                        modifiedIntensity = if (modified) 0.6f else null
                    )
                )
            }

            // Medicamentos de demostración
            listOf(
                Triple("Betahistina", "16 mg", now - 3 * day),
                Triple("Melatonina",  "3 mg",  now - 1 * day)
            ).forEach { (medName, medDose, ts) ->
                db.medicationDao().insert(
                    MedicationEntry(
                        patientId = patientId1,
                        timestamp = ts,
                        name      = medName,
                        dose      = medDose,
                        notes     = null
                    )
                )
            }
            db.medicationDao().insert(
                MedicationEntry(
                    patientId = patientId2,
                    timestamp = now - 2 * day,
                    name      = "Ginkgo biloba",
                    dose      = "120 mg",
                    notes     = "Indicado por especialista"
                )
            )
        }

        /**
         * Pacientes de prueba con síntomas/medicamentos desactualizados (o
         * inexistentes), para poder probar el ícono de "sin actualizar
         * hace más de 7 días" en la lista del especialista sin necesidad
         * de esperar una semana real ni reinstalar la app.
         *
         * A diferencia de [seedIfEmpty] (que sólo corre si la base está
         * totalmente vacía), esta función es aditiva e idempotente: revisa
         * el correo de cada paciente de prueba antes de insertarlo, así que
         * es seguro llamarla en cada arranque de la app, incluso sobre una
         * base de datos que ya tenía datos previos.
         *
         * Se asignan al primer especialista que exista en la base (el demo
         * `especialista@demo.com` si se usó [seedIfEmpty], o cualquier otro
         * ya creado). Si todavía no hay ningún especialista, no hace nada
         * — se puede volver a intentar en el siguiente arranque.
         */
        suspend fun seedStaleTestPatients(db: AppDatabase) {
            val allUsers = db.userDao().getAllUsersSync()
            val specialist = allUsers.firstOrNull { it.role == UserRole.SPECIALIST } ?: return
            val existingEmails = allUsers.map { it.email }.toSet()

            val now = System.currentTimeMillis()
            val day = 86_400_000L

            data class StalePatientSpec(
                val name: String,
                val email: String,
                val rut: String,
                val lastEntryDaysAgo: Int?   // null = nunca registró nada
            )

            val specs = listOf(
                StalePatientSpec("Test - Nunca registró datos", "paciente.sinregistros@tinnomore.test", "20.000.001-1", null),
                StalePatientSpec("Test - Desactualizado 8 días", "paciente.desactualizado8@tinnomore.test", "20.000.002-2", 8),
                StalePatientSpec("Test - Desactualizado 20 días", "paciente.desactualizado20@tinnomore.test", "20.000.003-3", 20),
                StalePatientSpec("Test - Desactualizado 45 días", "paciente.desactualizado45@tinnomore.test", "20.000.004-4", 45),
                StalePatientSpec("Test - Al día (control)", "paciente.aldia@tinnomore.test", "20.000.005-5", 1)
            )

            specs.forEach { spec ->
                if (spec.email in existingEmails) return@forEach // ya sembrado en un arranque anterior

                val patientId = db.userDao().insert(
                    User(
                        name     = spec.name,
                        rut      = spec.rut,
                        email    = spec.email,
                        password = "test1234",
                        role     = UserRole.PATIENT
                    )
                )
                db.patientSpecialistAssignmentDao().insert(
                    PatientSpecialistAssignment(patientId = patientId, specialistId = specialist.id)
                )

                val daysAgo = spec.lastEntryDaysAgo ?: return@forEach // sin registros = nunca actualizó
                val ts = now - daysAgo * day
                db.symptomDao().insert(
                    SymptomEntry(
                        patientId            = patientId,
                        timestamp            = ts,
                        intensity            = 5,
                        durationMinutes      = 30,
                        sleepImpact          = 4,
                        concentrationImpact  = 4
                    )
                )
                db.medicationDao().insert(
                    MedicationEntry(
                        patientId = patientId,
                        timestamp = ts,
                        name      = "Melatonina",
                        dose      = "3 mg",
                        notes     = "Antes de dormir"
                    )
                )
            }
        }
    }
}

class Converters {
    @TypeConverter
    fun fromUserRole(role: UserRole): String = role.name

    @TypeConverter
    fun toUserRole(value: String): UserRole = UserRole.valueOf(value)
}
