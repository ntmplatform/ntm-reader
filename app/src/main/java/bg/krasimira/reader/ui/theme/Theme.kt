package bg.krasimira.reader.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import bg.krasimira.reader.R

/** Fixed brand palette from design/: no dynamic color. */
internal object Lyra {
    val Indigo = Color(0xFF2F3A8F)
    val Ink = Color(0xFF16182E)
    val Muted = Color(0xFF565B73)
    val Amber = Color(0xFFF0A73A)
    val AmberLight = Color(0xFFF6C46E)
    val Highlight = Color(0xFFFCEBCB)
    val HighlightDark = Color(0xFF3A3420)
    val Read = Color(0xFF8A8EA6)
    val Night = Color(0xFF12142A)
    val NightSurface = Color(0xFF1D2040)
    val NightVariant = Color(0xFF32365C)
    val NightMuted = Color(0xFFA9ADC9)
    val OnIndigoMuted = Color(0xFFD5D9F5)
    val Divider = Color(0xFFEDEEF4)
    val Handle = Color(0xFFC9CCDA)
    val CoverPalette = listOf(Color(0xFF7A2E2E), Color(0xFF2F5D50), Color(0xFF8A5A1F), Color(0xFF34406E), Color(0xFF4A3A5E), Color(0xFF5A4632))
}

internal val Literata = FontFamily(
    Font(R.font.literata_regular, FontWeight.Normal),
    Font(R.font.literata_medium, FontWeight.Medium),
    Font(R.font.literata_semibold, FontWeight.SemiBold),
    Font(R.font.literata_bold, FontWeight.Bold),
)

private val LightColors = lightColorScheme(
    background = Color(0xFFF4F5F9), surface = Color.White, onBackground = Lyra.Ink, onSurface = Lyra.Ink,
    surfaceVariant = Color(0xFFE3E5EE), onSurfaceVariant = Lyra.Muted, outline = Color(0xFFD3D6E3), outlineVariant = Color(0xFFE3E5EE),
    primary = Lyra.Indigo, onPrimary = Color.White, primaryContainer = Color(0xFFE6E8F7), onPrimaryContainer = Lyra.Indigo,
    secondaryContainer = Color(0xFFDCDFF4), onSecondaryContainer = Lyra.Indigo,
    tertiary = Lyra.Amber, onTertiary = Lyra.Ink, tertiaryContainer = Lyra.AmberLight, onTertiaryContainer = Lyra.Ink,
    surfaceContainerLow = Color.White, surfaceContainer = Color.White, surfaceContainerHigh = Color.White,
)

private val DarkColors = darkColorScheme(
    background = Lyra.Night, surface = Lyra.NightSurface, surfaceVariant = Lyra.NightVariant,
    onBackground = Color.White, onSurface = Color.White, onSurfaceVariant = Lyra.NightMuted,
    outline = Lyra.NightVariant, outlineVariant = Lyra.NightVariant,
    primary = Color(0xFFB9C0F2), onPrimary = Lyra.Night, primaryContainer = Lyra.NightVariant, onPrimaryContainer = Color.White,
    secondaryContainer = Lyra.NightVariant, onSecondaryContainer = Color.White,
    tertiary = Lyra.Amber, onTertiary = Lyra.Night, tertiaryContainer = Lyra.AmberLight, onTertiaryContainer = Lyra.Night,
    surfaceContainerLow = Lyra.NightSurface, surfaceContainer = Lyra.NightSurface, surfaceContainerHigh = Lyra.NightSurface,
)

private val LyraTypography = Typography(
    headlineLarge = TextStyle(fontFamily = Literata, fontWeight = FontWeight.SemiBold, fontSize = 30.sp, letterSpacing = (-0.3).sp),
    headlineMedium = TextStyle(fontFamily = Literata, fontWeight = FontWeight.SemiBold, fontSize = 24.sp),
    headlineSmall = TextStyle(fontFamily = Literata, fontWeight = FontWeight.SemiBold, fontSize = 22.sp),
    titleMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 16.sp),
    titleSmall = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 15.sp),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 1.5.em),
    bodyMedium = TextStyle(fontSize = 15.sp),
    bodySmall = TextStyle(fontSize = 13.sp),
    labelLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 15.sp),
    labelMedium = TextStyle(fontSize = 12.sp),
    labelSmall = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 12.sp, letterSpacing = 0.5.sp),
)

/** True while the current subtree is drawn in the dark scheme. */
internal val LocalDark = staticCompositionLocalOf { false }

@Composable
internal fun LyraTheme(theme: String?, forceDark: Boolean = false, content: @Composable (Boolean) -> Unit) {
    val dark = forceDark || when (theme) { "dark" -> true; "light" -> false; else -> isSystemInDarkTheme() }
    MaterialTheme(colorScheme = if (dark) DarkColors else LightColors, typography = LyraTypography) {
        CompositionLocalProvider(LocalDark provides dark) { content(dark) }
    }
}
