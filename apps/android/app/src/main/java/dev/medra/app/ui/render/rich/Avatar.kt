package dev.medra.app.ui.render.rich

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import dev.medra.app.theme.Violet
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.open
import dev.medra.app.ui.render.lucide

/**
 * A plain circle on the surface tone. An agent shows its icon; with no icon, a head and shoulders, never initials.
 * While an agent is [working] the circle has the violet ring: violet is only where an agent is. The ring space is
 * always reserved, so the circle does not move when the ring comes and goes.
 */
@Composable
fun MedraAvatar(icon: String?, name: String, size: Dp, modifier: Modifier = Modifier, working: Boolean = false, tone: Color = MaterialTheme.colorScheme.surfaceContainer) {
  val look = LocalRichLook.current
  val ring by animateColorAsState(if (working) Violet else Violet.copy(alpha = 0f), LocalMotion.current.open(), label = "ring")
  val painter = lucide(icon)
  Box(modifier.size(size).border(look.ringWidth, ring, CircleShape).padding(look.ringWidth + look.ringGap).clip(CircleShape).background(tone), contentAlignment = Alignment.Center) {
    if (painter != null) Icon(painter, name, Modifier.size(size * 0.4f), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    else Silhouette(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f))
  }
}

@Composable
private fun Silhouette(color: Color) {
  Canvas(Modifier.fillMaxSize()) {
    val w = size.width
    drawCircle(color, w * 0.17f, Offset(w / 2, w * 0.40f))
    drawCircle(color, w * 0.36f, Offset(w / 2, w * 1.0f))
  }
}
