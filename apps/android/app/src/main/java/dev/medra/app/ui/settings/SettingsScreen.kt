package dev.medra.app.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.remember
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.medra.app.BuildConfig
import dev.medra.app.R
import dev.medra.app.data.ServerSetting
import dev.medra.app.ui.components.FadingText
import dev.medra.app.ui.feedback.scrollIndicator
import dev.medra.app.ui.fields.SearchMorph
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.render.lucide
import dev.medra.app.ui.render.rich.EmptyState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** The server's settings for the Ajustes search, read once, the first time something is searched. */
class SettingsSearchModel(private val api: ServerSettingsApi = ServerSettingsApi.of()) : ViewModel() {
  private val _settings = MutableStateFlow<List<ServerSetting>?>(null)
  val settings: StateFlow<List<ServerSetting>?> = _settings
  private var asked = false

  fun need() {
    if (asked) return
    asked = true
    viewModelScope.launch { _settings.value = api.list() ?: run { asked = false; null } }
  }
}

/**
 * Ajustes: everything in one screen (docs/DECISIONS.md, "Personalization and one settings screen with everything"). A row
 * for each place, a line under it saying what is there, and a search at the top that finds rows by their words and every
 * setting of the server, which opens in Avanzado.
 */
@Composable
fun SettingsScreen(onBack: () -> Unit, onOpen: (SettingsPlace) -> Unit, onSetting: (String) -> Unit, modifier: Modifier = Modifier) {
  val search: SettingsSearchModel = viewModel { SettingsSearchModel() }
  val server by search.settings.collectAsStateWithLifecycle()
  SettingsContent(onBack, onOpen, onSetting, server, search::need, modifier, autonomy = { AutonomyGroup() })
}

@Composable
fun SettingsContent(
  onBack: () -> Unit,
  onOpen: (SettingsPlace) -> Unit,
  onSetting: (String) -> Unit,
  server: List<ServerSetting>?,
  onSearching: () -> Unit,
  modifier: Modifier = Modifier,
  /** The Autonomía group, after the main card: who may change each kind of Medra's own pieces. */
  autonomy: (@Composable () -> Unit)? = null,
) {
  val colors = MaterialTheme.colorScheme
  val context = LocalContext.current
  var query by rememberSaveable { mutableStateOf("") }
  LaunchedEffect(query.isNotBlank()) { if (query.isNotBlank()) onSearching() }
  val scroll = rememberScrollState()
  Column(modifier.fillMaxSize()) {
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
      val back = stringResource(R.string.back)
      Box(Modifier.padding(top = 8.dp).size(48.dp).pressTone(RoundedCornerShape(24.dp), onClick = onBack).semantics { contentDescription = back }, contentAlignment = Alignment.Center) {
        lucide("arrow-left")?.let { Icon(it, null, Modifier.size(22.dp), tint = colors.onSurface) }
      }
      Text(stringResource(R.string.medra_settings), Modifier.padding(start = 8.dp, top = 8.dp, bottom = 8.dp), style = MaterialTheme.typography.headlineMedium)
      SearchMorph(query, { query = it }, Modifier.padding(horizontal = 8.dp).padding(bottom = 8.dp), label = stringResource(R.string.settings_search))
    }
    Column(Modifier.weight(1f).fillMaxWidth().scrollIndicator(scroll).verticalScroll(scroll).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
      if (query.isBlank()) {
        for (section in SettingsSection.entries) {
          val entries = SETTINGS_ENTRIES.filter { it.section == section }
          heading(section)?.let { Heading(stringResource(it)) }
          Card {
            for (entry in entries) EntryRow(entry) { onOpen(entry.place) }
            if (section == SettingsSection.About) VersionRow()
          }
          if (section == SettingsSection.Main && autonomy != null) {
            Heading(stringResource(R.string.settings_autonomy))
            Card { autonomy() }
          }
        }
      } else {
        val rows = SETTINGS_ENTRIES.filter { matchesQuery(query, context.getString(it.title), context.getString(it.summary), context.getString(it.keywords)) }
        if (rows.isNotEmpty()) Card { for (entry in rows) EntryRow(entry) { onOpen(entry.place) } }
        val autonomyFound = autonomy != null && matchesQuery(query, context.getString(R.string.settings_autonomy), context.getString(R.string.settings_autonomy_words))
        if (autonomyFound) {
          Heading(stringResource(R.string.settings_autonomy))
          Card { autonomy?.invoke() }
        }
        // What matches by its name comes before what matches only by its description.
        val found = server.orEmpty().filter { matchesSetting(it, query) }.sortedBy { if (matchesQuery(query, it.name, settingWords(it.name))) 0 else 1 }
        if (found.isNotEmpty()) {
          Heading(stringResource(R.string.settings_search_in_advanced))
          Card {
            for (setting in found.take(SEARCH_SHOWN)) ServerSettingRow(setting) { onSetting(setting.name) }
          }
          if (found.size > SEARCH_SHOWN) {
            Text(stringResource(R.string.settings_search_more, found.size - SEARCH_SHOWN), Modifier.padding(start = 8.dp, top = 4.dp), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
          }
        }
        if (rows.isEmpty() && found.isEmpty() && !autonomyFound && server != null) EmptyState(stringResource(R.string.settings_search_none), icon = "search")
      }
      Box(Modifier.heightIn(min = 24.dp))
    }
  }
}

/** How many server settings a search shows here; the rest are a tap away in Avanzado. */
private const val SEARCH_SHOWN = 12

private fun heading(section: SettingsSection): Int? =
  when (section) {
    SettingsSection.Main, SettingsSection.Advanced -> null
    SettingsSection.Data -> R.string.settings_data
    SettingsSection.About -> R.string.settings_about
  }

@Composable
private fun Heading(text: String) {
  Text(text, Modifier.padding(start = 8.dp, top = 16.dp, bottom = 6.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Card(content: @Composable () -> Unit) {
  Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(6.dp)) { content() }
}

@Composable
private fun EntryRow(entry: SettingsEntry, onClick: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  Row(
    Modifier.fillMaxWidth().heightIn(min = 60.dp).clip(RoundedCornerShape(16.dp)).pressTone(RoundedCornerShape(16.dp), role = Role.Button, onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp).testTag("entry:${entry.place.name}"),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    lucide(entry.icon)?.let { Icon(it, null, Modifier.size(20.dp), tint = colors.onSurfaceVariant) }
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(stringResource(entry.title), style = MaterialTheme.typography.bodyLarge)
      Text(stringResource(entry.summary), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
    }
    lucide("chevron-right")?.let { Icon(it, null, Modifier.size(16.dp), tint = colors.onSurfaceVariant) }
  }
}

@Composable
private fun ServerSettingRow(setting: ServerSetting, onClick: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  Row(
    Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(16.dp)).pressTone(RoundedCornerShape(16.dp), role = Role.Button, onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp).testTag("found:${setting.name}"),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    lucide(if (setting.editable) "sliders-horizontal" else "lock")?.let { Icon(it, null, Modifier.size(18.dp), tint = colors.onSurfaceVariant) }
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      FadingText(settingWords(setting.name), style = MaterialTheme.typography.bodyLarge)
      if (setting.description.isNotBlank()) FadingText(setting.description, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
    }
    lucide("chevron-right")?.let { Icon(it, null, Modifier.size(16.dp), tint = colors.onSurfaceVariant) }
  }
}

/** The version, and the update when there is one: the home's notice can be put away, and the update is still here. */
@Composable
private fun VersionRow() {
  val updater = remember { dev.medra.app.data.Updater.shared() }
  val update = updater?.state?.collectAsStateWithLifecycle()?.value
  Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(stringResource(R.string.settings_version), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
    Text(BuildConfig.VERSION_NAME, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (update is dev.medra.app.data.UpdateState.Available) {
      dev.medra.app.ui.actions.MedraButton({ updater.update() }, label = stringResource(R.string.update_action), variant = dev.medra.app.ui.actions.ButtonVariant.Ghost, size = dev.medra.app.ui.actions.ButtonSize.Sm)
    }
  }
}
