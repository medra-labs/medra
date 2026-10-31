package dev.medra.app.ui.connection

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.Dp
import dev.medra.app.ui.feedback.glass
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.medra.app.R
import dev.medra.app.data.Connection
import dev.medra.app.data.Reach
import dev.medra.app.data.Reason
import dev.medra.app.data.UpdateFailure
import dev.medra.app.data.UpdateState
import dev.medra.app.data.Updater
import dev.medra.app.ui.actions.ButtonSize
import dev.medra.app.ui.actions.ButtonVariant
import dev.medra.app.ui.actions.MedraButton
import dev.medra.app.ui.actions.disclosureIn
import dev.medra.app.ui.actions.disclosureOut
import dev.medra.app.ui.feedback.StatusText
import dev.medra.app.ui.render.lucide
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow

/** What the one action of the line does. */
enum class LineAction { OpenTailscale, NetworkSettings, Retry, ConnectAgain, Update, Allow, WhatsNew }

/** The line at the top of the screens: what it says, its icon, its action, and whether it shimmers while something runs. */
data class TopLine(@StringRes val text: Int, val icon: String, val action: LineAction?, @StringRes val actionLabel: Int? = null, val working: Boolean = false)

/** The words for why the server cannot be reached, the same in the line and in a chat that failed to send. */
@StringRes
fun reasonText(reason: Reason): Int =
  when (reason) {
    Reason.NoNetwork -> R.string.reach_no_network
    Reason.NoVpn -> R.string.reach_no_vpn
    Reason.NoAnswer -> R.string.reach_no_answer
    Reason.Refused -> R.string.reach_refused
  }

/**
 * What the line says, if anything: only why the server cannot be reached, since nothing else works without it. Nothing
 * while the first probe runs or before pairing (the pairing screen says that itself). A new version is not this line: it
 * is a notice that floats over the home ([updateNotice]), so it never moves the screens down.
 */
fun topLine(reach: Reach, retrying: Boolean = false): TopLine? {
  if (reach !is Reach.Unreachable) return null
  val r = reach.reason
  return when (r) {
    Reason.NoNetwork -> TopLine(reasonText(r), "wifi-off", LineAction.NetworkSettings, R.string.reach_network_settings)
    Reason.NoVpn -> TopLine(reasonText(r), "shield-off", LineAction.OpenTailscale, R.string.reach_open_tailscale)
    Reason.NoAnswer -> if (retrying) TopLine(R.string.reach_checking, "cloud-off", null, working = true) else TopLine(reasonText(r), "cloud-off", LineAction.Retry, R.string.retry)
    Reason.Refused -> TopLine(reasonText(r), "key-round", LineAction.ConnectAgain, R.string.reach_connect_again)
  }
}

/**
 * The notice of a new version, if any: a release that is there, unless the person put it away ([dismissed] is the version
 * they put away), and an update they started, until it ends. Only while the server can be reached.
 */
fun updateNotice(reach: Reach, update: UpdateState, dismissed: Long? = null): TopLine? {
  if (reach != Reach.Reachable) return null
  return when (update) {
    UpdateState.Idle -> null
    // A release with notes opens them first, and the page has the update itself.
    is UpdateState.Available ->
      if (update.release.versionCode == dismissed) null
      else if (update.release.whatsNew != null) TopLine(R.string.update_ready, "circle-arrow-down", LineAction.WhatsNew, R.string.update_whats_new)
      else TopLine(R.string.update_ready, "circle-arrow-down", LineAction.Update, R.string.update_action)
    is UpdateState.Downloading -> TopLine(R.string.update_downloading, "circle-arrow-down", null, working = true)
    is UpdateState.NeedsPermission -> TopLine(R.string.update_needs_permission, "shield-check", LineAction.Allow, R.string.update_allow)
    is UpdateState.Installing -> TopLine(R.string.update_installing, "circle-arrow-down", null, working = true)
    is UpdateState.Failed -> TopLine(if (update.why == UpdateFailure.Mismatch) R.string.update_mismatch else R.string.update_failed, "circle-arrow-down", LineAction.Update, R.string.retry)
  }
}

/** The version whose notice the person put away, kept on the phone so it stays away until a newer one comes. */
object UpdateNoticeStore {
  private const val PREFS = "medra_update_notice"
  private const val KEY = "dismissed"
  val dismissed = MutableStateFlow<Long?>(null)

  fun load(context: Context) {
    val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    dismissed.value = prefs.getLong(KEY, -1L).takeIf { it >= 0 }
  }

  fun dismiss(context: Context, versionCode: Long) {
    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putLong(KEY, versionCode).apply()
    dismissed.value = versionCode
  }
}

private val noUpdates = MutableStateFlow<UpdateState>(UpdateState.Idle)

/**
 * The room, in pixels, the screens keep at the top for the status bar and the connection line: the line's whole height
 * ([lineHeight], status bar included) over a screen, so its header stays in sight; on the home only the status bar's
 * ([statusTop]), with the line floating over the pages, so the home never moves as the server comes and goes. Before the
 * line is measured it is the status bar's, so the first frame is already in place.
 */
fun connectionRoom(lineHeight: Int, statusTop: Int, homeInFront: Boolean): Int = if (homeInFront) statusTop else maxOf(lineHeight, statusTop)

/**
 * The one quiet line that says the server cannot be reached and why, in the same place on every screen. A status line in
 * the Medra look: grey words and one text action, no box and no red.
 */
@Composable
fun ConnectionLine(onConnectAgain: () -> Unit, modifier: Modifier = Modifier, floating: Boolean = false) {
  val connection = remember { Connection.shared() }
  val reach by connection.state.collectAsStateWithLifecycle()
  var retrying by remember { mutableStateOf(false) }
  // "Trying…" shows for as long as one probe can take, or until the state changes.
  LaunchedEffect(reach, retrying) {
    if (retrying) {
      delay(connection.settings.probeTimeoutMillis + 500L)
      retrying = false
    }
  }
  LaunchedEffect(reach) { retrying = false }
  val context = LocalContext.current
  val line = topLine(reach, retrying)
  // The last line stays drawn while it folds away.
  var shown by remember { mutableStateOf(line) }
  if (line != null) shown = line
  // The box is always there, so its height is 0 when nothing shows and the screens below follow it as it folds.
  Box(modifier) {
  AnimatedVisibility(line != null, enter = disclosureIn(), exit = disclosureOut()) {
    val l = shown ?: return@AnimatedVisibility
    // Floating over the home, it sits on the page's tone so it reads over whatever is under it.
    Row(Modifier.fillMaxWidth().then(if (floating) Modifier.background(MaterialTheme.colorScheme.background.copy(alpha = connection.settings.lineOverHomeAlpha)) else Modifier).padding(start = 20.dp, end = 8.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      lucide(l.icon)?.let { Icon(it, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
      StatusText(stringResource(l.text), Modifier.weight(1f), working = l.working, style = MaterialTheme.typography.labelMedium)
      if (l.action != null && l.actionLabel != null) {
        MedraButton(
          onClick = {
            when (l.action) {
              LineAction.OpenTailscale -> openTailscale(context, connection.settings.tailscalePackage)
              LineAction.NetworkSettings -> openNetworkSettings(context)
              LineAction.Retry -> { retrying = true; connection.networkChanged() }
              LineAction.ConnectAgain -> onConnectAgain()
              LineAction.Update, LineAction.Allow, LineAction.WhatsNew -> Unit
            }
          },
          label = stringResource(l.actionLabel),
          variant = ButtonVariant.Ghost,
          size = ButtonSize.Sm,
        )
      }
    }
  }
  }
}

/**
 * A new version, as a small notice that floats over the home: it takes no room, so nothing under it moves or is cut, and
 * it can be put away until a newer version comes. What it does is the same as before: the notes first when the release has
 * them, else the update. An update the person started shows here until it ends. It shows on the home only ([visible]).
 */
@Composable
fun UpdateNotice(onWhatsNew: () -> Unit, modifier: Modifier = Modifier, visible: Boolean = true) {
  val connection = remember { Connection.shared() }
  val updater = remember { Updater.shared() }
  val context = LocalContext.current
  LaunchedEffect(Unit) { UpdateNoticeStore.load(context.applicationContext) }
  val reach by connection.state.collectAsStateWithLifecycle()
  val update by (updater?.state ?: noUpdates).collectAsStateWithLifecycle()
  val dismissed by UpdateNoticeStore.dismissed.collectAsStateWithLifecycle()
  val notice = updateNotice(reach, update, dismissed)
  var shown by remember { mutableStateOf(notice) }
  if (notice != null) shown = notice
  val colors = MaterialTheme.colorScheme
  val pill = RoundedCornerShape(22.dp)
  AnimatedVisibility(visible && notice != null, modifier, enter = fadeIn() + slideInVertically { -it / 2 }, exit = fadeOut() + slideOutVertically { -it / 2 }) {
    val n = shown ?: return@AnimatedVisibility
    Row(
      Modifier.glass(pill, strong = true).border(Dp.Hairline, colors.outlineVariant, pill).padding(start = 12.dp, end = 2.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      lucide(n.icon)?.let { Icon(it, null, Modifier.size(16.dp), tint = colors.onSurfaceVariant) }
      StatusText(stringResource(n.text), working = n.working, style = MaterialTheme.typography.labelMedium)
      if (n.action != null && n.actionLabel != null) {
        MedraButton(
          onClick = { if (n.action == LineAction.WhatsNew) onWhatsNew() else updater?.update() },
          label = stringResource(n.actionLabel),
          variant = ButtonVariant.Ghost,
          size = ButtonSize.Sm,
        )
      }
      val release = (update as? UpdateState.Available)?.release
      if (release != null) {
        MedraButton(
          onClick = { UpdateNoticeStore.dismiss(context.applicationContext, release.versionCode) },
          icon = "x",
          description = stringResource(R.string.update_dismiss),
          variant = ButtonVariant.Ghost,
          size = ButtonSize.Sm,
        )
      }
    }
  }
}

/** Tailscale when it is installed; otherwise its page in the store, or on the web when there is no store. */
fun openTailscale(context: Context, pkg: String) {
  val launch = context.packageManager.getLaunchIntentForPackage(pkg)
  val tries = listOfNotNull(launch, Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$pkg")), Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$pkg")))
  for (intent in tries) {
    try {
      context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
      return
    } catch (e: ActivityNotFoundException) {
      continue
    }
  }
}

/** The system's internet panel, or its network settings before Android 10. */
fun openNetworkSettings(context: Context) {
  val panel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY) else Intent(Settings.ACTION_WIRELESS_SETTINGS)
  runCatching { context.startActivity(panel.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure { runCatching { context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
}
