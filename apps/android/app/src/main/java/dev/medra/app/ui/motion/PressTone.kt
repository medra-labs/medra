package dev.medra.app.ui.motion

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.semantics.Role
import kotlinx.coroutines.delay

/**
 * A tap target whose press is a change of tone over `pressMillis`: no ripple, no bounce. The tone stays at least that
 * long, so a quick tap still shows. [shape] is the shape of the piece, so the tone does not spill over its corners.
 */
@Composable
fun Modifier.pressTone(shape: Shape = RectangleShape, enabled: Boolean = true, role: Role? = Role.Button, onClick: () -> Unit): Modifier {
  val source = remember { MutableInteractionSource() }
  val pressed by source.collectIsPressedAsState()
  val motion = LocalMotion.current
  var held by remember { mutableStateOf(false) }
  LaunchedEffect(pressed) {
    if (pressed) held = true else {
      delay(motion.pressMillis.toLong())
      held = false
    }
  }
  val amount = animateFloatAsState(if (held) 1f else 0f, motion.press(), label = "press")
  val ink = MaterialTheme.colorScheme.onSurface
  val strength = LocalOpenMotion.current.pressedTone
  return clickable(interactionSource = source, indication = null, enabled = enabled, role = role, onClick = onClick).drawWithContent {
    drawContent()
    val a = amount.value
    if (a > 0f) drawOutline(shape.createOutline(size, layoutDirection, this), ink, alpha = a * strength)
  }
}
