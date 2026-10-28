package dev.medra.app.ui.settings

import dev.medra.app.ui.actions.TopBack
import dev.medra.app.ui.actions.TopBackScreen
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
 * Ajustes: everything in one screen (docs/DESIGN.md, "Settings and standard controls"). A few groups, each a block of short
 * rows (an icon and a name, with the value where there is one), and a search at the top that finds rows by their words and
 * every setting of the server, which opens in Avanzado.
 */
@Composable
fun SettingsScreen(onBack: () -> Unit, onOpen: (SettingsPlace) -> Unit, onSetting: (String) -> Unit, modifier: Modifier = Modifier, home: List<HomeSwitch> = emptyList()) {
  val search: SettingsSearchModel = viewModel { SettingsSearchModel() }
  val server by search.settings.collectAsStateWithLifecycle()
  SettingsContent(onBack, onOpen, onSetting, server, search::need, modifier, home = home)
}

/** A switch of the home's group (Mostrar dock, Página de Medra), applied at once; found by the search by its name too. */
class HomeSwitch(val title: String, val checked: Boolean, val icon: String, val tag: String, val onChecked: (Boolean) -> Unit)

@Composable
fun SettingsContent(
  onBack: () -> Unit,
  onOpen: (SettingsPlace) -> Unit,
  onSetting: (String) -> Unit,
  server: List<ServerSetting>?,
  onSearching: () -> Unit,
  modifier: Modifier = Modifier,
  version: @Composable () -> Unit = { VersionRow() },
  home: List<HomeSwitch> = emptyList(),
) {
  val colors = MaterialTheme.colorScheme
  val context = LocalContext.current
  var query by rememberSaveable { mutableStateOf("") }
  LaunchedEffect(query.isNotBlank()) { if (query.isNotBlank()) onSearching() }
  val scroll = rememberScrollState()
  Column(modifier.fillMaxSize()) {
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
      TopBack(TopBackScreen.Settings, onBack, Modifier.padding(top = 8.dp))
      Text(stringResource(R.string.medra_settings), Modifier.padding(start = 8.dp, top = 8.dp, bottom = 8.dp), style = MaterialTheme.typography.headlineMedium)
      SearchMorph(query, { query = it }, Modifier.padding(horizontal = 8.dp).padding(bottom = 8.dp), label = stringResource(R.string.settings_search))
    }
    Column(Modifier.weight(1f).fillMaxWidth().scrollIndicator(scroll).verticalScroll(scroll).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
      if (query.isBlank()) {
        for (section in SettingsSection.entries) {
          SettingsGroup(stringResource(section.heading)) {
            if (section == SettingsSection.Home) for (s in home) SwitchSetting(s.title, s.checked, s.onChecked, icon = s.icon, switchTag = s.tag)
            for (entry in SETTINGS_ENTRIES.filter { it.section == section }) EntryRow(entry) { onOpen(entry.place) }
            if (section == SettingsSection.About) version()
          }
        }
      } else {
        val rows = SETTINGS_ENTRIES.filter { matchesQuery(query, context.getString(it.title), context.getString(it.summary), context.getString(it.keywords)) }
        val switches = home.filter { matchesQuery(query, it.title) }
        if (rows.isNotEmpty() || switches.isNotEmpty()) SettingsGroup(null) {
          for (s in switches) SwitchSetting(s.title, s.checked, s.onChecked, icon = s.icon, switchTag = s.tag)
          for (entry in rows) EntryRow(entry) { onOpen(entry.place) }
        }
        // What matches by its name comes before what matches only by its description.
        val found = server.orEmpty().filter { matchesSetting(it, query) }.sortedBy { if (matchesQuery(query, it.name, it.title, settingWords(it.name))) 0 else 1 }
        if (found.isNotEmpty()) {
          SettingsGroup(stringResource(R.string.settings_search_in_advanced)) {
            for (setting in found.take(SEARCH_SHOWN)) ServerSettingRow(setting) { onSetting(setting.name) }
          }
          if (found.size > SEARCH_SHOWN) {
            Text(stringResource(R.string.settings_search_more, found.size - SEARCH_SHOWN), Modifier.padding(start = 8.dp, top = 4.dp), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
          }
        }
        if (rows.isEmpty() && found.isEmpty() && server != null) EmptyState(stringResource(R.string.settings_search_none), icon = "search")
      }
      Box(Modifier.heightIn(min = 24.dp))
    }
  }
}

/** How many server settings a search shows here; the rest are a tap away in Avanzado. */
private const val SEARCH_SHOWN = 12

@Composable
private fun EntryRow(entry: SettingsEntry, onClick: () -> Unit) {
  SettingRow(stringResource(entry.title), Modifier.testTag("entry:${entry.place.name}"), icon = entry.icon, onClick = onClick)
}

/** A server setting found by the search: its name and its value, as Avanzado shows it before it is opened. */
@Composable
private fun ServerSettingRow(setting: ServerSetting, onClick: () -> Unit) {
  val value = if (setting.reason == "secret") null else shownValue(setting.value)
  SettingRow(setting.shown(), Modifier.testTag("found:${setting.name}"), icon = if (setting.editable) "sliders-horizontal" else "lock", value = value, onClick = onClick)
}

/** The version, and the update when there is one: the home's notice can be put away, and the update is still here. */
@Composable
private fun VersionRow() {
  val updater = remember { dev.medra.app.data.Updater.shared() }
  val update = updater?.state?.collectAsStateWithLifecycle()?.value
  val title = stringResource(R.string.settings_version)
  if (update is dev.medra.app.data.UpdateState.Available) {
    SettingRow(title, icon = "info", value = BuildConfig.VERSION_NAME, trailing = {
      dev.medra.app.ui.actions.MedraButton({ updater?.update() }, label = stringResource(R.string.update_action), variant = dev.medra.app.ui.actions.ButtonVariant.Ghost, size = dev.medra.app.ui.actions.ButtonSize.Sm)
    })
  } else {
    SettingRow(title, icon = "info", value = BuildConfig.VERSION_NAME)
  }
}
