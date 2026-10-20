package dev.medra.app.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.medra.app.BuildConfig
import dev.medra.app.R
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.render.lucide

/**
 * Medra's own settings and about page: the server the phone talks to, its connections, what can notify the person, the home's look, the person's profile, the walk-through of the shared
 * scenarios (a demo, so it lives here and not on the home), and the version.
 */
@Composable
fun MedraSettingsScreen(onBack: () -> Unit, onServer: () -> Unit, onCustomize: () -> Unit, onScenarios: () -> Unit, modifier: Modifier = Modifier, onMemory: () -> Unit = {}, onModels: () -> Unit = {}, onProfile: () -> Unit = {}, onConnections: () -> Unit = {}, onNotifications: () -> Unit = {}) {
  val colors = MaterialTheme.colorScheme
  Column(modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    val back = stringResource(R.string.back)
    Box(Modifier.padding(top = 8.dp).size(48.dp).pressTone(RoundedCornerShape(24.dp), onClick = onBack).semantics { contentDescription = back }, contentAlignment = Alignment.Center) {
      lucide("arrow-left")?.let { Icon(it, null, Modifier.size(22.dp), tint = colors.onSurface) }
    }
    Text(stringResource(R.string.medra_settings), Modifier.padding(start = 8.dp, top = 8.dp, bottom = 12.dp), style = MaterialTheme.typography.headlineMedium)
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(colors.surfaceVariant).padding(6.dp)) {
      SettingsRow("server", stringResource(R.string.pair_link), onServer)
      SettingsRow("plug", stringResource(R.string.connections), onConnections)
      SettingsRow("bell", stringResource(R.string.sources_title), onNotifications)
      SettingsRow("palette", stringResource(R.string.customize_home), onCustomize)
      SettingsRow("user", stringResource(R.string.profile_title), onProfile)
      SettingsRow("notebook-text", stringResource(R.string.memory_title), onMemory)
      SettingsRow("cpu", stringResource(R.string.models_title), onModels)
    }
    Text(stringResource(R.string.settings_about), Modifier.padding(start = 8.dp, top = 20.dp, bottom = 6.dp), style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(colors.surfaceVariant).padding(6.dp)) {
      SettingsRow("play", stringResource(R.string.scenarios), onScenarios)
      Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.settings_version), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Text(BuildConfig.VERSION_NAME, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
      }
    }
  }
}

@Composable
private fun SettingsRow(icon: String, title: String, onClick: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  Row(
    Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(16.dp)).pressTone(RoundedCornerShape(16.dp), onClick = onClick).padding(horizontal = 14.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    lucide(icon)?.let { Icon(it, null, Modifier.size(20.dp), tint = colors.onSurfaceVariant) }
    Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
    lucide("chevron-right")?.let { Icon(it, null, Modifier.size(16.dp), tint = colors.onSurfaceVariant) }
  }
}
