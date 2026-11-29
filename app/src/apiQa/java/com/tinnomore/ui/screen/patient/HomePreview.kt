package com.tinnomore.ui.screen.patient

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Density
import com.tinnomore.data.db.entity.SymptomEntry
import com.tinnomore.ui.theme.TinNoMoreTheme
import com.tinnomore.viewmodel.SymptomUiState

/** Visual previews only in the isolated QA variant. No account or record is created. */
@Preview(name="Inicio · texto 115 %",widthDp=360,heightDp=800)
@Composable
fun HomePreview() = PreviewHome(1.15f)

@Preview(name="Inicio · texto 200 %",widthDp=320,heightDp=800)
@Composable
fun HomeLargeTextPreview() = PreviewHome(2f)

@Composable
private fun PreviewHome(fontScale: Float) {
    val density=LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density,fontScale)) {
        TinNoMoreTheme {
            PatientHomeContent(null,SymptomUiState.Success(listOf(
                SymptomEntry(patientId=0,intensity=8,durationMinutes=10,sleepImpact=8,concentrationImpact=2)
            )),{},{},{},{},{},{})
        }
    }
}
