package dev.medra.app.ui.models

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.medra.app.R
import dev.medra.app.data.ModelRole
import dev.medra.app.data.ModelsListing
import dev.medra.app.data.ServerModel
import dev.medra.app.ui.components.PickerItem
import dev.medra.app.ui.components.PickerSearch
import dev.medra.app.ui.components.SearchPicker
import dev.medra.app.ui.feedback.scrollIndicator
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.render.Meta
import dev.medra.app.ui.render.lucide
import dev.medra.app.ui.render.rich.EmptyState

/** Which model each role uses, chosen from the models configured on the server. A role opens in place to choose. */
@Composable
fun ModelsScreen(onBack: () -> Unit, modifier: Modifier = Modifier) {
  val viewModel: ModelsViewModel = viewModel { ModelsViewModel() }
  val state by viewModel.state.collectAsStateWithLifecycle()
  ModelsContent(state, onBack, viewModel::toggle, viewModel::choose, modifier)
}

@Composable
fun ModelsContent(state: ModelsState, onBack: () -> Unit, onToggle: (String) -> Unit, onChoose: (String, String?) -> Unit, modifier: Modifier = Modifier) {
  val colors = MaterialTheme.colorScheme
  val scroll = rememberScrollState()
  Column(modifier.fillMaxSize().scrollIndicator(scroll).verticalScroll(scroll).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    val back = stringResource(R.string.back)
    Box(Modifier.padding(top = 8.dp).size(48.dp).pressTone(RoundedCornerShape(24.dp), onClick = onBack).semantics { contentDescription = back }, contentAlignment = Alignment.Center) {
      lucide("arrow-left")?.let { Icon(it, null, Modifier.size(22.dp), tint = colors.onSurface) }
    }
    Text(stringResource(R.string.models_title), Modifier.padding(start = 8.dp, top = 8.dp), style = MaterialTheme.typography.headlineMedium)
    Text(stringResource(R.string.models_hint), Modifier.padding(start = 8.dp, end = 8.dp, bottom = 8.dp), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
    val listing = state.listing
    if (listing == null) {
      if (!state.loading) EmptyState(stringResource(R.string.models_unreachable), icon = "cloud-off")
      return@Column
    }
    for ((group, roles) in grouped(listing.roles)) {
      Text(stringResource(groupTitle(group)), Modifier.padding(start = 8.dp, top = 12.dp, bottom = 2.dp), style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
      for (role in roles) RoleCard(role, listing, open = state.open == role.id, failed = state.failed == role.id, onToggle = { onToggle(role.id) }, onChoose = { onChoose(role.id, it) })
    }
    Box(Modifier.heightIn(min = 24.dp))
  }
}

private fun groupTitle(group: RoleGroup) =
  when (group) {
    RoleGroup.Talk -> R.string.models_group_talk
    RoleGroup.Background -> R.string.models_group_background
    RoleGroup.Apps -> R.string.models_group_apps
  }

@Composable
private fun roleName(role: ModelRole): String =
  role.name ?: when (role.kind) {
    "routines" -> stringResource(R.string.models_role_routines)
    "day_card" -> stringResource(R.string.models_role_day_card)
    "app_live" -> stringResource(R.string.models_role_app_live)
    "app_planner" -> stringResource(R.string.models_role_app_planner)
    "app_builder" -> stringResource(R.string.models_role_app_builder)
    "titler" -> stringResource(R.string.models_role_titler)
    "page" -> stringResource(R.string.models_role_page)
    else -> role.id
  }

/** The key of "the default" among a role's options; a model's key is [MODEL_KEY] and its name, so none can be mistaken for it. */
internal const val DEFAULT_KEY = "default"
internal const val MODEL_KEY = "model:"

/**
 * One role: its name over the searchable picker every long list uses (SearchPicker), which says the model it uses and,
 * open, finds the default and every model by its label, model or provider. Picking one folds it, and what shows is what
 * the server kept.
 */
@Composable
private fun RoleCard(role: ModelRole, listing: ModelsListing, open: Boolean, failed: Boolean, onToggle: () -> Unit, onChoose: (String?) -> Unit) {
  val colors = MaterialTheme.colorScheme
  var query by rememberSaveable(role.id) { mutableStateOf("") }
  val current = labelOf(role.model, listing.models) ?: stringResource(R.string.models_each_agent)
  val byDefault = labelOf(role.default, listing.models)?.let { stringResource(R.string.models_default_is, it) } ?: stringResource(R.string.models_each_agent)
  val items = listOf(PickerItem(DEFAULT_KEY, stringResource(R.string.models_default), byDefault)) +
    listing.models.map { PickerItem(MODEL_KEY + it.name, shownName(it), details(it).ifBlank { null }, listOf(it.model, it.provider, it.name, it.label)) }
  Column(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    SearchPicker(
      label = roleName(role),
      items = PickerSearch.filter(query, items),
      chosen = role.chosen?.let { MODEL_KEY + it } ?: DEFAULT_KEY,
      chosenTitle = current,
      query = query,
      onQuery = { query = it },
      open = open,
      onOpen = { if (it != open) onToggle() },
      onPick = { key ->
        if (open) onToggle()
        query = ""
        onChoose(if (key == DEFAULT_KEY) null else key.removePrefix(MODEL_KEY))
      },
      searchLabel = stringResource(R.string.models_search),
      tag = "role:${role.id}",
    )
    if (role.fallbacks.isNotEmpty()) {
      Meta(stringResource(R.string.models_fallbacks, role.fallbacks.joinToString(", ") { labelOf(it, listing.models) ?: it }), Modifier.padding(start = 4.dp))
    }
    if (failed) Meta(stringResource(R.string.models_not_saved), Modifier.padding(start = 4.dp).testTag("role-failed:${role.id}"), color = colors.error)
  }
}

@Composable
private fun details(model: ServerModel): String =
  listOfNotNull(
    // Under its name: who runs it, the model when the label hides it, and the name the settings give it.
    model.provider.takeIf { it.isNotBlank() },
    model.model.takeIf { it.isNotBlank() && it != shownName(model) },
    aliasOf(model)?.let { stringResource(R.string.models_alias, it) },
    stringResource(R.string.models_sees_images).takeIf { model.vision },
    model.cost?.let { stringResource(R.string.models_cost, costText(it)) },
  ).joinToString(" · ")

