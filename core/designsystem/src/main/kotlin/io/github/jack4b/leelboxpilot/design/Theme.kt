@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package io.github.jack4b.leelboxpilot.design

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.cos
import kotlin.math.sin

private val Dark = darkColorScheme(
    primary = Color(0xFF7FDCC6), onPrimary = Color(0xFF00382E),
    primaryContainer = Color(0xFF0B4F43), onPrimaryContainer = Color(0xFFB5F2E2),
    secondary = Color(0xFFA9CCC1), onSecondary = Color(0xFF12362D),
    secondaryContainer = Color(0xFF0B4F43), onSecondaryContainer = Color(0xFFB5F2E2),
    tertiary = Color(0xFFF4BF6B), onTertiary = Color(0xFF432C00),
    tertiaryContainer = Color(0xFF5B3D00), onTertiaryContainer = Color(0xFFFFDEAA),
    error = Color(0xFFFFB4AB), onError = Color(0xFF690005),
    errorContainer = Color(0xFF6B1D18), onErrorContainer = Color(0xFFFFDAD5),
    background = Color(0xFF0D1513), onBackground = Color(0xFFDFE8E4),
    surface = Color(0xFF0D1513), onSurface = Color(0xFFDFE8E4),
    surfaceVariant = Color(0xFF222C29), onSurfaceVariant = Color(0xFFA3B1AC),
    surfaceContainerLowest = Color(0xFF060B0A), surfaceContainerLow = Color(0xFF17201E),
    surfaceContainer = Color(0xFF17201E), surfaceContainerHigh = Color(0xFF222C29),
    surfaceContainerHighest = Color(0xFF2C3734), surfaceBright = Color(0xFF2C3734), surfaceDim = Color(0xFF0D1513),
    outline = Color(0xFF7C8B86), outlineVariant = Color(0xFF33403C),
    inverseSurface = Color(0xFFDFE8E4), inverseOnSurface = Color(0xFF1B2523), inversePrimary = Color(0xFF00695A),
    surfaceTint = Color(0xFF7FDCC6),
)

private val Light = lightColorScheme(
    primary = Color(0xFF00695A), onPrimary = Color.White,
    primaryContainer = Color(0xFFA5EFDD), onPrimaryContainer = Color(0xFF00201A),
    secondary = Color(0xFF45635A), onSecondary = Color.White,
    secondaryContainer = Color(0xFFA5EFDD), onSecondaryContainer = Color(0xFF00201A),
    tertiary = Color(0xFF815500), onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFDEAA), onTertiaryContainer = Color(0xFF291800),
    error = Color(0xFFB3261E), onError = Color.White,
    errorContainer = Color(0xFFFFDAD5), onErrorContainer = Color(0xFF410002),
    background = Color(0xFFF3F8F5), onBackground = Color(0xFF141D1B),
    surface = Color(0xFFF3F8F5), onSurface = Color(0xFF141D1B),
    surfaceVariant = Color(0xFFD6E2DD), onSurfaceVariant = Color(0xFF4A5955),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFE6EEEA),
    surfaceContainer = Color(0xFFE6EEEA), surfaceContainerHigh = Color(0xFFD6E2DD),
    surfaceContainerHighest = Color(0xFFCAD8D2), surfaceBright = Color(0xFFF3F8F5), surfaceDim = Color(0xFFD0DAD6),
    outline = Color(0xFF6B7A75), outlineVariant = Color(0xFFBCCAC4),
    inverseSurface = Color(0xFF28322F), inverseOnSurface = Color(0xFFEBF2EF), inversePrimary = Color(0xFF7FDCC6),
    surfaceTint = Color(0xFF00695A),
)

/** Czarne tło wyłącza piksele AMOLED; karty zostają odróżnialne. */
private fun ColorScheme.amoled() = copy(
    background = Color.Black, surface = Color.Black, surfaceDim = Color.Black, surfaceContainerLowest = Color.Black,
    surfaceContainerLow = Color(0xFF0C1110), surfaceContainer = Color(0xFF0C1110),
    surfaceContainerHigh = Color(0xFF1A2220), surfaceContainerHighest = Color(0xFF242E2B),
)

/** Kolory przewodnie. Każdy to ta sama paleta obrócona o [turn] stopni, o tej samej jasności, więc i o tym samym kontraście. */
enum class PilotAccent(internal val turn: Float, internal val chroma: Float = 1f) {
    TEAL(0f), BLUE(70f), VIOLET(125f), ROSE(185f), ORANGE(230f), GREEN(-30f), GRAPHITE(0f, 0.12f);

    /** Próbka koloru do wyboru w ustawieniach. */
    fun sample(dark: Boolean): Color = tint((if (dark) Dark else Light).primary)

    internal fun tint(color: Color): Color {
        if (this == TEAL) return color
        val lab = color.convert(ColorSpaces.Oklab)
        val angle = Math.toRadians(turn.toDouble())
        val a = (lab.green * cos(angle) - lab.blue * sin(angle)).toFloat() * chroma
        val b = (lab.green * sin(angle) + lab.blue * cos(angle)).toFloat() * chroma
        return Color(lab.red, a, b, color.alpha, ColorSpaces.Oklab).convert(ColorSpaces.Srgb)
    }

    /** Kolor drugiej serii danych musi odróżniać się od przewodniego, a bursztyn przy pomarańczu by się z nim zlał. */
    private fun second(color: Color): Color = if (this == ORANGE) BLUE.tint(ROSE.tint(color)) else color

    fun scheme(dark: Boolean): ColorScheme = (if (dark) Dark else Light).run {
        if (this@PilotAccent == TEAL) this else copy(
            primary = tint(primary), onPrimary = tint(onPrimary), primaryContainer = tint(primaryContainer), onPrimaryContainer = tint(onPrimaryContainer),
            secondary = tint(secondary), onSecondary = tint(onSecondary), secondaryContainer = tint(secondaryContainer), onSecondaryContainer = tint(onSecondaryContainer),
            tertiary = second(tertiary), onTertiary = second(onTertiary), tertiaryContainer = second(tertiaryContainer), onTertiaryContainer = second(onTertiaryContainer),
            background = tint(background), onBackground = tint(onBackground), surface = tint(surface), onSurface = tint(onSurface),
            surfaceVariant = tint(surfaceVariant), onSurfaceVariant = tint(onSurfaceVariant),
            surfaceContainerLowest = tint(surfaceContainerLowest), surfaceContainerLow = tint(surfaceContainerLow), surfaceContainer = tint(surfaceContainer),
            surfaceContainerHigh = tint(surfaceContainerHigh), surfaceContainerHighest = tint(surfaceContainerHighest), surfaceBright = tint(surfaceBright), surfaceDim = tint(surfaceDim),
            outline = tint(outline), outlineVariant = tint(outlineVariant), inverseSurface = tint(inverseSurface), inverseOnSurface = tint(inverseOnSurface),
            inversePrimary = tint(inversePrimary), surfaceTint = tint(surfaceTint),
        )
    }
}

enum class PilotTheme { SYSTEM, LIGHT, DARK, AMOLED }

/** Wibracje przy naciśnięciach klawiszy, sterowane ustawieniem. */
val LocalHapticsEnabled = staticCompositionLocalOf { true }

val Mono = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 19.sp)

private val Type = Typography().run {
    copy(
        displaySmall = displaySmall.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp),
        headlineMedium = headlineMedium.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp),
        headlineSmall = headlineSmall.copy(fontWeight = FontWeight.Bold),
        titleLarge = titleLarge.copy(fontWeight = FontWeight.SemiBold),
        titleMedium = titleMedium.copy(fontWeight = FontWeight.SemiBold),
        titleSmall = titleSmall.copy(fontWeight = FontWeight.SemiBold),
        labelLarge = labelLarge.copy(fontWeight = FontWeight.SemiBold),
    )
}

private val PilotShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(28.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

@Composable
fun KanapilotTheme(
    theme: PilotTheme = PilotTheme.SYSTEM,
    dynamicColor: Boolean = false,
    haptics: Boolean = true,
    accent: PilotAccent = PilotAccent.TEAL,
    content: @Composable () -> Unit,
) {
    val dark = when (theme) {
        PilotTheme.SYSTEM -> isSystemInDarkTheme()
        PilotTheme.LIGHT -> false
        PilotTheme.DARK, PilotTheme.AMOLED -> true
    }
    val context = LocalContext.current
    val colors = remember(theme, dark, dynamicColor, accent, context) {
        val base = when {
            dynamicColor && dark -> dynamicDarkColorScheme(context)
            dynamicColor -> dynamicLightColorScheme(context)
            else -> accent.scheme(dark)
        }
        if (theme == PilotTheme.AMOLED) base.amoled() else base
    }
    CompositionLocalProvider(LocalHapticsEnabled provides haptics) {
        MaterialExpressiveTheme(
            colorScheme = colors,
            motionScheme = MotionScheme.expressive(),
            shapes = PilotShapes,
            typography = Type,
            content = content,
        )
    }
}

/** Kolor drugiej serii danych i ostrzeżeń. */
val ColorScheme.accent: Color get() = tertiary

val PilotColors: ColorScheme @Composable get() = MaterialTheme.colorScheme
