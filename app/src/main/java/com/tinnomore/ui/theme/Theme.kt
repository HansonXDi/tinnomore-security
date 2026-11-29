package com.tinnomore.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

// Tema claro con la paleta de marca. Los roles "surfaceContainer*" se fijan
// a mano: sin ellos Material 3 usa sus tonos lila por defecto en tarjetas y menús.
private val LightColors = lightColorScheme(
    primary              = BrandAzulHondo,
    onPrimary            = TinWhite,
    primaryContainer     = Color(0xFFD9E4EE),
    onPrimaryContainer   = Color(0xFF15283A),
    inversePrimary       = Color(0xFFA9C2DA),
    secondary            = BrandSalviaTexto,
    onSecondary          = TinWhite,
    secondaryContainer   = BrandVerdeClaro,
    onSecondaryContainer = Color(0xFF173A31),
    tertiary             = BrandSerenoTexto,
    onTertiary           = TinWhite,
    tertiaryContainer    = Color(0xFFDCE6F0),
    onTertiaryContainer  = Color(0xFF1B3550),
    background           = BrandBlancoCalido,
    onBackground         = Color(0xFF1C2833),
    surface              = BrandBlancoCalido,
    onSurface            = Color(0xFF1C2833),
    surfaceVariant       = Color(0xFFE3ECEE),
    onSurfaceVariant     = Color(0xFF4A5D70),
    surfaceTint          = BrandAzulHondo,
    inverseSurface       = Color(0xFF2B3742),
    inverseOnSurface     = Color(0xFFEEF3F6),
    error                = TinRed,
    onError              = TinWhite,
    errorContainer       = TinRedLight,
    onErrorContainer     = Color(0xFF5C1F1A),
    outline              = Color(0xFF8193A2),
    outlineVariant       = Color(0xFFD1DDE3),
    scrim                = Color(0xFF000000),
    surfaceBright        = Color(0xFFFAFCFD),
    surfaceDim           = Color(0xFFDCE4E8),
    surfaceContainerLowest  = Color(0xFFFFFFFF),
    surfaceContainerLow     = Color(0xFFF1F6F8),
    surfaceContainer        = Color(0xFFECF2F4),
    surfaceContainerHigh    = Color(0xFFE6EDF0),
    surfaceContainerHighest = Color(0xFFE0E9EC)
)

// HU-13 CA1: el modo oscuro usa fondos negros. Se mantiene Color.Black en
// background porque isTinDarkTheme() lo usa para elegir el logo.
private val DarkColors = darkColorScheme(
    primary = Color(0xFF9FC5B9), onPrimary = Color(0xFF0F2C24),
    primaryContainer = Color(0xFF243B48), onPrimaryContainer = Color(0xFFD7E5EC),
    inversePrimary = BrandAzulHondo,
    secondary = Color(0xFFA9C8BD), onSecondary = Color(0xFF12322A),
    secondaryContainer = Color(0xFF263E37), onSecondaryContainer = Color(0xFFD4E7DF),
    tertiary = Color(0xFFA9C2DA), onTertiary = Color(0xFF13304A),
    tertiaryContainer = Color(0xFF253A50), onTertiaryContainer = Color(0xFFD7E4F1),
    background = Color.Black, onBackground = Color(0xFFEDF1F4),
    surface = Color(0xFF0E1216), onSurface = Color(0xFFEDF1F4),
    surfaceVariant = Color(0xFF263039), onSurfaceVariant = Color(0xFFC6D0DA),
    surfaceTint = Color(0xFF9FC5B9),
    inverseSurface = Color(0xFFE3E9ED), inverseOnSurface = Color(0xFF1F2830),
    error = Color(0xFFF0B3AC), onError = Color(0xFF561D17),
    errorContainer = Color(0xFF4A2B28), onErrorContainer = Color(0xFFF3D3CF),
    outline = Color(0xFF8E99A5), outlineVariant = Color(0xFF3B454F),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFF2A3239), surfaceDim = Color(0xFF0B0E11),
    surfaceContainerLowest = Color(0xFF07090B),
    surfaceContainerLow = Color(0xFF12171C),
    surfaceContainer = Color(0xFF161C22),
    surfaceContainerHigh = Color(0xFF1C232A),
    surfaceContainerHighest = Color(0xFF232B33)
)

// Formas suaves del manual (píldoras y esquinas amplias). Los botones de
// Material 3 ya son píldora; esto redondea tarjetas, diálogos y hojas.
val TinShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small      = RoundedCornerShape(12.dp),
    medium     = RoundedCornerShape(18.dp),
    large      = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp)
)

@Composable
fun isTinDarkTheme(): Boolean = MaterialTheme.colorScheme.background == Color.Black

@Composable
fun TinNoMoreTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = when(com.tinnomore.sprint3.appearancePreference()) {
            com.tinnomore.sprint3.Appearance.DARK -> DarkColors
            com.tinnomore.sprint3.Appearance.LIGHT -> LightColors
            com.tinnomore.sprint3.Appearance.SYSTEM -> if(isSystemInDarkTheme()) DarkColors else LightColors
        },
        typography  = Typography,
        shapes      = TinShapes,
        content     = content
    )
}
