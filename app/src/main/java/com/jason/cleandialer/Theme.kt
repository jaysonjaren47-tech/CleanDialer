package com.jason.cleandialer

import androidx.compose.material3.Typography
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp

/** Inter is a free (OFL) typeface that is the closest match to Apple's San Francisco look. */
val InterFamily = FontFamily(
    Font(R.font.inter_regular, FontWeight.Normal),
    Font(R.font.inter_medium, FontWeight.Medium),
    Font(R.font.inter_semibold, FontWeight.SemiBold),
    Font(R.font.inter_bold, FontWeight.Bold),
)

data class DialerColors(
    val background: Color,
    val surface: Color,      // search bar, grouped rows
    val text: Color,
    val secondary: Color,
    val accent: Color,       // blue
    val key: Color,          // keypad buttons
    val divider: Color,
    val missed: Color,
    val green: Color,
    val red: Color,
    val bar: Color,          // bottom tab bar
    val barSelected: Color,
    val isDark: Boolean,
)

val DarkPalette = DialerColors(
    background = Color(0xFF000000),
    surface = Color(0xFF1C1C1E),
    text = Color(0xFFFFFFFF),
    secondary = Color(0xFF8E8E93),
    accent = Color(0xFF0A84FF),
    key = Color(0xFF2C2C2E),
    divider = Color(0xFF2C2C2E),
    missed = Color(0xFFFF453A),
    green = Color(0xFF248A3D),
    red = Color(0xFFD70015),
    bar = Color(0xFF1C1C1E),
    barSelected = Color(0xFF0A0A0C),
    isDark = true,
)

val LightPalette = DialerColors(
    background = Color(0xFFF2F2F7),
    surface = Color(0xFFE3E3E8),
    text = Color(0xFF000000),
    secondary = Color(0xFF6C6C70),
    accent = Color(0xFF007AFF),
    key = Color(0xFFE5E5EA),
    divider = Color(0xFFD1D1D6),
    missed = Color(0xFFFF3B30),
    green = Color(0xFF34C759),
    red = Color(0xFFFF3B30),
    bar = Color(0xFFFFFFFF),
    barSelected = Color(0xFFE5E5EA),
    isDark = false,
)

val LocalDialerColors = staticCompositionLocalOf { DarkPalette }

/** Shortcut so screens can write `colors.text` instead of reaching into CompositionLocal. */
val colors: DialerColors
    @Composable get() = LocalDialerColors.current

private fun appTypography(bold: Boolean): Typography {
    val base = Typography()
    fun TextStyle.app() = copy(fontFamily = InterFamily, fontWeight = if (bold) FontWeight.Medium else fontWeight)
    return Typography(
        displayLarge = base.displayLarge.app(),
        displayMedium = base.displayMedium.app(),
        displaySmall = base.displaySmall.app(),
        headlineLarge = base.headlineLarge.app(),
        headlineMedium = base.headlineMedium.app(),
        headlineSmall = base.headlineSmall.app(),
        titleLarge = base.titleLarge.app(),
        titleMedium = base.titleMedium.app(),
        titleSmall = base.titleSmall.app(),
        bodyLarge = base.bodyLarge.app(),
        bodyMedium = base.bodyMedium.app(),
        bodySmall = base.bodySmall.app(),
        labelLarge = base.labelLarge.app(),
        labelMedium = base.labelMedium.app(),
        labelSmall = base.labelSmall.app(),
    )
}

@Composable
fun DialerTheme(content: @Composable () -> Unit) {
    val dark = when (AppSettings.themeMode) {
        ThemeMode.System -> isSystemInDarkTheme()
        ThemeMode.Light -> false
        ThemeMode.Dark -> true
    }
    val palette = if (dark) DarkPalette else LightPalette

    // Font Size option multiplies the phone's own text-size setting.
    val base = LocalDensity.current
    val density = Density(base.density, base.fontScale * AppSettings.fontSize.scale)

    CompositionLocalProvider(
        LocalDialerColors provides palette,
        LocalDensity provides density,
    ) {
        val scheme = (if (dark) darkColorScheme() else lightColorScheme()).copy(
            primary = palette.accent, onPrimary = Color.White,
            background = palette.background, onBackground = palette.text,
            surface = palette.surface, onSurface = palette.text, onSurfaceVariant = palette.secondary,
            surfaceContainerLow = palette.surface, surfaceContainer = palette.surface,
            surfaceContainerHigh = palette.surface, surfaceContainerHighest = palette.key,
            secondaryContainer = palette.key, outline = palette.divider,
        )
        MaterialTheme(colorScheme = scheme, typography = appTypography(AppSettings.boldText)) {
            ProvideTextStyle(
                TextStyle(
                    fontFamily = InterFamily,
                    fontWeight = if (AppSettings.boldText) FontWeight.Medium else FontWeight.Normal,
                )
            ) { content() }
        }
    }
}

/**
 * "Liquid Glass" look: a translucent tinted surface with a soft top highlight and a bright rim.
 * With the option off it is a plain solid surface.
 */
@Composable
fun Modifier.glass(shape: Shape = RoundedCornerShape(36.dp), tint: Color = colors.bar): Modifier {
    if (!AppSettings.liquidGlass) return this.clip(shape).background(tint)
    val dark = colors.isDark
    // A thin backing keeps text readable; the liquid glass on top supplies the light and the rim.
    return this
        .clip(shape)
        .background(tint.copy(alpha = if (dark) 0.6f else 0.75f))
        .liquidGlass(shape, tint = if (dark) Color.White else Color.Gray)
}

/** The selected part of a switcher is a clear drop of glass. */
@Composable
fun Modifier.selectedGlass(selected: Boolean): Modifier {
    val shape = RoundedCornerShape(50)
    return if (!selected) clip(shape)
    else if (!AppSettings.liquidGlass) clip(shape).background(colors.key)
    else liquidGlass(shape, tint = if (colors.isDark) Color.White else Color.Gray)
}
