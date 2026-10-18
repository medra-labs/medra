package dev.medra.app.ui.apps

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.medra.app.R
import dev.medra.app.data.MedraApp
import dev.medra.app.ui.actions.ConfirmButton
import dev.medra.app.ui.actions.ConfirmVariant
import dev.medra.app.ui.actions.StatusText
import dev.medra.app.ui.actions.actionSettings
import dev.medra.app.ui.actions.disclosureIn
import dev.medra.app.ui.actions.disclosureOut
import dev.medra.app.ui.chat.ScreenIn
import dev.medra.app.ui.components.FadingText
import dev.medra.app.ui.feedback.Skeleton
import dev.medra.app.ui.feedback.scrollIndicator
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.MenuItem
import dev.medra.app.ui.motion.PopoverMenu
import dev.medra.app.ui.motion.Stagger
import dev.medra.app.ui.motion.StickyHeader
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.render.Meta
import dev.medra.app.ui.render.ProvideLive
import dev.medra.app.ui.render.ProvideTap
import dev.medra.app.ui.render.lucide
import dev.medra.app.ui.render.rich.EmptyState
import kotlinx.coroutines.delay

/** What the app's page can do to the home: put the app there, or take it off (the app stays). */
class AppHomeActions(val add: (MedraApp) -> Unit, val remove: (String) -> Unit, val addWidget: ((MedraApp) -> Unit)? = null)

/**
 * One app, as a full page that opens in place: its screen, drawn as the chat draws a screen, and what can be done to it.
 * A button of the screen logs an entry and the figures change where they are (the number counts, the bar grows). The
 * header's menu puts it on the home or takes it off and pauses or resumes it; deleting asks again in its own square.
 * Under the screen, the note its data is kept in, which stays when the app goes.
 */
@Composable
fun MedraAppPage(id: String, reveal: () -> Float, onClose: () -> Unit, onHome: Boolean, home: AppHomeActions, modifier: Modifier = Modifier) {
  val context = LocalContext.current
  val viewModel: AppViewModel = viewModel(key = "app-$id") { AppViewModel(context.applicationContext, id) }
  val state by viewModel.state.collectAsStateWithLifecycle()
  val look = LocalAppsSettings.current
  val motion = LocalMotion.current
  val scroll = rememberScrollState()
  val detail = state.detail
  val app = detail?.app
  // Only the first screen comes in piece by piece; after an entry the pieces that are there change in place.
  val stagger = remember { Stagger(motion.staggerMillis) }
  LaunchedEffect(state.notice) {
    if (state.notice != null) {
      delay(look.noticeMillis)
      viewModel.clearNotice()
    }
  }
  Column(modifier.fillMaxSize().graphicsLayer { alpha = reveal() }) {
    StickyHeader(scrolled = scroll.value > 0) {
      Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        val back = stringResource(R.string.back)
        Box(Modifier.size(40.dp).pressTone(CircleShape, onClick = onClose).semantics { contentDescription = back }, contentAlignment = Alignment.Center) {
          lucide("arrow-left")?.let { Icon(it, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurface) }
        }
        MiniAppIcon(app?.icon ?: "layout-grid", 40.dp, paused = app?.paused == true)
        Column(Modifier.weight(1f)) {
          FadingText(app?.name.orEmpty(), style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Medium))
          if (app != null) FadingText(listOfNotNull(app.templateName, stringResource(R.string.app_paused_label).takeIf { app.paused }).joinToString(" · "), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (app != null) {
          ConfirmButton(
            label = stringResource(R.string.app_delete),
            confirmLabel = stringResource(R.string.app_delete),
            cancelLabel = stringResource(R.string.keep),
            variant = ConfirmVariant.Ghost,
            size = actionSettings().smallSize,
            action = {
              val ok = viewModel.delete().await()
              if (ok) {
                home.remove(app.id)
                onClose()
              }
              ok
            },
          )
          PopoverMenu(
            label = stringResource(R.string.more),
            items = listOfNotNull(
              if (onHome) MenuItem(stringResource(R.string.remove_from_home), "circle-minus") { home.remove(app.id) }
              else MenuItem(stringResource(R.string.add_to_home), "house-plus") { home.add(app) },
              // Its widget: on Medra's home when Medra is the home screen, or pinned by the launcher otherwise.
              home.addWidget?.let { add -> MenuItem(stringResource(R.string.add_widget_to_home), "layout-dashboard") { add(app) } },
              if (app.paused) MenuItem(stringResource(R.string.resume), "play") { viewModel.setPaused(false) }
              else MenuItem(stringResource(R.string.pause), "pause") { viewModel.setPaused(true) },
            ),
          ) { lucide("ellipsis")?.let { Icon(it, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) } }
        }
      }
    }
    Column(
      Modifier.weight(1f).fillMaxWidth().scrollIndicator(scroll).verticalScroll(scroll).padding(horizontal = 20.dp, vertical = 12.dp),
      verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      val piece = state.screen?.piece
      when {
        piece != null && app != null -> {
          // A paused app keeps its figures and takes no entries: it is shown dimmed, and says so above.
          Box(Modifier.alpha(if (app.paused) look.pausedAlpha else 1f)) {
            ProvideLive(state.screen?.live) { ProvideTap(viewModel::tap) { ScreenIn(piece, animate = true, stagger = stagger) } }
          }
        }
        state.unreachable -> EmptyState(stringResource(R.string.app_unreachable), Modifier.pressTone { viewModel.load() }, icon = "cloud-off", description = stringResource(R.string.agents_unreachable_hint))
        else -> AppSkeleton()
      }
      val notice = state.notice
      AnimatedVisibility(notice != null || state.logging, enter = disclosureIn(), exit = disclosureOut()) {
        StatusText(notice?.text ?: stringResource(R.string.app_logging), working = state.logging, error = notice?.error == true, style = MaterialTheme.typography.labelMedium)
      }
      if (app != null && app.note.isNotBlank()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          lucide("file-text")?.let { Icon(it, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
          Meta(stringResource(R.string.app_kept_in, app.note))
        }
      }
    }
  }
}

/** The shape of an app's screen while it is read: a ring and a row of bars. */
@Composable
private fun AppSkeleton() {
  Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
    Skeleton(Modifier.size(136.dp), circle = true)
    Skeleton(Modifier.fillMaxWidth().height(112.dp))
    Skeleton(Modifier.fillMaxWidth(0.5f).height(40.dp))
  }
}
