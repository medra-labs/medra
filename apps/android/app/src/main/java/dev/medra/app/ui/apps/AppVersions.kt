package dev.medra.app.ui.apps

import android.text.format.DateUtils
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.medra.app.R
import dev.medra.app.data.AppVersion
import dev.medra.app.ui.actions.ButtonSize
import dev.medra.app.ui.actions.ButtonVariant
import dev.medra.app.ui.actions.MedraButton
import dev.medra.app.ui.actions.MedraSwitch
import dev.medra.app.ui.actions.StatusText
import dev.medra.app.ui.actions.disclosureIn
import dev.medra.app.ui.actions.disclosureOut
import dev.medra.app.ui.feedback.scrollIndicator
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.render.lucide
import java.time.OffsetDateTime

/** Who made a version, as its row says it: the app maker, the person, an agent by its name, or nobody for how it was before. */
@Composable
fun versionAuthor(version: AppVersion, agents: Map<String, String>): String? = when (version.by) {
  "maker" -> stringResource(R.string.app_version_by_maker)
  "person" -> stringResource(R.string.app_version_by_you)
  "agent" -> version.agent?.let { agents[it] } ?: stringResource(R.string.app_version_by_agent)
  else -> null
}

/** When a version was made, in the phone's language ("23 oct, 15:16"); null when the server did not say. */
@Composable
fun versionWhen(at: String?): String? {
  val context = LocalContext.current
  val millis = at?.let { runCatching { OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull() } ?: return null
  return DateUtils.formatDateTime(context, millis, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH)
}

/**
 * An app's versions, over the bottom of its page (docs/DECISIONS.md, "An app keeps its versions"): what changed, who
 * made it and when, newest first, with the one it shows now in the chosen tone. A tap on another one opens it in place
 * with "Volver a esta versión". Going back changes only how the app looks and works: the data stays, and the panel says
 * so before anything is tapped.
 */
@Composable
fun VersionsPanel(state: AppPageState, onRestore: (Int) -> Unit, onRetry: () -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier) {
  val colors = MaterialTheme.colorScheme
  val height = LocalConfiguration.current.screenHeightDp.dp * LocalAppsSettings.current.medraSheetShare
  var open by rememberSaveable { mutableStateOf<Int?>(null) }
  BottomPanel(modifier, maxHeight = height) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
      Text(stringResource(R.string.app_versions), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
      RoundIcon("x", stringResource(R.string.close), onClose)
    }
    Text(stringResource(R.string.app_versions_data_kept), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
    // What came of going back shows here, where it was asked, not under the app behind the panel.
    state.notice?.let { StatusText(it.text, error = it.error, style = MaterialTheme.typography.labelMedium) }
    val versions = state.versions
    when {
      versions == null && state.versionsFailed -> StatusText(stringResource(R.string.app_versions_failed), Modifier.pressTone { onRetry() }, error = true)
      versions == null -> StatusText(stringResource(R.string.app_versions_reading), working = true)
      versions.isEmpty() -> Text(stringResource(R.string.app_versions_none), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
      else -> {
        val scroll = rememberScrollState()
        Column(Modifier.weight(1f, fill = false).scrollIndicator(scroll).verticalScroll(scroll), verticalArrangement = Arrangement.spacedBy(4.dp)) {
          versions.forEach { v ->
            // A row stays open while it goes back to it, and folds once it is done (the one at the top is then the current one).
            VersionRow(v, state.agentNames, open = (open == v.n || state.restoring == v.n) && !v.current, restoring = state.restoring == v.n, busy = state.restoring != null, onTap = { open = if (open == v.n || v.current) null else v.n }, onRestore = { onRestore(v.n); open = null })
          }
        }
      }
    }
  }
}

@Composable
private fun VersionRow(v: AppVersion, agents: Map<String, String>, open: Boolean, restoring: Boolean, busy: Boolean, onTap: () -> Unit, onRestore: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  // The one the app shows now takes the chosen tone; an open one lifts a little, as a tray does on focus.
  val tone by animateColorAsState(if (v.current) colors.surfaceVariant else if (open) colors.surfaceContainer else colors.surfaceContainerHigh, label = "version tone")
  val shape = RoundedCornerShape(16.dp)
  Column(Modifier.fillMaxWidth().clip(shape).background(tone, shape).pressTone(shape, onClick = onTap).padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      Text(v.summary.ifBlank { stringResource(R.string.app_version_numbered, v.n) }, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, fontWeight = if (v.current) FontWeight.Medium else FontWeight.Normal)
      if (v.current) {
        lucide("check")?.let { Icon(it, null, Modifier.size(16.dp), tint = colors.onSurface) }
        Text(stringResource(R.string.app_version_current), style = MaterialTheme.typography.labelMedium, color = colors.onSurface)
      }
    }
    val meta = listOfNotNull(versionAuthor(v, agents), versionWhen(v.at)).joinToString(" · ")
    if (meta.isNotEmpty()) Text(meta, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
    AnimatedVisibility(open, enter = disclosureIn(), exit = disclosureOut()) {
      if (restoring) StatusText(stringResource(R.string.app_version_restoring), Modifier.padding(top = 8.dp), working = true, style = MaterialTheme.typography.labelMedium)
      else MedraButton(onRestore, Modifier.padding(top = 8.dp), label = stringResource(R.string.app_version_restore), icon = "history", variant = ButtonVariant.Solid, size = ButtonSize.Sm, enabled = !busy)
    }
  }
}

/**
 * A copy of the app, over the bottom of its page: it asks only whether the data comes too, starting from how the server
 * is set, and says what the copy starts with. Duplicate makes it and opens it.
 */
@Composable
fun DuplicatePanel(state: AppPageState, appName: String, onDuplicate: (Boolean) -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier) {
  val colors = MaterialTheme.colorScheme
  var data by rememberSaveable(state.copiesData) { mutableStateOf(state.copiesData) }
  BottomPanel(modifier) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
      Text(stringResource(R.string.app_copy_title, appName), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
      RoundIcon("x", stringResource(R.string.close), onClose)
    }
    MedraSwitch(data, { data = it }, Modifier.fillMaxWidth(), label = stringResource(R.string.app_copy_data))
    Text(stringResource(if (data) R.string.app_copy_with_data else R.string.app_copy_empty, appName), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
    if (state.copying) StatusText(stringResource(R.string.app_copying), working = true, style = MaterialTheme.typography.labelMedium)
    else MedraButton({ onDuplicate(data) }, Modifier.fillMaxWidth(), label = stringResource(R.string.app_duplicate), icon = "copy", variant = ButtonVariant.Solid)
  }
}
