package com.tinnomore.accounts

import android.app.Application
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tinnomore.data.SessionManager
import com.tinnomore.data.account.PasswordHasher
import com.tinnomore.data.db.AppDatabase
import com.tinnomore.data.db.entity.User
import com.tinnomore.data.db.entity.UserRole
import com.tinnomore.ui.screen.admin.AdminScreen
import com.tinnomore.ui.screen.auth.LoginScreen
import com.tinnomore.ui.screen.auth.RegisterScreen
import com.tinnomore.ui.theme.TinNoMoreTheme
import com.tinnomore.viewmodel.AdminViewModel
import com.tinnomore.viewmodel.AuthViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import com.tinnomore.data.remote.*
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.MockResponse
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class AccountUiTest {
    @get:Rule val compose = createComposeRule()
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val dao = AppDatabase.getDatabase(app).userDao()
    private val session = SessionManager(app)
    private val store = ViewModelStore()
    private val createdIds = mutableListOf<Long>()
    private var previousSession: Long? = null
    private val unique = System.nanoTime().ushr(1).toString()
    private lateinit var api: ApiRuntime
    private lateinit var server: MockWebServer

    @Before fun prepareSession() = runBlocking {
        check(app.packageName.endsWith(".apiqa")) { "Use isolated apiQa tests" }
        androidx.work.WorkManager.getInstance(app).cancelAllWork().result.get()
        server=MockWebServer(); server.start()
        api=ApiRuntime(app,AppDatabase.getDatabase(app),ApiClient(server.url("/").toString()),false)
        ApiRuntime.instance=api
        api.credentials.clear()
        previousSession = session.savedUserId.first()
        session.clearSession()
    }
    @After fun cleanTemporaryAccounts() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync { store.clear() }
        runBlocking {
            api.credentials.clear()
            createdIds.distinct().forEach { id -> dao.getUserById(id)?.let { dao.delete(it) } }
            previousSession?.let { session.saveSession(it) } ?: session.clearSession()
        }
        server.shutdown()
    }

    @Test fun loginOpensRegistrationAndValidSignupStartsPatientSession() {
        val remote=UUID.randomUUID().toString()
        val userJson="""{"userid":"$remote","nombre":"Paciente de prueba","rut":"22222222-2","correo":"ui.$unique@example.com","tipo":"paciente"}"""
        server.enqueue(MockResponse().setResponseCode(201).setBody(userJson))
        server.enqueue(MockResponse().setBody("""{"access_token":"test-token","expires_in":900}"""))
        server.enqueue(MockResponse().setBody(userJson))
        val auth = AuthViewModel(app).also { store.put("auth", it) }
        compose.setContent {
            var registration by remember { mutableStateOf(false) }
            TinNoMoreTheme {
                if (registration) RegisterScreen(auth, onRegistered = { createdIds.add(it.id) }, onBack = { registration = false })
                else LoginScreen(auth, onLoginSuccess = {}, onRegister = { registration = true })
            }
        }
        compose.onNodeWithText("Registrarme").performScrollTo().performClick()
        compose.onNodeWithText("Registro").assertIsDisplayed()
        compose.onNodeWithText("Nombre completo").performScrollTo().performTextInput("Paciente de prueba")
        compose.onNodeWithText("RUT", substring = false).performScrollTo().performTextInput("22.222.222-2")
        compose.onNodeWithText("Correo electrónico").performScrollTo().performTextInput("ui.$unique@example.com")
        compose.onNodeWithText("Contraseña", substring = false).performScrollTo().performTextInput("ClaveSegura2026!")
        compose.onNodeWithText("Confirmar contraseña").performScrollTo().performTextInput("ClaveSegura2026!")
        screenshot("registro-v3.png")
        compose.onNodeWithText("Crear Cuenta").performScrollTo().performClick()
        compose.waitUntil(30_000) { auth.currentUser.value != null }
        val user = auth.currentUser.value!!
        createdIds.add(user.id)
        assertEquals(UserRole.PATIENT, user.role)
        assertEquals(user.id, runBlocking { session.savedUserId.first() })
        assertEquals("!REMOTE_ACCOUNT!",runBlocking { dao.getUserById(user.id)!! }.password)
        assertEquals(remote,runBlocking { api.remote(user.id) })
    }

    @Test fun adminSearchesNameRutAndEmailWithReadableActionsAtLargeFontSize() {
        val admin = runBlocking {
            val user = User(name = "Administrador de prueba", rut = "ui-admin-$unique", email = "admin.$unique@example.com", password = "legacy-test", role = UserRole.ADMIN)
            user.copy(id = dao.insert(user)).also { createdIds.add(it.id); session.saveSession(it.id) }
        }
        runBlocking {
            createdIds.add(dao.insert(User(name = "José Pérez Muñoz", rut = "12340678-K", email = "visible.$unique@example.com", password = "legacy-test", role = UserRole.PATIENT)))
            createdIds.forEach { api.cache.user(ApiUserLink(it,UUID.randomUUID().toString())) }
        }
        val vm = AdminViewModel(app).also { store.put("admin", it) }
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 2f)) {
                TinNoMoreTheme { AdminScreen(admin, {}, vm) }
            }
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("admin-directory").fetchSemanticsNodes().isNotEmpty() }
        fun search(query: String) {
            compose.onNodeWithTag("admin-directory").performScrollToNode(hasTestTag("admin-search"))
            compose.onNodeWithTag("admin-search").performTextReplacement(query)
            compose.onNodeWithTag("admin-search").performImeAction()
        }
        listOf("jose perez", "12.340.678-k", "VISIBLE.$unique@EXAMPLE.COM").forEach { query ->
            search(query)
            compose.onNodeWithTag("admin-directory").performScrollToNode(hasText("José Pérez Muñoz"))
            compose.onNodeWithText("José Pérez Muñoz").assertIsDisplayed()
            compose.onNodeWithText(admin.email).assertDoesNotExist()
        }
        compose.onNodeWithTag("admin-directory").performScrollToNode(hasText("Actualizar contraseña"))
        compose.onNodeWithText("Actualizar contraseña").assertIsDisplayed()
        screenshot("admin-accesible-v042.png")
        search("no-existe-$unique@example.com")
        compose.onNodeWithTag("admin-directory").performScrollToNode(hasText("No se han encontrado usuarios con ese criterio"))
        compose.onNodeWithText("No se han encontrado usuarios con ese criterio").assertIsDisplayed()
        compose.onNodeWithText("José Pérez Muñoz").assertDoesNotExist()
    }

    private fun screenshot(name: String) {
        java.io.File(app.getExternalFilesDir(null), name).outputStream().use {
            compose.onRoot().captureToImage().asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
    }
}
