package com.tinnomore.usability

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tinnomore.data.remote.ApiSyncControl
import com.tinnomore.ui.components.AppTopBar
import com.tinnomore.ui.components.TherapySaveBar
import com.tinnomore.ui.theme.TinNoMoreTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
@OptIn(ExperimentalMaterial3Api::class)
class TopBarUiTest {
    @get:Rule val compose=createComposeRule()
    @Test fun syncStaysAtScreenCenterWithAsymmetricActionsAndKeepsOfflineStatusAvailable() {
        var title by mutableStateOf("Terapia sonora")
        var fontScale by mutableFloatStateOf(1f)
        var calls=0
        compose.setContent {
            val density=LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density,fontScale)) {
                TinNoMoreTheme {
                    Column {
                        AppTopBar(title={ Text(title) },navigationIcon={ IconButton({}) { Icon(Icons.AutoMirrored.Filled.ArrowBack,"Volver") } },
                            actions={ repeat(2) { IconButton({}) { Icon(Icons.Default.Settings,"Ajustes $it") } } },
                            syncAction={ ApiSyncControl("Sin conexión. Tus registros locales se conservan.",false) { calls++ } })
                        TherapySaveBar(1000,null,true,false,null,{})
                    }
                }
            }
        }
        for(scale in listOf(1f,2f)) for(label in listOf("Terapia sonora","Administración","Panel Especialista")) {
            compose.runOnIdle { fontScale=scale; title=label }
            val bar=compose.onNodeWithTag("app_top_bar").fetchSemanticsNode().boundsInRoot
            val button=compose.onNodeWithTag("server_sync_button").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            assertEquals(bar.center.x,button.center.x,1f)
            val values=compose.onNodeWithTag("therapy_save_values").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            assertEquals(bar.center.x,values.center.x,1f)
        }
        compose.runOnIdle { fontScale=1f; title="Terapia sonora" }
        screenshot("barra-y-guardar-043.png")
        compose.onNodeWithTag("server_sync_button").performClick()
        assertEquals(1,calls)
        compose.onNodeWithTag("server_sync_status").assertTextEquals("Sin conexión. Tus registros locales se conservan.")
        compose.onNodeWithText("Actualización solicitada. Esperará conexión y el término de las tareas pendientes.").assertIsDisplayed()
        screenshot("estado-servidor-043.png")
        compose.onNodeWithText("Cerrar").performClick()
    }
    private fun screenshot(name: String) {
        compose.waitForIdle()
        android.os.SystemClock.sleep(300) // Allow the native window to present the final frame.
        val context=ApplicationProvider.getApplicationContext<android.content.Context>()
        File(context.getExternalFilesDir(null),name).outputStream().use {
            InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
                .compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)
        }
    }
}
