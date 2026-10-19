package dev.medra.app.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import dev.medra.app.data.ThemeStore
import dev.medra.app.settings.ThemeMode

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

/** The look the person chose ([mode]), whether it is dark right now ([dark]), and how to change it. */
class ThemeChoice(val mode: ThemeMode, val dark: Boolean, val choose: (ThemeMode) -> Unit)

/**
 * The one place that says whether Medra is light or dark. [MedraTheme] sets it; everything that draws differently in the dark
 * reads `LocalTheme.current.dark` instead of asking the system, so the person's choice reaches every screen at once.
 */
val LocalTheme = staticCompositionLocalOf { ThemeChoice(ThemeMode.System, dark = false) {} }

/** Medra's colours and type, light or dark as the person chose in Customize (`ThemeStore`); System follows the phone. */
@Composable
fun MedraTheme(content: @Composable () -> Unit) {
  val context = LocalContext.current
  val store = remember { ThemeStore.get(context) }
  val mode by store.mode.collectAsState()
  val dark = mode.isDark(isSystemInDarkTheme())
  // The status bar's icons follow the look Medra shows, not the phone's mode, or they would vanish on a forced light or dark.
  val view = LocalView.current
  if (!view.isInEditMode) {
    SideEffect {
      (context as? Activity)?.window?.let { window ->
        WindowCompat.getInsetsController(window, view).apply {
          isAppearanceLightStatusBars = !dark
          isAppearanceLightNavigationBars = !dark
        }
      }
    }
  }
  CompositionLocalProvider(LocalTheme provides ThemeChoice(mode, dark, store::set)) {
    MaterialTheme(colorScheme = if (dark) DarkColorScheme else LightColorScheme, typography = Typography, content = content)
  }
}
