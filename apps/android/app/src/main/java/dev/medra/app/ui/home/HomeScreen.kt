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
import androidx.compose.runtime.getValue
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.medra.app.R
import dev.medra.app.data.AppEntry
import dev.medra.app.data.PackageManagerApps
import dev.medra.app.ui.components.AskTray
import java.time.LocalTime

@Composable
fun HomeScreen(onAsk: () -> Unit, onScenarios: () -> Unit, onConversations: () -> Unit = {}, onAgents: () -> Unit = {}, modifier: Modifier = Modifier) {
  val context = LocalContext.current
  val viewModel: HomeViewModel = viewModel { HomeViewModel(PackageManagerApps(context.applicationContext)) }
  val state by viewModel.uiState.collectAsStateWithLifecycle()
  val apps = (state as? HomeUiState.Ready)?.apps.orEmpty()
  HomeScreen(apps = apps, columns = viewModel.settings.appColumns, onOpen = { context.open(it) }, onAsk = onAsk, onScenarios = onScenarios, onConversations = onConversations, onAgents = onAgents, modifier = modifier)
}

@Composable
internal fun HomeScreen(apps: List<AppEntry>, columns: Int, onOpen: (AppEntry) -> Unit, onAsk: () -> Unit, onScenarios: () -> Unit, onConversations: () -> Unit = {}, onAgents: () -> Unit = {}, modifier: Modifier = Modifier) {
  Column(modifier.padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
    Text(
      text = stringResource(greetingFor(remember { LocalTime.now().hour })),
      style = MaterialTheme.typography.headlineMedium,
      modifier = Modifier.padding(top = 24.dp),
    )
    AskTray(onClick = onAsk)
    // The scenarios of the contract can be walked through from here.
    Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
      Text(stringResource(R.string.conversations), Modifier.clickable(onClick = onConversations).padding(vertical = 4.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
      Text(stringResource(R.string.agents), Modifier.clickable(onClick = onAgents).padding(vertical = 4.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
      Text(stringResource(R.string.scenarios), Modifier.clickable(onClick = onScenarios).padding(vertical = 4.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (apps.isNotEmpty()) {
      LazyVerticalGrid(
        columns = GridCells.Fixed(columns),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth(),
      ) {
        items(apps, key = { it.packageName }) { AppIcon(it, onOpen) }
      }
    }
  }
}

@Composable
private fun AppIcon(app: AppEntry, onOpen: (AppEntry) -> Unit) {
  val context = LocalContext.current
  val icon = remember(app.packageName) { context.packageManager.getApplicationIcon(app.packageName).toBitmap().asImageBitmap() }
  Column(Modifier.clickable { onOpen(app) }.padding(vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
    Image(bitmap = icon, contentDescription = null, modifier = Modifier.size(52.dp))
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

private fun Context.open(app: AppEntry) {
  packageManager.getLaunchIntentForPackage(app.packageName)?.let { startActivity(it) }
}
