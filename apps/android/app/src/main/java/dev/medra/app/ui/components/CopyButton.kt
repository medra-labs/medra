package dev.medra.app.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import dev.medra.app.R
import dev.medra.app.ui.motion.LocalToasts
import dev.medra.app.ui.render.lucide
import kotlinx.coroutines.delay

/**
 * Copies [value] to the clipboard. Its icon turns into a check once copied, and back after [shownMillis], and what a
 * screen reader hears changes with it (elastic-ui's CopyButton). The touch target is 48 dp, the icon quieter than that.
 */
@Composable
fun CopyButton(value: String, shownMillis: Int, modifier: Modifier = Modifier) {
  val clipboard = LocalClipboardManager.current
  val toasts = LocalToasts.current
  val copiedMessage = stringResource(R.string.copied)
  var copied by remember { mutableStateOf(false) }
  // Long enough to read the check, short enough to copy again soon after.
  LaunchedEffect(copied) {
    if (copied) {
      delay(shownMillis.toLong())
      copied = false
    }
  }
  val label = stringResource(if (copied) R.string.copied else R.string.copy)
  Box(
    modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClickLabel = label) {
      clipboard.setText(AnnotatedString(value))
      copied = true
      // The message arrives in the app's Toaster, as every message does.
      toasts?.show(copiedMessage)
    },
    contentAlignment = Alignment.Center,
  ) {
    IconSwap(copied) { done -> lucide(if (done) "check" else "copy")?.let { Icon(it, label, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) } }
  }
}
