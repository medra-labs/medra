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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.medra.app.R
import dev.medra.app.data.FeatureRow
import dev.medra.app.data.FeatureSend
import dev.medra.app.ui.actions.MedraSwitch
import dev.medra.app.ui.actions.TopBack
import dev.medra.app.ui.actions.TopBackScreen
import dev.medra.app.ui.components.FadingText
import dev.medra.app.ui.feedback.scrollIndicator
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.render.Meta
import dev.medra.app.ui.render.rich.EmptyState

/**
 * Funciones opcionales: every optional feature of the person's server (`GET /features`), grouped, each with whether it is
 * on, what it needs, and what it sends outside the server while on, by host. Its switches change the server's settings
 * through the same path as Avanzado and show only what the server read back; any other setting opens in Avanzado ([onSetting]).
 */
@Composable
fun FeaturesScreen(onBack: () -> Unit, onSetting: (String) -> Unit, modifier: Modifier = Modifier) {
  val app = LocalContext.current.applicationContext
  val viewModel: FeaturesViewModel = viewModel { FeaturesViewModel(heard = { dev.medra.app.features.Features.heard(app, it) }, afterChange = { dev.medra.app.data.LearningClient().signals()?.let { dev.medra.app.learning.Collectors.heard(app, it) } }, recovered = dev.medra.app.data.Connection.shared().recovered) }
  val state by viewModel.state.collectAsStateWithLifecycle()
  FeaturesContent(state, onBack, viewModel::pick, onSetting, modifier)
}

@Composable
fun FeaturesContent(state: FeaturesState, onBack: () -> Unit, onTurn: (String, Boolean) -> Unit, onSetting: (String) -> Unit, modifier: Modifier = Modifier) {
  val colors = MaterialTheme.colorScheme
  val list = rememberLazyListState()
  val rows = state.rows.orEmpty()
  val byId = rows.associateBy { it.id }
  LazyColumn(modifier.fillMaxSize().scrollIndicator(list).testTag("features-list"), state = list, verticalArrangement = Arrangement.spacedBy(6.dp)) {
    item("head") {
      Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TopBack(TopBackScreen.Advanced, onBack, Modifier.padding(top = 8.dp))
        dev.medra.app.ui.components.TitleWithNote(stringResource(R.string.settings_features_title), stringResource(R.string.features_hint), Modifier.padding(start = 8.dp, top = 8.dp))
      }
    }
    if (state.rows == null && !state.loading) item("empty") { EmptyState(stringResource(R.string.features_unreachable), icon = "cloud-off") }
    for ((group, features) in groupedFeatures(rows)) {
      item("group:${group.name}") {
        Text(stringResource(group.title), Modifier.padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 4.dp), style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
      }
      items(features, key = { it.id }) { row ->
        FeatureCard(row, byId, state, onTurn, onSetting, Modifier.padding(horizontal = 16.dp))
      }
    }
    item("end") { Box(Modifier.heightIn(min = 24.dp)) }
  }
}

/** One feature: its name and state, its switches, what it needs and where it sends. */
@Composable
private fun FeatureCard(row: FeatureRow, byId: Map<String, FeatureRow>, state: FeaturesState, onTurn: (String, Boolean) -> Unit, onSetting: (String) -> Unit, modifier: Modifier = Modifier) {
  val colors = MaterialTheme.colorScheme
  Column(
    modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(colors.surfaceVariant).padding(horizontal = 14.dp, vertical = 10.dp).testTag("feature:${row.id}"),
    verticalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    // What the feature is for shows once its name is tapped (docs/DESIGN.md: a description once the row is open).
    var about by androidx.compose.runtime.saveable.rememberSaveable(row.id) { androidx.compose.runtime.mutableStateOf(false) }
    val description = row.settings.firstOrNull()?.description?.takeIf { it.isNotBlank() }
    Row(
      Modifier.heightIn(min = 40.dp).then(if (description != null) Modifier.pressTone(RoundedCornerShape(12.dp), role = Role.Button) { about = !about } else Modifier),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      FadingText(row.shown(), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium))
      Meta(stringResource(if (row.on) R.string.features_on else R.string.features_off), Modifier.testTag("state:${row.id}"), color = if (row.on) colors.primary else colors.onSurfaceVariant)
    }
    if (about && description != null) Text(description, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
    for (setting in row.settings) {
      if (controlOf(setting) == SettingControl.Switch) {
        val name = setting.shown()
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
          Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
          MedraSwitch(
            isOn(setting.value),
            { onTurn(setting.name, it) },
            Modifier.testTag("feature-switch:${setting.name}").semantics { contentDescription = name },
            enabled = state.busy == null,
          )
        }
      } else {
        // A setting that does not change with a switch (a choice, a list, a secret) opens in Avanzado.
        Row(
          Modifier.fillMaxWidth().heightIn(min = 48.dp).pressTone(RoundedCornerShape(12.dp), role = Role.Button) { onSetting(setting.name) }.testTag("feature-setting:${setting.name}"),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(Modifier.weight(1f)) {
            Text(setting.shown(), style = MaterialTheme.typography.bodyMedium)
            Meta(shownValue(setting.value) ?: stringResource(R.string.advanced_no_value))
          }
        }
      }
      state.failed?.takeIf { it.name == setting.name }?.let { f -> Meta(f.message.ifBlank { stringResource(f.words) }, color = colors.error) }
    }
    row.person?.let { p ->
      val words = when (p.kind) {
        "kinds" -> R.string.features_person_kinds
        "learners" -> R.string.features_person_learners
        else -> R.string.features_person_morning
      }
      Meta(stringResource(words))
    }
    if (row.depends.isNotEmpty()) {
      val context = LocalContext.current
      val needs = row.depends.joinToString(", ") { id -> val d = byId[id]; val n = d?.shown() ?: settingWords(id); if (d != null && !d.on) context.getString(R.string.features_needs_off, n) else n }
      Meta(stringResource(R.string.features_needs, needs), Modifier.testTag("needs:${row.id}"))
    }
    if (row.sends.isEmpty()) {
      Meta(stringResource(R.string.features_sends_nothing), Modifier.testTag("sends:${row.id}"))
    } else {
      Column(Modifier.testTag("sends:${row.id}"), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Meta(stringResource(R.string.features_sends_title))
        row.sends.forEach { Meta("· ${sendWords(it)}") }
      }
    }
  }
}

/** One destination in words: what goes, and to which host. */
@Composable
private fun sendWords(send: FeatureSend): String {
  val what = when (send.to) {
    "model" -> if (send.host == null) stringResource(R.string.features_send_model_own) else stringResource(R.string.features_send_model, send.role.orEmpty())
    "places" -> stringResource(R.string.features_send_places, send.provider.orEmpty())
    "embeddings" -> stringResource(R.string.features_send_embeddings)
    "connector" -> stringResource(R.string.features_send_connector, send.name.orEmpty())
    else -> send.to
  }
  val host = send.host ?: if (send.to == "model") null else stringResource(R.string.features_host_unknown)
  return if (host == null) what else "$what · $host"
}
