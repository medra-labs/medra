package dev.medra.app.ui.chat

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import dev.medra.app.R
import dev.medra.app.ui.components.IconSwap
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.press
import dev.medra.app.ui.render.lucide

/**
 * The bar where the person writes (elastic-ui's ComposeMorph): its one button turns from send into stop while an answer
 * is written, and back, in the same place. With nothing written the send button is quieter, since there is nothing to
 * send. What was typed stays in the bar through the answer.
 */
@Composable
fun Composer(working: Boolean, onSend: (String, Offset) -> Boolean, onStop: () -> Unit, modifier: Modifier = Modifier) {
  var text by rememberSaveable { mutableStateOf("") }
  // Where the typed text is, so a message can start its flight from there.
  var textAt by remember { mutableStateOf(Offset.Zero) }
  // What the person wrote stays in the bar until it is taken.
  val send = { if (onSend(text.trim(), textAt)) text = "" }
  val colors = MaterialTheme.colorScheme
  val strength by animateFloatAsState(if (working || text.isNotBlank()) 1f else LocalChatSettings.current.idleSend, LocalMotion.current.press(), label = "send")
  Row(modifier.fillMaxWidth().heightIn(min = 52.dp).background(colors.surfaceVariant, RoundedCornerShape(26.dp)).padding(start = 20.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.weight(1f).padding(vertical = 12.dp).onGloballyPositioned { textAt = it.positionInWindow() }) {
      if (text.isEmpty()) Text(stringResource(R.string.ask), style = MaterialTheme.typography.bodyLarge, color = colors.onSurfaceVariant)
      BasicTextField(
        text,
        { text = it },
        Modifier.fillMaxWidth(),
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
        cursorBrush = SolidColor(colors.onSurface),
        maxLines = 5,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
        keyboardActions = KeyboardActions(onSend = { send() }),
      )
    }
    val label = stringResource(if (working) R.string.stop else R.string.send)
    Box(
      Modifier.size(48.dp).alpha(strength).clip(CircleShape).background(colors.primary).clickable(role = Role.Button, onClickLabel = label) { if (working) onStop() else send() },
      contentAlignment = Alignment.Center,
    ) {
      IconSwap(working) { stopping ->
        lucide(if (stopping) "square" else "arrow-up")?.let { Icon(it, label, Modifier.size(if (stopping) 18.dp else 24.dp), tint = colors.onPrimary) }
      }
    }
  }
}
