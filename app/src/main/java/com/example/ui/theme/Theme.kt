package com.example.ui.theme

import android.app.Activity
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat

@Immutable
data class NimaExtendedColors(
    val unreadGreen: Color = MergeGreen,
    val pulseViolet: Color = ElectricViolet,
    val softLavender: Color = SoftLavender,
    val mergeCoral: Color = WarmCoral,
    val warningAmber: Color = WarningAmber,
    val cardBorder: Color = SubtleBorder,
    val subtleText: Color = CoolSilver,
    val mutedText: Color = MutedSteel,
    val navBarColor: Color = Color(0xFF141B2E),
    val navIndicator: Color = NavIndicatorViolet,
)

val LocalNimaColors = staticCompositionLocalOf { NimaExtendedColors() }

private val NimDarkColorScheme = darkColorScheme(
    primary = ElectricViolet,
    onPrimary = Color.White,
    primaryContainer = VioletContainer,
    onPrimaryContainer = SoftLavender,
    secondary = WarmCoral,
    onSecondary = Color.White,
    secondaryContainer = CoralContainer,
    onSecondaryContainer = WarmCoral,
    tertiary = MergeGreen,
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFF143828),
    onTertiaryContainer = MergeGreen,
    background = ObsidianNight,
    onBackground = MistWhite,
    surface = MidnightNavy,
    onSurface = MistWhite,
    surfaceVariant = DeepSlate,
    onSurfaceVariant = CoolSilver,
    surfaceContainerLowest = ObsidianNight,
    surfaceContainerLow = MidnightNavy,
    surfaceContainer = DeepSlate,
    surfaceContainerHigh = ElevatedSlate,
    surfaceContainerHighest = Color(0xFF263152),
    outline = SubtleBorder,
    outlineVariant = Color(0xFF202A47),
    error = WarmCoral,
    onError = Color.White,
)

val NimaShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp)
)

@Composable
fun NimaTheme(
    content: @Composable () -> Unit,
) {
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = false
                WindowCompat.getInsetsController(window, view).isAppearanceLightNavigationBars = false
            }
        }
    }

    CompositionLocalProvider(LocalNimaColors provides NimaExtendedColors()) {
        MaterialTheme(
            colorScheme = NimDarkColorScheme,
            typography = NimaTypography,
            shapes = NimaShapes,
            content = content
        )
    }
}
