package dev.medra.app.ui.notifications

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.medra.app.reminders.Reminders
import dev.medra.app.ui.actions.ButtonSize
import dev.medra.app.ui.actions.MedraButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.medra.app.R
import dev.medra.app.contract.Tone
import dev.medra.app.data.NoticeSource
import dev.medra.app.notifications.PHONE_KIND
import dev.medra.app.settings.AvatarState
import dev.medra.app.ui.actions.MedraSwitch
import dev.medra.app.ui.agents.AgentAvatar
import dev.medra.app.ui.components.FadingText
import dev.medra.app.ui.feedback.scrollIndicator
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.render.Meta
import dev.medra.app.ui.render.lucide
import dev.medra.app.ui.render.rich.EmptyState
import dev.medra.app.ui.render.toneColor
import dev.medra.app.ui.home.MorningTray

/**
 * Notifications, in Medra settings: everything that can send the person a notification, in groups by kind (app reminders,
 * routines, agents, and reminders only this phone still keeps). Each row says when it fires and why it exists, with a
 * switch that shows what the server answered.
 */
@Composable
fun NotificationsScreen(onBack: () -> Unit, modifier: Modifier = Modifier, api: SourcesApi? = null) {
  val context = LocalContext.current
  val viewModel: NotificationsViewModel = viewModel(key = "notifications") { NotificationsViewModel(api ?: SourcesApi.of(context)) }
  val state by viewModel.state.collectAsStateWithLifecycle()
  val colors = MaterialTheme.colorScheme
  val scroll = rememberScrollState()
  val sources = state.sources
  Column(modifier.fillMaxSize().scrollIndicator(scroll).verticalScroll(scroll).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    val back = stringResource(R.string.back)
    Box(Modifier.padding(top = 8.dp).size(48.dp).pressTone(RoundedCornerShape(24.dp), onClick = onBack).semantics { contentDescription = back }, contentAlignment = Alignment.Center) {
      lucide("arrow-left")?.let { Icon(it, null, Modifier.size(22.dp), tint = colors.onSurface) }
    }
    Text(stringResource(R.string.sources_title), Modifier.padding(start = 8.dp, top = 8.dp, bottom = 4.dp), style = MaterialTheme.typography.headlineMedium)
    Text(stringResource(R.string.sources_hint), Modifier.padding(start = 8.dp, end = 8.dp, bottom = 8.dp), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
    PhoneMayNotify()
    if (sources == null && !state.loading) EmptyState(stringResource(R.string.sources_unreachable), icon = "cloud-off")
    if (sources != null && sources.isEmpty()) EmptyState(stringResource(R.string.sources_empty), icon = "bell-off")
    grouped(sources.orEmpty()).forEach { (kind, group) ->
      Text(stringResource(groupTitle(kind)), Modifier.padding(start = 8.dp, top = 16.dp, bottom = 6.dp), style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
      Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(colors.surfaceVariant).padding(vertical = 6.dp).testTag("sources-$kind")) {
        group.forEach { source ->
          SourceRow(source) { viewModel.switch(source.id, it) }
          // The morning summary's time and notification are changed here too, under its switch.
          source.morning?.takeIf { source.kind == "morning" && source.on }?.let { m ->
            MorningTray(m, viewModel::changeMorning, Modifier.padding(horizontal = 8.dp, vertical = 4.dp), withSwitch = false)
          }
        }
      }
    }
    if (state.failed) Meta(stringResource(R.string.sources_change_failed), Modifier.padding(start = 8.dp, top = 8.dp), color = toneColor(Tone.Danger))
    if (state.gone) Meta(stringResource(R.string.sources_gone), Modifier.padding(start = 8.dp, top = 8.dp))
    Box(Modifier.height(24.dp))
  }
}

/**
 * The switches below say what the server would send, but nothing reaches the person while Android does not let Medra post.
 * Then this says so first, with a way to allow it: the system's question the first time, its settings for Medra after.
 * It is read again each time the screen comes back, so allowing it in the system's settings takes it away.
 */
@Composable
private fun PhoneMayNotify() {
  val context = LocalContext.current
  var allowed by remember { mutableStateOf(Reminders.canNotify(context)) }
  LifecycleResumeEffect(Unit) {
    allowed = Reminders.canNotify(context)
    onPauseOrDispose {}
  }
  val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = Reminders.canNotify(context) }
  if (allowed) return
  val colors = MaterialTheme.colorScheme
  Column(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(colors.surfaceVariant).padding(16.dp).testTag("sources-blocked"),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      lucide("bell-off")?.let { Icon(it, null, Modifier.size(20.dp), tint = toneColor(Tone.Warn)) }
      Text(stringResource(R.string.sources_blocked), style = MaterialTheme.typography.bodyMedium)
    }
    MedraButton(
      onClick = {
        val prefs = context.getSharedPreferences(ASKED_PREFS, Context.MODE_PRIVATE)
        // The system's question shows once; after a No, only its settings can allow it.
        if (Build.VERSION.SDK_INT >= 33 && !prefs.getBoolean(ASKED_KEY, false)) {
          prefs.edit().putBoolean(ASKED_KEY, true).apply()
          ask.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
          runCatching { context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)) }
        }
      },
      label = stringResource(R.string.sources_allow),
      size = ButtonSize.Sm,
    )
  }
}

private const val ASKED_PREFS = "medra_notifications_screen"
private const val ASKED_KEY = "asked"

/** The title of each kind's group. Every kind the phone knows has one (notifications/NoticeSources.kt, SOURCE_KINDS). */
fun groupTitle(kind: String): Int =
  when (kind) {
    "app" -> R.string.sources_group_app
    "routine" -> R.string.sources_group_routine
    "agent" -> R.string.sources_group_agent
    "morning" -> R.string.sources_group_morning
    else -> R.string.sources_group_phone
  }

@Composable
private fun SourceRow(source: NoticeSource, onSwitch: (Boolean) -> Unit) {
  val colors = MaterialTheme.colorScheme
  val phone = source.kind == PHONE_KIND
  Row(
    Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 14.dp, vertical = 8.dp).testTag("source-${source.id}"),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    SourceFace(source, Modifier.alpha(if (source.on) 1f else 0.55f))
    Column(Modifier.weight(1f).alpha(if (source.on) 1f else 0.55f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      FadingText(source.name, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium))
      val whenWords = if (phone) stringResource(R.string.sources_phone_when, source.whenWords) else source.whenWords
      if (whenWords.isNotBlank()) Text(whenWords, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
      val why = if (phone) stringResource(R.string.sources_phone_why) else source.why
      why?.takeIf { it.isNotBlank() }?.let { Meta(it) }
      source.note?.let { Meta(it) }
    }
    MedraSwitch(source.on, onSwitch, Modifier.testTag("source-switch-${source.id}").semantics { contentDescription = source.name })
  }
}

/** An agent's own avatar for its routines and itself; an app's icon for its reminder. */
@Composable
private fun SourceFace(source: NoticeSource, modifier: Modifier = Modifier) {
  val colors = MaterialTheme.colorScheme
  if (source.owner.kind == "agent") {
    AgentAvatar(source.owner.id, source.owner.icon, AvatarState.Idle, 28.dp, modifier)
    return
  }
  Box(modifier.size(28.dp).clip(CircleShape).background(colors.surfaceContainer), contentAlignment = Alignment.Center) {
    lucide(source.icon ?: "bell")?.let { Icon(it, null, Modifier.size(16.dp), tint = colors.onSurfaceVariant) }
  }
}
