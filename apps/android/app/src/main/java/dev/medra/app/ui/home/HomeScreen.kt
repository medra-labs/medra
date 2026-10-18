package dev.medra.app.ui.home

import android.content.Context
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import dev.medra.app.R
import dev.medra.app.data.AppEntry
import dev.medra.app.ui.components.AskTray
import dev.medra.app.ui.motion.LocalDockMotion
import dev.medra.app.ui.motion.askBarOrigin
import dev.medra.app.ui.motion.rememberScreenWipe
import dev.medra.app.ui.motion.sharedAskBar
import dev.medra.app.ui.motion.softWipe
import java.time.LocalTime

/** The home screen. The apps in [apps] fill the grid; the dock at the bottom belongs to the navigation, which folds it. */
@Composable
fun HomeScreen(apps: List<AppEntry>, columns: Int, onAsk: () -> Unit, onScenarios: () -> Unit, onConversations: () -> Unit = {}, onAgents: () -> Unit = {}, modifier: Modifier = Modifier) {
  val context = LocalContext.current
  HomeScreen(apps = apps, columns = columns, onOpen = { context.open(it) }, onAsk = onAsk, onScenarios = onScenarios, onConversations = onConversations, onAgents = onAgents, modifier = modifier)
}

@Composable
internal fun HomeScreen(apps: List<AppEntry>, columns: Int, onOpen: (AppEntry) -> Unit, onAsk: () -> Unit, onScenarios: () -> Unit, onConversations: () -> Unit = {}, onAgents: () -> Unit = {}, modifier: Modifier = Modifier) {
  // The content leaves before the bar travels on, and wipes back in after the bar is home.
  val wipe = rememberScreenWipe()
  val soft = LocalDockMotion.current.softEdge
  fun Modifier.wiped() = softWipe(fraction = { wipe.fraction.value }, leaving = wipe.leaving, soft = soft)
  Column(modifier.padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
    Text(
      text = stringResource(greetingFor(remember { LocalTime.now().hour })),
      style = MaterialTheme.typography.headlineMedium,
      modifier = Modifier.padding(top = 24.dp).wiped(),
    )
    // The conversation grows out of this box and folds back into it.
    AskTray(Modifier.sharedAskBar().askBarOrigin(26.dp), onClick = onAsk)
    // The scenarios of the contract can be walked through from here.
    Row(Modifier.wiped(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
      Text(stringResource(R.string.conversations), Modifier.clickable(onClick = onConversations).padding(vertical = 4.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
      Text(stringResource(R.string.agents), Modifier.clickable(onClick = onAgents).padding(vertical = 4.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
      Text(stringResource(R.string.scenarios), Modifier.clickable(onClick = onScenarios).padding(vertical = 4.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (apps.isNotEmpty()) {
      LazyVerticalGrid(
        columns = GridCells.Fixed(columns),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().wiped(),
      ) {
        items(apps, key = { it.packageName }) { AppIcon(it, onOpen) }
      }
    }
  }
}

@Composable
private fun AppIcon(app: AppEntry, onOpen: (AppEntry) -> Unit) {
  Column(Modifier.clickable { onOpen(app) }.padding(vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
    AppIconImage(app)
    Text(
      text = app.label,
      style = MaterialTheme.typography.labelSmall,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      textAlign = TextAlign.Center,
      modifier = Modifier.padding(top = 6.dp),
    )
  }
}

/** The launcher icon of an app. */
@Composable
internal fun AppIconImage(app: AppEntry, modifier: Modifier = Modifier) {
  val context = LocalContext.current
  val icon = remember(app.packageName) { context.packageManager.getApplicationIcon(app.packageName).toBitmap().asImageBitmap() }
  Image(bitmap = icon, contentDescription = null, modifier = modifier.size(52.dp))
}

internal fun Context.open(app: AppEntry) {
  packageManager.getLaunchIntentForPackage(app.packageName)?.let { startActivity(it) }
}
