package dev.medra.app.ui.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.medra.app.R
import dev.medra.app.settings.BarButton
import dev.medra.app.settings.BarSettings
import dev.medra.app.ui.actions.Hint
import dev.medra.app.ui.motion.opensFrom
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.render.lucide

/**
 * Medra's own bottom bar, which stands in for the system navigation bar while Medra is in front: icons only, each with its
 * name on a long press. Back asks the activity's back dispatcher, exactly as the system's button does, so predictive back
 * and every back handler keep working; Home goes to the first page of the home; All apps opens the drawer; Conversations
 * and Agents open those lists, Medra's own first level, from anywhere. A button that cannot do
 * anything now (Back on the home, with nothing to go back from) is dimmed and does not press. There is no recents button.
 */
@Composable
fun MedraBar(
  settings: BarSettings,
  canGoBack: Boolean,
  onBack: () -> Unit,
  onHome: () -> Unit,
  onAllApps: () -> Unit,
  modifier: Modifier = Modifier,
  onConversations: () -> Unit = {},
  onAgents: () -> Unit = {},
  /** Over a photo wallpaper the bar sits on glass, as the blocks and the page dots do, so its icons read on the picture. */
  glass: PhotoGlass = PhotoGlass(),
) {
  Row(modifier.fillMaxWidth().height(settings.heightDp.dp).photoGlass(glass, corner = 24.dp, insetX = 16.dp, insetY = 2.dp), verticalAlignment = Alignment.CenterVertically) {
    settings.buttons.forEach { button ->
      when (button) {
        BarButton.Back -> BarButtonView("arrow-left", stringResource(R.string.back), enabled = canGoBack, onClick = onBack)
        BarButton.Home -> BarButtonView("house", stringResource(R.string.home), onClick = onHome)
        BarButton.AllApps -> BarButtonView("layout-grid", stringResource(R.string.all_apps), onClick = onAllApps, opensDrawer = true)
        BarButton.Conversations -> BarButtonView("messages-square", stringResource(R.string.conversations), onClick = onConversations)
        BarButton.Agents -> BarButtonView("users", stringResource(R.string.agents_and_apps), onClick = onAgents)
      }
    }
  }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.BarButtonView(icon: String, label: String, enabled: Boolean = true, opensDrawer: Boolean = false, onClick: () -> Unit) {
  val shape = RoundedCornerShape(24.dp)
  Hint(label, Modifier.weight(1f).fillMaxHeight()) {
    Box(
      Modifier.fillMaxHeight().fillMaxWidth().opensFrom(if (opensDrawer) "drawer" else "bar:$icon", 24.dp)
        .pressTone(shape, enabled = enabled, onClick = onClick).semantics { contentDescription = label },
      contentAlignment = Alignment.Center,
    ) {
      lucide(icon)?.let { Icon(it, null, Modifier.size(22.dp).graphicsLayer { alpha = if (enabled) 1f else 0.35f }, tint = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
  }
}
