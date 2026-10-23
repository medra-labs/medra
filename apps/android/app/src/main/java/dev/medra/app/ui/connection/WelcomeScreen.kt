package dev.medra.app.ui.connection

import android.content.Context
import androidx.compose.animation.core.Animatable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.medra.app.R
import dev.medra.app.data.Connection
import dev.medra.app.data.ModelsClient
import dev.medra.app.data.ModelsListing
import dev.medra.app.data.Reach
import dev.medra.app.settings.WelcomeSettings
import dev.medra.app.ui.actions.ButtonSize
import dev.medra.app.ui.actions.ButtonVariant
import dev.medra.app.ui.actions.MedraButton
import dev.medra.app.ui.feedback.StatusText
import dev.medra.app.ui.models.shownName
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.LocalOpenMotion
import dev.medra.app.ui.motion.open
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.motion.staggered
import dev.medra.app.ui.render.Meta
import dev.medra.app.ui.render.lucide

/** Whether the welcome was seen or skipped on this phone: once it was, it never opens by itself again. */
object WelcomeStore {
  private const val PREFS = "medra-welcome"
  private const val SEEN = "seen"

  fun seen(context: Context): Boolean = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(SEEN, false)

  fun markSeen(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(SEEN, true).apply()
}

/**
 * Whether the welcome opens by itself when Medra starts: the first time it runs, before it was paired. A phone that was
 * paired before the welcome existed does not get it on an update; it is in Acerca de.
 */
fun welcomeOpensByItself(settings: WelcomeSettings, seen: Boolean, paired: Boolean): Boolean = settings.enabled && !seen && !paired

/** The model a role uses, as the welcome and the privacy page name it: its label and its provider ("" when unknown). */
data class ModelInUse(val label: String, val provider: String)

/** The model [role] uses now (the person's choice, or else its default), or null when the server does not list it. */
fun modelInUse(listing: ModelsListing, role: String): ModelInUse? {
  val r = listing.roles.firstOrNull { it.id == role } ?: return null
  val name = r.model ?: r.default ?: return null
  val model = listing.models.firstOrNull { it.name == name }
  return ModelInUse(model?.let(::shownName) ?: name, model?.provider.orEmpty())
}

/** What the server line of the welcome says about the model, while it is read and once it is. */
sealed interface ModelLine {
  data object Reading : ModelLine
  data object Unknown : ModelLine
  data class Known(val model: ModelInUse) : ModelLine
}

/** Reads which model [role] uses whenever the server can be reached, for the welcome and the privacy page. */
@Composable
internal fun rememberModelLine(reach: Reach, role: String, read: suspend () -> ModelsListing? = { ModelsClient().list() }): ModelLine? {
  val line by produceState<ModelLine?>(null, reach) {
    if (reach != Reach.Reachable) { value = null; return@produceState }
    value = ModelLine.Reading
    value = read()?.let { modelInUse(it, role) }?.let { ModelLine.Known(it) } ?: ModelLine.Unknown
  }
  return line
}

/** The words for the model line: which model answers, and from which provider when the server says. */
@Composable
internal fun modelText(line: ModelLine): String =
  when (line) {
    ModelLine.Reading -> stringResource(R.string.welcome_model_reading)
    ModelLine.Unknown -> stringResource(R.string.welcome_model_unknown)
    is ModelLine.Known ->
      if (line.model.provider.isBlank()) stringResource(R.string.welcome_model, line.model.label)
      else stringResource(R.string.welcome_model_from, line.model.label, line.model.provider)
  }

/**
 * The welcome (docs/DECISIONS.md, "A short welcome"): what Medra is in two lines, the person's server (connect to it, or
 * where it is and which model answers), and three requests to try, each a row that starts a conversation with it. "Ir al
 * inicio" at the foot skips it. It is marked seen as soon as it shows, so it never opens by itself again.
 */
@Composable
fun WelcomeScreen(
  onConnect: () -> Unit,
  onTry: (String) -> Unit,
  onDone: () -> Unit,
  modifier: Modifier = Modifier,
  settings: WelcomeSettings = WelcomeSettings(),
  connection: Connection = remember { Connection.shared() },
  readModels: suspend () -> ModelsListing? = { ModelsClient(connection).list() },
  onShown: () -> Unit = {},
) {
  LaunchedEffect(Unit) { onShown() }
  val colors = MaterialTheme.colorScheme
  val reach by connection.state.collectAsStateWithLifecycle()
  val server = remember(reach) { connection.server() }
  val paired = remember(reach) { connection.paired() }
  val reachable = reach == Reach.Reachable
  val model = rememberModelLine(reach, settings.modelRole, readModels)
  val motion = LocalMotion.current
  val overlap = LocalOpenMotion.current.blockOverlap
  val reveal = remember { Animatable(if (motion.reduced) 1f else 0f) }
  LaunchedEffect(Unit) { reveal.animateTo(1f, motion.open()) }
  val parts = 4
  Column(modifier.fillMaxSize()) {
    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      Column(Modifier.padding(top = 40.dp).alpha(staggered(reveal.value, 0, parts, overlap)), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.welcome_title), Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium)
        Text(stringResource(R.string.welcome_intro), style = MaterialTheme.typography.bodyLarge, color = colors.onSurfaceVariant)
      }
      Column(Modifier.alpha(staggered(reveal.value, 1, parts, overlap)), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Heading(stringResource(R.string.welcome_server_heading))
        Column(
          Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(colors.surfaceVariant).padding(16.dp).testTag("welcome-server"),
          verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          if (server == null || reach == Reach.NotPaired) {
            Text(stringResource(R.string.welcome_server_none), style = MaterialTheme.typography.bodyMedium)
            MedraButton(onConnect, label = stringResource(R.string.welcome_connect), icon = "scan-qr-code", modifier = Modifier.testTag("welcome-connect"))
          } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
              lucide("server")?.let { Icon(it, null, Modifier.size(18.dp), tint = colors.onSurfaceVariant) }
              Text(stringResource(if (paired) R.string.pair_connected_to else R.string.pair_dev_address, server.url), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            }
            when {
              model is ModelLine.Reading -> StatusText(modelText(model), working = true, style = MaterialTheme.typography.bodyMedium)
              model != null -> Text(modelText(model), Modifier.testTag("welcome-model"), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
              !reachable -> Text(stringResource(R.string.welcome_server_away), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            }
          }
        }
      }
      Column(Modifier.alpha(staggered(reveal.value, 2, parts, overlap)), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Heading(stringResource(R.string.welcome_tries_heading))
        settings.tries.forEachIndexed { i, item -> TryRow(item.icon, stringResource(item.text), enabled = reachable, tag = "welcome-try-$i") { onTry(it) } }
        if (!reachable) Meta(stringResource(R.string.welcome_tries_later), Modifier.padding(start = 4.dp, top = 2.dp))
      }
      Box(Modifier.heightIn(min = 16.dp))
    }
    Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp).alpha(staggered(reveal.value, 3, parts, overlap))) {
      MedraButton(onDone, Modifier.fillMaxWidth().testTag("welcome-done"), label = stringResource(R.string.welcome_done), variant = ButtonVariant.Tonal, size = ButtonSize.Lg)
    }
  }
}

@Composable
private fun Heading(text: String) {
  Text(text, Modifier.padding(start = 4.dp, top = 12.dp, bottom = 2.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/**
 * A request to try: its icon, its words and the send arrow in a disc at the end, since a tap sends it (docs/DESIGN.md,
 * "What asks carries the send arrow"). Before there is a server to send it to, it is dimmed and does nothing.
 */
@Composable
private fun TryRow(icon: String, text: String, enabled: Boolean, tag: String, onTry: (String) -> Unit) {
  val colors = MaterialTheme.colorScheme
  val shape = RoundedCornerShape(16.dp)
  val base = Modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.5f).heightIn(min = 52.dp).clip(shape).background(colors.surfaceContainer, shape)
  Row(
    (if (enabled) base.pressTone(shape, role = Role.Button) { onTry(text) } else base).padding(start = 14.dp, end = 8.dp, top = 6.dp, bottom = 6.dp).testTag(tag),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    (lucide(icon) ?: lucide("sparkles"))?.let { Icon(it, null, Modifier.size(18.dp), tint = colors.onSurfaceVariant) }
    Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = colors.onSurface)
    Box(Modifier.size(36.dp).background(colors.surfaceVariant, CircleShape), contentAlignment = Alignment.Center) {
      lucide("arrow-up")?.let { Icon(it, stringResource(R.string.send), Modifier.size(16.dp), tint = colors.onSurface) }
    }
  }
}
