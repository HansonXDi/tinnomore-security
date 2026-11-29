package com.tinnomore.access

import android.app.Application
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tinnomore.data.SessionManager
import com.tinnomore.data.db.AppDatabase
import com.tinnomore.data.db.entity.User
import com.tinnomore.data.db.entity.UserRole
import com.tinnomore.data.repository.AssignmentRepository
import com.tinnomore.ui.navigation.AppNavigation
import com.tinnomore.ui.theme.TinNoMoreTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PatientNavigationTest {
    @get:Rule val compose=createComposeRule()
    private val app=ApplicationProvider.getApplicationContext<Application>()
    private val db=AppDatabase.getDatabase(app)
    private val session=SessionManager(app)
    private val users=mutableListOf<User>()
    private var previous:Long?=null
    @After fun cleanup()=runBlocking {
        if(previous==null) session.clearSession() else session.saveSession(previous!!)
        users.forEach { db.userDao().delete(it) }
    }
    @Test fun actualNavigationEditsProfileAndConfirmsUnlinkWithoutDeletingHistory() {
        val patient=runBlocking {
            previous=session.savedUserId.first()
            val unique=System.nanoTime()
            suspend fun create(name:String,role:UserRole):User {
                val u=User(name=name,rut="$name-$unique",email="${role.name.lowercase()}.$unique@test.cl",password="ClaveSegura2026!",role=role)
                return u.copy(id=db.userDao().insert(u)).also { users.add(it) }
            }
            val p=create("Paciente navegación",UserRole.PATIENT)
            val s=create("Especialista de prueba",UserRole.SPECIALIST)
            val a=create("Administrador de prueba",UserRole.ADMIN)
            AssignmentRepository(db.patientSpecialistAssignmentDao(),db.userDao()).assignByAdmin(a.id,p.id,s.id)
            session.saveSession(p.id)
            p
        }
        compose.setContent { TinNoMoreTheme { AppNavigation() } }
        compose.waitUntil(10000) { compose.onAllNodesWithText("Mi Perfil").fetchSemanticsNodes().isNotEmpty() }
        screenshot("inicio-v3.png")
        compose.onNodeWithText("Mi Perfil").performClick()
        compose.onNodeWithTag("edit_profile").performClick()
        compose.onNodeWithTag("profile_name").performScrollTo().performTextReplacement("Nombre actualizado")
        compose.onNodeWithTag("profile_current_password").performScrollTo().performTextInput("ClaveSegura2026!")
        screenshot("editar-antes-v3.png")
        compose.onNodeWithTag("profile_save").performScrollTo().performClick()
        try {
            compose.waitUntil(30000) { compose.onAllNodesWithTag("edit_profile").fetchSemanticsNodes().isNotEmpty() || compose.onAllNodesWithTag("profile_error").fetchSemanticsNodes().isNotEmpty() }
            if(compose.onAllNodesWithTag("profile_error").fetchSemanticsNodes().isNotEmpty()) {
                screenshot("editar-error-v3.png")
                throw AssertionError(compose.onNodeWithTag("profile_error").printToString())
            }
        } catch(e: Throwable) {
            screenshot("editar-error-v3.png")
            println(compose.onRoot().printToString())
            throw e
        }
        compose.onNodeWithText("Nombre actualizado").assertIsDisplayed()
        assertEquals("Nombre actualizado",runBlocking { db.userDao().getUserById(patient.id)?.name })
        compose.onNodeWithTag("patient_profile").performScrollToNode(hasText("Conexión con especialista"))
        compose.onNodeWithText("Conexión con especialista").performClick()
        compose.waitUntil(10000) { compose.onAllNodesWithText("Desvincular especialista").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Desvincular especialista").performClick()
        compose.onNodeWithText("Cancelar").performClick()
        compose.onNodeWithText("Especialista de prueba").assertIsDisplayed()
        compose.onNodeWithText("Desvincular especialista").performClick()
        screenshot("confirmar-desvinculacion-v3.png")
        compose.onNodeWithText("Confirmar acción").performClick()
        compose.waitUntil(10000) { compose.onAllNodesWithText("No tienes especialistas vinculados").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Especialista de prueba").assertDoesNotExist()
        assertNotNull(runBlocking { db.userDao().getUserById(patient.id) })
        compose.onNodeWithContentDescription("Volver").performClick()
        compose.onNodeWithTag("patient_profile").performScrollToNode(hasText("Ver historial de 6 meses"))
        compose.onNodeWithText("Ver historial de 6 meses").performClick()
        compose.onNodeWithText("Últimos 6 meses").assertIsDisplayed()
    }
    private fun screenshot(name:String) {
        java.io.File(app.getExternalFilesDir(null),name).outputStream().use {
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
                .compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)
        }
    }
}
