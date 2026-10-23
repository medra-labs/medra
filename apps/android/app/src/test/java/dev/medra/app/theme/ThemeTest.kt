package dev.medra.app.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Grey is the default and violet means an agent (docs/DESIGN.md). Every token of both schemes is a grey, except the violet
 * and the outcome colours of an error: a token Material fills in by itself would be its lilac.
 */
class ThemeTest {
  private fun tokens(s: ColorScheme): Map<String, Color> = mapOf(
    "primary" to s.primary, "onPrimary" to s.onPrimary, "primaryContainer" to s.primaryContainer, "onPrimaryContainer" to s.onPrimaryContainer,
    "inversePrimary" to s.inversePrimary, "onSecondary" to s.onSecondary, "secondaryContainer" to s.secondaryContainer,
    "onSecondaryContainer" to s.onSecondaryContainer, "tertiary" to s.tertiary, "onTertiary" to s.onTertiary,
    "tertiaryContainer" to s.tertiaryContainer, "onTertiaryContainer" to s.onTertiaryContainer, "background" to s.background,
    "onBackground" to s.onBackground, "surface" to s.surface, "onSurface" to s.onSurface, "surfaceVariant" to s.surfaceVariant,
    "onSurfaceVariant" to s.onSurfaceVariant, "surfaceTint" to s.surfaceTint, "inverseSurface" to s.inverseSurface,
    "inverseOnSurface" to s.inverseOnSurface, "outline" to s.outline, "outlineVariant" to s.outlineVariant,
    "surfaceBright" to s.surfaceBright, "surfaceDim" to s.surfaceDim, "surfaceContainerLowest" to s.surfaceContainerLowest,
    "surfaceContainerLow" to s.surfaceContainerLow, "surfaceContainer" to s.surfaceContainer,
    "surfaceContainerHigh" to s.surfaceContainerHigh, "surfaceContainerHighest" to s.surfaceContainerHighest,
  )

  /** How far a colour is from grey: the spread of its channels. Medra's greys lean cool by a few steps, a tint is far more. */
  private fun spread(c: Color): Float = maxOf(c.red, c.green, c.blue) - minOf(c.red, c.green, c.blue)

  @Test
  fun everyTokenOfBothSchemesIsAGreyButTheViolet() {
    for ((scheme, colors) in listOf("light" to LightColorScheme, "dark" to DarkColorScheme)) {
      for ((name, color) in tokens(colors)) assertTrue("$scheme $name is tinted: $color", spread(color) < 0.06f)
      assertTrue("$scheme secondary is the violet", spread(colors.secondary) > 0.3f)
    }
  }
}
