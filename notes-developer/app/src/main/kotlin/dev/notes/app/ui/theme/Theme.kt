package dev.notes.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.RoundedCornerShape
import dev.notes.app.data.Appearance

/** Design tokens taken from the product brief. Dark mode uses layered slate surfaces, never pure black. */
@Immutable
class NotesColors(
    val background: Color,
    val surface: Color,
    val elevated: Color,
    val toolbar: Color,
    val text: Color,
    val textSecondary: Color,
    val border: Color,
    val accent: Color,
    val accent2: Color,
    val destructive: Color,
    val isDark: Boolean,
)

val DarkTokens = NotesColors(
    background = Color(0xFF101318),
    surface = Color(0xFF171C23),
    elevated = Color(0xFF202731),
    toolbar = Color(0xFF242D38),
    text = Color(0xFFF4F5F7),
    textSecondary = Color(0xFFA6AFBA),
    border = Color(0xFF303946),
    accent = Color(0xFF83AFC8),
    accent2 = Color(0xFF8FBBAE),
    destructive = Color(0xFFD77D7D),
    isDark = true,
)

val LightTokens = NotesColors(
    background = Color(0xFFFAF9F6),
    surface = Color(0xFFF1F0EC),
    elevated = Color(0xFFFFFFFF),
    toolbar = Color(0xFFFFFFFF),
    text = Color(0xFF24282E),
    textSecondary = Color(0xFF717984),
    // The brief gives no light border or destructive colour; these are derived and should be reviewed.
    border = Color(0xFFDEDCD5),
    accent = Color(0xFF527A91),
    accent2 = Color(0xFF4F8576),
    destructive = Color(0xFFB85C5C),
    isDark = false,
)

val LocalNotesColors = staticCompositionLocalOf { DarkTokens }

object Notes {
    val colors: NotesColors
        @Composable @ReadOnlyComposable get() = LocalNotesColors.current
}

/**
 * Typography uses the system sans-serif until Inter or Manrope font files are added under res/font
 * (see README). Swap [Family] for FontFamily(Font(R.font.inter_regular), ...) once they are bundled.
 */
private val Family = FontFamily.SansSerif

private val NotesTypography = Typography(
    headlineMedium = TextStyle(fontFamily = Family, fontWeight = FontWeight.SemiBold, fontSize = 28.sp, lineHeight = 34.sp),
    titleLarge = TextStyle(fontFamily = Family, fontWeight = FontWeight.SemiBold, fontSize = 20.sp, lineHeight = 26.sp),
    titleMedium = TextStyle(fontFamily = Family, fontWeight = FontWeight.Medium, fontSize = 16.sp, lineHeight = 22.sp),
    bodyLarge = TextStyle(fontFamily = Family, fontSize = 16.sp, lineHeight = 22.sp),
    bodyMedium = TextStyle(fontFamily = Family, fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontFamily = Family, fontSize = 12.sp, lineHeight = 16.sp),
    labelLarge = TextStyle(fontFamily = Family, fontWeight = FontWeight.Medium, fontSize = 14.sp),
    labelMedium = TextStyle(fontFamily = Family, fontWeight = FontWeight.Medium, fontSize = 12.sp),
)

private val NotesShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(18.dp),
)

@Composable
fun NotesTheme(appearance: Appearance, content: @Composable () -> Unit) {
    val dark = when (appearance) {
        Appearance.SYSTEM -> isSystemInDarkTheme()
        Appearance.DARK -> true
        Appearance.LIGHT -> false
    }
    val t = if (dark) DarkTokens else LightTokens
    val scheme = if (dark) {
        darkColorScheme(
            primary = t.accent, onPrimary = Color(0xFF0B1A22), secondary = t.accent2, onSecondary = Color(0xFF0B1A22),
            background = t.background, onBackground = t.text, surface = t.surface, onSurface = t.text,
            surfaceVariant = t.elevated, onSurfaceVariant = t.textSecondary, outline = t.border,
            error = t.destructive, surfaceContainer = t.elevated, surfaceContainerHigh = t.elevated, surfaceContainerHighest = t.toolbar,
        )
    } else {
        lightColorScheme(
            primary = t.accent, onPrimary = Color.White, secondary = t.accent2, onSecondary = Color.White,
            background = t.background, onBackground = t.text, surface = t.background, onSurface = t.text,
            surfaceVariant = t.surface, onSurfaceVariant = t.textSecondary, outline = t.border,
            error = t.destructive, surfaceContainer = t.surface, surfaceContainerHigh = t.elevated, surfaceContainerHighest = t.elevated,
        )
    }
    CompositionLocalProvider(LocalNotesColors provides t) {
        MaterialTheme(colorScheme = scheme, typography = NotesTypography, shapes = NotesShapes, content = content)
    }
}
