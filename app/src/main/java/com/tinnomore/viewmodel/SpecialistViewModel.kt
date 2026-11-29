package com.tinnomore.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.tinnomore.data.SessionManager
import com.tinnomore.data.db.AppDatabase
import com.tinnomore.data.db.entity.CrisisRecord
import com.tinnomore.data.db.entity.MedicationEntry
import com.tinnomore.data.db.entity.SymptomEntry
import com.tinnomore.data.db.entity.User
import com.tinnomore.data.repository.AssignmentRepository
import com.tinnomore.data.repository.CrisisRepository
import com.tinnomore.data.repository.MedicationRepository
import com.tinnomore.data.repository.SymptomRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

data class PatientWithSymptoms(
    val patient: User,
    val symptoms: List<SymptomEntry>,
    /** HU-05-2: exposición a ruido (decibelios máximos registrados durante crisis) */
    val crisisRecords: List<CrisisRecord> = emptyList(),
    /** HU-05-2: medicamentos que el paciente registró haber tomado */
    val medications: List<MedicationEntry> = emptyList(),
    /**
     * HU-05-3: rango de fechas que el especialista aplicó (inicio, fin), tal como lo
     * eligió en el selector. Es null cuando no hay filtro activo.
     */
    val dateFilter: Pair<Long, Long>? = null
)

/**
 * ViewModel que implementa HU-05 (acceso y monitoreo de datos de pacientes).
 *
 * Criterios cubiertos:
 *  HU-05-1: el especialista ve el listado de sus pacientes asignados al acceder al panel
 *  HU-05-2: al seleccionar un paciente se cargan los gráficos de evolución y síntomas
 *  HU-05-3: filtro de fechas actualiza la vista con los registros del rango indicado
 *  HU-05-4: filtro de orden alfabético ordena la lista
 *  HU-05-5: búsqueda por RUT (o nombre) muestra el paciente si existe
 */
class SpecialistViewModel(application: Application) : AndroidViewModel(application) {

    private val symptomRepo = SymptomRepository(AppDatabase.getDatabase(application).symptomDao())
    private val crisisRepo = CrisisRepository(AppDatabase.getDatabase(application).crisisRecordDao())
    private val medicationRepo = MedicationRepository(AppDatabase.getDatabase(application).medicationDao())
    private val assignmentRepo = AssignmentRepository(
        AppDatabase.getDatabase(application).patientSpecialistAssignmentDao(),
        AppDatabase.getDatabase(application).userDao(), com.tinnomore.data.remote.ApiRuntime.initialize(application)
    )

    private val session = SessionManager(application)

    // ─── Lista de pacientes ──────────────────────────────────────────────────

    private val _allPatients = MutableStateFlow<List<User>>(emptyList())

    private val _filtered = MutableStateFlow<List<User>>(emptyList())
    val filtered: StateFlow<List<User>> = _filtered.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    /**
     * Ids de pacientes cuyo registro más reciente (síntoma o medicamento) es
     * de hace más de [STALE_THRESHOLD_MS] — o que no tienen ningún registro
     * — para mostrar un aviso en la lista. Se recalcula cada vez que cambia
     * la lista de pacientes asignados; no es reactivo a nuevos registros en
     * tiempo real (alcanza con refrescar al volver a esta pantalla).
     */
    private val _staleDataPatientIds = MutableStateFlow<Set<Long>>(emptySet())
    val staleDataPatientIds: StateFlow<Set<Long>> = _staleDataPatientIds.asStateFlow()

    companion object {
        const val STALE_THRESHOLD_MS = 7 * 24 * 3_600_000L
    }

    // ─── Paciente seleccionado ───────────────────────────────────────────────

    private val _selected = MutableStateFlow<PatientWithSymptoms?>(null)
    val selected: StateFlow<PatientWithSymptoms?> = _selected.asStateFlow()

    private var symptomJob: Job? = null
    private var patientsJob: Job? = null
    private var loadedSpecialistId: Long? = null

    /**
     * HU-05-1: carga únicamente los pacientes asignados al especialista con sesión iniciada.
     * Se debe llamar una vez que se conoce el id del especialista logueado.
     */
    fun loadPatients(specialistId: Long) {
        if (loadedSpecialistId == specialistId) return
        loadedSpecialistId = specialistId
        patientsJob?.cancel()
        patientsJob = viewModelScope.launch {
            combine(session.savedUserId, assignmentRepo.getPatientsForSpecialist(specialistId)) { actor, list ->
                if(actor==specialistId) list else emptyList()
            }.collect { list ->
                if(_selected.value?.patient?.id?.let { id -> list.none { it.id==id } }==true) clearSelected()
                _allPatients.value = list
                applyFilter()
                refreshStaleDataStatus(list)
            }
        }
    }

    /**
     * Para cada paciente, revisa si su síntoma o medicamento más reciente
     * tiene más de [STALE_THRESHOLD_MS] (o si nunca registró nada), y arma
     * el set de ids a marcar con el aviso de "sin actualizar".
     */
    private fun refreshStaleDataStatus(patients: List<User>) {
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val staleIds = patients.mapNotNull { patient ->
                val lastSymptomTs = symptomRepo.getSymptomsForPatient(patient.id)
                    .first().maxOfOrNull { it.timestamp } ?: 0L
                val lastMedicationTs = medicationRepo.getMedicationsForPatient(patient.id)
                    .first().maxOfOrNull { it.timestamp } ?: 0L
                val lastActivity = maxOf(lastSymptomTs, lastMedicationTs)
                val isStale = lastActivity == 0L || (now - lastActivity) > STALE_THRESHOLD_MS
                if (isStale) patient.id else null
            }.toSet()
            _staleDataPatientIds.value = staleIds
        }
    }

    // ─── HU-05-5: buscar por nombre o RUT ───────────────────────────────────

    fun setSearchQuery(q: String) {
        _searchQuery.value = q
        applyFilter()
    }

    private fun applyFilter() {
        val q = _searchQuery.value.trim()
        _filtered.value = if (q.isBlank()) {
            _allPatients.value
        } else {
            _allPatients.value.filter { p -> com.tinnomore.sprint3.directoryMatches(p,q) }
        }
    }

    // ─── HU-05-4: ordenar alfabéticamente ───────────────────────────────────

    fun sortAlphabetically() {
        _filtered.value = _filtered.value.sortedBy { it.name }
    }

    // ─── HU-05-2: seleccionar paciente → cargar evolución y síntomas ─────────

    fun selectPatient(patient: User) {
        if (_allPatients.value.none { it.id == patient.id }) return
        observePatient(patient, null)
    }

    private fun observePatient(patient: User, range: Pair<Long,Long>?) {
        val specialistId=loadedSpecialistId ?: return
        symptomJob?.cancel()
        symptomJob=viewModelScope.launch {
            val access=combine(session.savedUserId,assignmentRepo.watchAccess(specialistId,patient.id)) { actor,linked ->
                actor==specialistId && linked
            }
            val symptoms=if(range==null) symptomRepo.getSymptomsForPatient(patient.id)
                else symptomRepo.getSymptomsForPatientBetween(patient.id,range.first,range.second+86_400_000L)
            val crises=if(range==null) crisisRepo.getCrisisRecordsForPatient(patient.id)
                else crisisRepo.getCrisisRecordsForPatientBetween(patient.id,range.first,range.second+86_400_000L)
            val medications=if(range==null) medicationRepo.getMedicationsForPatient(patient.id)
                else medicationRepo.getMedicationsForPatientBetween(patient.id,range.first,range.second+86_400_000L)
            combine(symptoms,crises,medications,access) { s,c,m,allowed ->
                if(allowed) PatientWithSymptoms(patient,s,c,m,dateFilter=range) else null
            }.collect { _selected.value=it }
        }
    }

    fun filterByDateRange(from: Long, to: Long) {
        if(from>to) return
        val patient=_selected.value?.patient ?: return
        observePatient(patient,from to to)
    }

    fun clearFilter() {
        val patient = _selected.value?.patient ?: return
        selectPatient(patient)
    }

    fun clearSelected() {
        symptomJob?.cancel()
        _selected.value = null
    }
}
