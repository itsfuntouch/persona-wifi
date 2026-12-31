package com.example.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

private val DarkColorScheme = darkColorScheme(
    primary = AccentTealDark,
    onPrimary = ObsidianBg,
    primaryContainer = AccentTealContainerDark,
    onPrimaryContainer = AccentTealDark,
    secondary = SteelBlueDark,
    onSecondary = ObsidianBg,
    secondaryContainer = SteelBlueContainerDark,
    onSecondaryContainer = SteelBlueDark,
    tertiary = MutedAmberDark,
    onTertiary = ObsidianBg,
    tertiaryContainer = MutedAmberContainerDark,
    onTertiaryContainer = MutedAmberDark,
    error = MutedErrorDark,
    onError = ObsidianBg,
    errorContainer = MutedErrorContainerDark,
    onErrorContainer = MutedErrorDark,
    background = ObsidianBg,
    onBackground = ChalkPrimary,
    surface = GraphiteSurface,
    onSurface = ChalkPrimary,
    surfaceVariant = SlateVariantDark,
    onSurfaceVariant = AshSecondary,
    outline = AshSecondary,
    outlineVariant = HairlineDark
)

private val LightColorScheme = lightColorScheme(
    primary = AccentTealLight,
    onPrimary = Color.White,
    primaryContainer = AccentTealContainerLight,
    onPrimaryContainer = AccentTealLight,
    secondary = SteelBlueLight,
    onSecondary = Color.White,
    secondaryContainer = SteelBlueContainerLight,
    onSecondaryContainer = SteelBlueLight,
    tertiary = MutedAmberLight,
    onTertiary = Color.White,
    tertiaryContainer = MutedAmberContainerLight,
    onTertiaryContainer = MutedAmberLight,
    error = MutedErrorLight,
    onError = Color.White,
    errorContainer = MutedErrorContainerLight,
    onErrorContainer = MutedErrorLight,
    background = PaperBg,
    onBackground = InkPrimary,
    surface = PureSurface,
    onSurface = InkPrimary,
    surfaceVariant = StoneVariant,
    onSurfaceVariant = InkSecondary,
    outline = InkSecondary,
    outlineVariant = HairlineLight
)

val MinimalShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun MyApplicationTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> DarkColorScheme
        else -> LightColorScheme
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        shapes = MinimalShapes,
        content = content
    )
}
