package dev.medra.app.ui.settings

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.medra.app.R
import dev.medra.app.data.AdaptingKind
import dev.medra.app.data.CHANGE_KINDS
import dev.medra.app.data.ChangesClient
import dev.medra.app.data.ChangesSource
import dev.medra.app.data.WHO_CHOICES
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.LocalOpenMotion
import dev.medra.app.ui.motion.MedraEase
import dev.medra.app.ui.motion.close
import dev.medra.app.ui.motion.open
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.motion.timeline
import dev.medra.app.ui.profile.Option
import dev.medra.app.ui.render.lucide
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The Autonomía group: who may change each kind of Medra's own pieces, as the server keeps it. */
data class AutonomyState(
  /** Null until the server answered, and while it cannot be reached. */
  val kinds: List<AdaptingKind>? = null,
  /** The kind open for choosing, one at a time. */
  val open: String? = null,
  /** The kind whose last choice the server did not keep. */
  val failed: String? = null,
)

/** Reads who may change each kind of piece and keeps the person's choice; what shows is what the server read back. */
class AutonomyModel(private val source: ChangesSource = ChangesClient()) : ViewModel() {
  private val _state = MutableStateFlow(AutonomyState())
  val state: StateFlow<AutonomyState> = _state

  init {
    viewModelScope.launch { _state.update { it.copy(kinds = source.kinds()) } }
  }

  fun toggle(kind: String) = _state.update { it.copy(open = if (it.open == kind) null else kind, failed = null) }

  suspend fun choose(kind: String, who: String): Boolean {
    val kept = source.choose(kind, who)
    _state.update { s -> if (kept == null) s.copy(failed = kind) else s.copy(kinds = s.kinds?.map { if (it.kind == kept.kind) kept else it }, failed = null) }
    return kept != null
  }

  fun pick(kind: String, who: String) {
    viewModelScope.launch { choose(kind, who) }
  }
}

/** What each kind of change is called on the phone. */
@StringRes
fun autonomyTitle(kind: String): Int =
  when (kind) {
    "new_agent" -> R.string.autonomy_new_agent
    "agent_instructions" -> R.string.autonomy_agent_instructions
    "new_skill" -> R.string.autonomy_new_skill
    else -> R.string.autonomy_skill_edit
  }

/** The icon of each kind, beside its name, as every row of Ajustes has one. */
fun autonomyIcon(kind: String): String =
  when (kind) {
    "new_agent" -> "user-plus"
    "agent_instructions" -> "file-pen-line"
    "new_skill" -> "book-plus"
    else -> "book-open"
  }

/** Who may change it, in a few words, and the plain line under it. */
@StringRes
fun whoText(who: String): Int =
  when (who) {
    "fixed" -> R.string.who_fixed
    "adapt" -> R.string.who_adapt
    else -> R.string.who_propose
  }

@StringRes
fun whoHint(who: String): Int =
  when (who) {
    "fixed" -> R.string.who_fixed_hint
    "adapt" -> R.string.who_adapt_hint
    else -> R.string.who_propose_hint
  }

/** The kinds in Ajustes' order, whatever order the server sent them in, leaving out any this phone does not know. */
fun orderedKinds(kinds: List<AdaptingKind>): List<AdaptingKind> = CHANGE_KINDS.mapNotNull { k -> kinds.firstOrNull { it.kind == k } }

@Composable
fun AutonomyGroup(model: AutonomyModel = viewModel { AutonomyModel() }) {
  val state by model.state.collectAsStateWithLifecycle()
  AutonomyRows(state, model::toggle, model::pick)
}

/** A row per kind: its name and who may change it; open, the three choices with a line each, kept on tap. */
@Composable
fun AutonomyRows(state: AutonomyState, onToggle: (String) -> Unit, onPick: (String, String) -> Unit) {
  val colors = MaterialTheme.colorScheme
  val kinds = state.kinds
  if (kinds == null) {
    Text(stringResource(R.string.autonomy_unreachable), Modifier.padding(14.dp), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
    return
  }
  val motion = LocalMotion.current
  val t = LocalOpenMotion.current.timeline(motion)
  for (row in orderedKinds(kinds)) {
    val open = state.open == row.kind
    Column(Modifier.fillMaxWidth().animateContentSize(if (open) motion.open() else motion.close()).testTag("autonomy:${row.kind}"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
      Row(
        Modifier.fillMaxWidth().heightIn(min = 60.dp).clip(RoundedCornerShape(16.dp)).pressTone(RoundedCornerShape(16.dp), role = Role.Button) { onToggle(row.kind) }.padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
      ) {
        lucide(autonomyIcon(row.kind))?.let { Icon(it, null, Modifier.size(20.dp), tint = colors.onSurfaceVariant) }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Text(stringResource(autonomyTitle(row.kind)), style = MaterialTheme.typography.bodyLarge)
          Text(stringResource(whoText(row.who)), Modifier.testTag("who:${row.kind}"), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
        lucide(if (open) "chevron-up" else "chevron-down")?.let { Icon(it, null, Modifier.size(16.dp), tint = colors.onSurfaceVariant) }
      }
      AnimatedVisibility(open, enter = fadeIn(tween(t.contentOpen, t.contentDelay, MedraEase)), exit = fadeOut(tween(t.contentLeave, easing = MedraEase))) {
        Column(Modifier.padding(start = 4.dp, end = 4.dp, bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
          for (who in WHO_CHOICES) Option(stringResource(whoText(who)), chosen = row.who == who, tag = "who:${row.kind}:$who", hint = stringResource(whoHint(who))) { onPick(row.kind, who) }
          if (state.failed == row.kind) Text(stringResource(R.string.autonomy_unreachable), Modifier.padding(start = 12.dp), style = MaterialTheme.typography.bodySmall, color = colors.error)
        }
      }
    }
  }
}
