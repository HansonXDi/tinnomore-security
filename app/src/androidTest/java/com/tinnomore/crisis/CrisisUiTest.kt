package com.tinnomore.crisis

import com.tinnomore.ui.theme.TinNoMoreTheme
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CrisisUiTest {
    @get:Rule val compose=createComposeRule()
    private fun screenshot(name: String) {
        val context=androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        java.io.File(context.getExternalFilesDir(null),name).outputStream().use {
            compose.onRoot().captureToImage().asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)
        }
    }

    @Test fun saveImmediatelyShowsCrisisInHistoryWithoutTokenFields() {
        val pid=System.nanoTime().ushr(1)
        compose.setContent { TinNoMoreTheme { CrisisQuickScreen(pid,{}, {}) } }
        compose.onNodeWithTag("analyze_noise").assertIsDisplayed()
        screenshot("crisis-form-v2.png")
        compose.onNodeWithText("Token personal").assertDoesNotExist()
        compose.onNodeWithText("Vincular o renovar sincronización").assertDoesNotExist()
        compose.onNodeWithTag("crisis_content").performScrollToNode(hasTestTag("save_crisis"))
        compose.onNodeWithTag("save_crisis").performClick()
        compose.waitUntil(15000) { compose.onAllNodesWithText("Guardado local").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Ver mi registro").performClick()
        compose.onNodeWithTag("crisis_content").performScrollToNode(hasText("Crisis registrada"))
        compose.onNodeWithText("Crisis registrada").assertIsDisplayed()
        compose.onNodeWithText("5/10").assertIsDisplayed()
        compose.onNodeWithText("Guardado en tu teléfono").assertIsDisplayed()
        screenshot("crisis-history-v2.png")
    }

    @Test fun noiseActionOpensExistingAnalysisScreen() {
        compose.setContent { TinNoMoreTheme { CrisisQuickScreen(System.nanoTime().ushr(1),{}, {}) } }
        compose.onNodeWithTag("analyze_noise").performClick()
        compose.onNodeWithText("ANALIZAR AMBIENTE").assertIsDisplayed()
    }
}
