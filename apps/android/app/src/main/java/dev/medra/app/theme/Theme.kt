package dev.medra.app.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable

private val DarkColorScheme =
  darkColorScheme(
    primary = FillDark,
    onPrimary = GroundDark,
    secondary = VioletDark,
    background = GroundDark,
    onBackground = InkDark,
    surface = SurfaceDark,
    onSurface = InkDark,
    surfaceVariant = SurfaceDark,
    onSurfaceVariant = InkSecondaryDark,
    surfaceContainer = RaisedDark,
  )

private val LightColorScheme =
  lightColorScheme(
    primary = FillLight,
    onPrimary = RaisedLight,
    secondary = Violet,
    background = GroundLight,
    onBackground = InkLight,
    surface = SurfaceLight,
    onSurface = InkLight,
    surfaceVariant = SurfaceLight,
    onSurfaceVariant = InkSecondaryLight,
    surfaceContainer = RaisedLight,
  )

@Composable
fun MedraTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
  MaterialTheme(colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme, typography = Typography, content = content)
}
