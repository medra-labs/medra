package dev.medra.app.ui.components

import androidx.compose.ui.platform.LocalContext
import dev.medra.app.ui.fields.micShown
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.medra.app.R
import dev.medra.app.ui.fields.LocalFieldSettings
import dev.medra.app.ui.home.trayOrGlass
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.render.lucide

/**
 * The bar where the person asks, as it rests on the home: the same tray as the conversation's composer, with the
 * microphone inside its end. It is one target: a tap anywhere opens the conversation, which takes the bar over. Pressed,
 * the tray takes a tone, like every field. It does nothing yet unless it is given an action.
 */
@Composable
fun AskTray(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, glass: dev.medra.app.ui.home.PhotoGlass = dev.medra.app.ui.home.PhotoGlass()) {
  val settings = LocalFieldSettings.current
  val shape = RoundedCornerShape(settings.barRadius)
  Row(
    modifier.fillMaxWidth()
      .height(settings.barHeight)
      .clip(shape)
      .trayOrGlass(glass, MaterialTheme.colorScheme.surfaceVariant, settings.barRadius)
      .then(if (onClick != null) Modifier.pressTone(shape, onClick = onClick) else Modifier)
      .padding(start = 20.dp, end = 14.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(stringResource(R.string.ask), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (micShown(settings.voice, LocalContext.current)) lucide("mic")?.let { Icon(it, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
  }
}
