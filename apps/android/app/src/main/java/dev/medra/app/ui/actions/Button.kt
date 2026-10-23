package dev.medra.app.ui.actions

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.medra.app.contract.Tone
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.render.toneColor

/** `solid` is the one fill of a view, `outline` and `ghost` are quiet, `danger` is only for what cannot be undone, `link` is text. */
/**
 * How strong a button is. [Tonal] is the quiet one beside the strong [Solid]: a surface tone with no line (docs/DESIGN.md,
 * "fewer boxes": what can be tapped and is not chosen sits on a surface tone).
 */
enum class ButtonVariant { Solid, Tonal, Danger, Ghost, Link }

/** The usual size is a thumb's. An icon button is a square of it. */
enum class ButtonSize { Sm, Md, Lg, Icon }

/**
 * elastic-ui's Button: a label, an icon before it, or an icon alone. A press is a change of tone over the press time
 * (docs/DESIGN.md: text never scales, so no press shrinks it), and a disabled one is half as strong and takes no press. An
 * icon alone is named by [description], which is also what a long press shows (see [Hint]). Text buttons are pills, as
 * every button of the app is; an icon button is a square with the reference's corner.
 */
@Composable
fun MedraButton(
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  label: String? = null,
  icon: String? = null,
  description: String? = label,
  variant: ButtonVariant = ButtonVariant.Solid,
  size: ButtonSize = ButtonSize.Md,
  enabled: Boolean = true,
) {
  val look = actionSettings()
  val colors = MaterialTheme.colorScheme
  val height = when (size) {
    ButtonSize.Sm -> look.smallSize
    ButtonSize.Md, ButtonSize.Icon -> look.size
    ButtonSize.Lg -> look.largeSize
  }
  val shape: Shape = if (size == ButtonSize.Icon) RoundedCornerShape(SquareCorner) else CircleShape
  val ink = when (variant) {
    ButtonVariant.Solid -> colors.onPrimary
    ButtonVariant.Danger -> colors.onError
    ButtonVariant.Tonal, ButtonVariant.Link -> colors.onSurface
    ButtonVariant.Ghost -> colors.onSurfaceVariant
  }
  val fill = when (variant) {
    ButtonVariant.Solid -> colors.primary
    ButtonVariant.Danger -> toneColor(Tone.Danger)
    ButtonVariant.Tonal -> colors.surfaceVariant
    else -> Color.Transparent
  }
  val side: Dp = when (size) {
    ButtonSize.Sm -> 12.dp
    ButtonSize.Md -> 16.dp
    ButtonSize.Lg -> 24.dp
    ButtonSize.Icon -> 0.dp
  }
  val body = @Composable { mod: Modifier ->
    Row(
      mod
        .alpha(if (enabled) 1f else 0.5f)
        .semantics { if (description != null) contentDescription = description }
        .clip(shape)
        .background(fill)
        .pressTone(shape, enabled = enabled, role = Role.Button, onClick = onClick)
        .then(if (size == ButtonSize.Icon) Modifier.defaultMinSize(minWidth = height) else Modifier)
        .height(height)
        .padding(horizontal = side),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    ) {
      if (icon != null) Glyph(icon, ink)
      if (label != null && size != ButtonSize.Icon) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = ink, maxLines = 1, textDecoration = if (variant == ButtonVariant.Link) TextDecoration.Underline else null)
      }
    }
  }
  // Only an icon alone has no word to read, so only it needs a long press to say its name.
  if (label == null || size == ButtonSize.Icon) Hint(description.orEmpty(), modifier) { body(Modifier) } else body(modifier)
}
