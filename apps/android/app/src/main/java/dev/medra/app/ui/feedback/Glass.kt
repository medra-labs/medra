package dev.medra.app.ui.feedback

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape

/**
 * The veil of elastic-ui's `glass` and `glass-strong`: the material for what sits over colour (the aurora, a photo).
 * Light mode is white at 55% (72% when strong); dark mode white at 8% (a near-black veil at 55% when strong).
 */
internal fun glassVeil(dark: Boolean, strong: Boolean): Color = when {
  strong && dark -> Color(18, 18, 20).copy(alpha = 0.55f)
  strong -> Color.White.copy(alpha = 0.72f)
  dark -> Color.White.copy(alpha = 0.08f)
  else -> Color.White.copy(alpha = 0.55f)
}

/**
 * Glass for what sits over the aurora: a veil of white that lets the colour through, never a solid panel cut into it and
 * never a dark fill over a light. Android cannot blur what is behind a surface without redrawing it every frame, which is
 * what elastic-ui also avoids on a touch screen, so the veil is all of it here; no shadow is added. [strong] is for text
 * over a photo. Do not put glass inside glass.
 */
@Composable
fun Modifier.glass(shape: Shape, strong: Boolean = false): Modifier {
  val veil = glassVeil(isSystemInDarkTheme(), strong)
  return clip(shape).drawBehind { drawRect(veil) }
}
