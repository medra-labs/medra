package dev.medra.app.ui.models

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.medra.app.R
import dev.medra.app.data.ModelRole
import dev.medra.app.data.ModelsListing
import dev.medra.app.data.ServerModel
import dev.medra.app.ui.feedback.scrollIndicator
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.LocalOpenMotion
import dev.medra.app.ui.motion.MedraEase
import dev.medra.app.ui.motion.close
import dev.medra.app.ui.motion.open
import dev.medra.app.ui.motion.press
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.motion.timeline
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
    "app_agent" -> stringResource(R.string.models_role_app_agent)
    "app_planner" -> stringResource(R.string.models_role_app_planner)
    "app_builder" -> stringResource(R.string.models_role_app_builder)
    "titler" -> stringResource(R.string.models_role_titler)
    else -> role.id
  }

/** One role: its name and the model it uses; open, the default and every model to choose from. */
@Composable
private fun RoleCard(role: ModelRole, listing: ModelsListing, open: Boolean, failed: Boolean, onToggle: () -> Unit, onChoose: (String?) -> Unit) {
  val colors = MaterialTheme.colorScheme
  val motion = LocalMotion.current
  val t = LocalOpenMotion.current.timeline(motion)
  val current = labelOf(role.model, listing.models) ?: stringResource(R.string.models_each_agent)
  Column(
    Modifier.fillMaxWidth().animateContentSize(if (open) motion.open() else motion.close()).clip(RoundedCornerShape(22.dp)).background(colors.surfaceVariant).padding(10.dp).testTag("role:${role.id}"),
    verticalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    Row(
      Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).pressTone(RoundedCornerShape(16.dp), role = Role.Button, onClick = onToggle).padding(horizontal = 6.dp, vertical = 6.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(roleName(role), style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium))
        Text(current, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
      }
      lucide(if (open) "chevron-up" else "chevron-down")?.let { Icon(it, null, Modifier.size(18.dp), tint = colors.onSurfaceVariant) }
    }
    AnimatedVisibility(open, enter = fadeIn(tween(t.contentOpen, t.contentDelay, MedraEase)), exit = fadeOut(tween(t.contentLeave, easing = MedraEase))) {
      Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val byDefault = labelOf(role.default, listing.models)?.let { stringResource(R.string.models_default_is, it) } ?: stringResource(R.string.models_each_agent)
        Option(stringResource(R.string.models_default), byDefault, chosen = role.chosen == null, tag = "default:${role.id}") { onChoose(null) }
        for (model in listing.models) Option(model.label, details(model), chosen = role.chosen == model.name, tag = "option:${role.id}:${model.name}") { onChoose(model.name) }
        if (role.fallbacks.isNotEmpty()) {
          Meta(stringResource(R.string.models_fallbacks, role.fallbacks.joinToString(", ") { labelOf(it, listing.models) ?: it }), Modifier.padding(start = 12.dp, top = 4.dp))
        }
        if (failed) Meta(stringResource(R.string.models_not_saved), Modifier.padding(start = 12.dp), color = colors.error)
      }
    }
  }
}

@Composable
private fun details(model: ServerModel): String =
  listOfNotNull(
    model.model.takeIf { it.isNotBlank() },
    stringResource(R.string.models_sees_images).takeIf { model.vision },
    model.cost?.let { stringResource(R.string.models_cost, costText(it)) },
  ).joinToString(" · ")

/** A model to choose: chosen is the fill tone (docs/DESIGN.md), the rest sit on a surface tone. */
@Composable
private fun Option(title: String, line: String, chosen: Boolean, tag: String, onClick: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  val motion = LocalMotion.current
  val ground by animateColorAsState(if (chosen) colors.primary else colors.surfaceContainer, motion.press(), label = "model tone")
  val ink by animateColorAsState(if (chosen) colors.onPrimary else colors.onSurface, motion.press(), label = "model ink")
  Column(
    Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(16.dp)).background(ground).semantics { selected = chosen }
      .pressTone(RoundedCornerShape(16.dp), role = Role.RadioButton, onClick = onClick).padding(horizontal = 14.dp, vertical = 9.dp).testTag(tag),
    verticalArrangement = Arrangement.spacedBy(2.dp),
  ) {
    Text(title, style = MaterialTheme.typography.bodyLarge, color = ink)
    if (line.isNotBlank()) Text(line, style = MaterialTheme.typography.bodySmall, color = ink.copy(alpha = 0.7f))
  }
}
