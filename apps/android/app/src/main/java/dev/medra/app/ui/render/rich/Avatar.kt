package dev.medra.app.ui.render.rich

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import dev.medra.app.settings.AvatarState
import dev.medra.app.ui.agents.AgentAvatar
import dev.medra.app.ui.agents.LocalAvatarSettings
import dev.medra.app.ui.render.lucide

/**
 * A plain circle on the surface tone, for whoever is not an agent (see [PieceAvatar]). It shows its icon; with no icon, a
 * head and shoulders, never initials. It is never violet: violet is only where an agent is.
 */
@Composable
fun MedraAvatar(icon: String?, name: String, size: Dp, modifier: Modifier = Modifier, tone: Color = MaterialTheme.colorScheme.surfaceContainer) {
  val painter = lucide(icon)
  Box(modifier.size(size).clip(CircleShape).background(tone), contentAlignment = Alignment.Center) {
    if (painter != null) Icon(painter, name, Modifier.size(size * 0.4f), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    else Silhouette(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f))
  }
}

/**
 * Who a generated screen shows: an [agent] is drawn as the agents are everywhere else ([AgentAvatar], its detail from its
 * [icon], working or paused as the piece says), and anyone or anything else (a person, a connection, an app) as the plain
 * circle with its icon.
 */
@Composable
fun PieceAvatar(icon: String?, name: String, size: Dp, agent: Boolean, modifier: Modifier = Modifier, working: Boolean = false, paused: Boolean = false, tone: Color = MaterialTheme.colorScheme.surfaceContainer) {
  if (!agent) return MedraAvatar(icon, name, size, modifier, tone = tone)
  val settings = LocalAvatarSettings.current
  val state = when {
    paused -> settings.pausedAs
    working -> AvatarState.Working
    else -> AvatarState.Idle
  }
  AgentAvatar("", icon, state, size, modifier, contentDescription = name.ifBlank { null })
}

@Composable
private fun Silhouette(color: Color) {
  Canvas(Modifier.fillMaxSize()) {
    val w = size.width
    drawCircle(color, w * 0.17f, Offset(w / 2, w * 0.40f))
    drawCircle(color, w * 0.36f, Offset(w / 2, w * 1.0f))
  }
}
