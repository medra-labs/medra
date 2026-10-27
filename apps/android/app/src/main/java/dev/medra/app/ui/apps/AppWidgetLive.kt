package dev.medra.app.ui.apps

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.medra.app.settings.WidgetSettings
import dev.medra.app.ui.chat.ScreenIn
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.Stagger
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.render.sandbox.PieceSandbox
import dev.medra.app.ui.render.sandbox.SandboxBackdrop
import dev.medra.app.ui.render.sandbox.backgroundOf
import dev.medra.app.ui.render.sandbox.wholeScreenPart
import kotlinx.coroutines.flow.filter

/**
 * An app's widget on Medra's home, drawn live from its widget program by the same engine as the app's page: the same
 * view model reads and presses it, the same pieces and free-form parts draw it, so a widget can hold pictures, type and
 * taps as the app does. It fills the room the grid gives it ([key] tells one placed widget from another). A tap on
 * nothing that reacts opens the app, as the snapshot widget does. Until the app has been read, and when it has no widget
 * program, [fallback] draws the snapshot.
 */
@Composable
fun AppWidgetLive(app: String, key: String, settings: WidgetSettings, fallback: @Composable () -> Unit) {
  val context = LocalContext.current
  val look = LocalAppsSettings.current
  val viewModel: AppViewModel = viewModel(key = "home-widget-$key-$app") { AppViewModel.widget(context.applicationContext, app, look) }
  val state by viewModel.state.collectAsStateWithLifecycle()
  // Read again whenever the home comes to the front, and when the app changes anywhere on the phone.
  LifecycleStartEffect(viewModel) {
    viewModel.load()
    onStopOrDispose { }
  }
  LaunchedEffect(viewModel) { AppChanges.changes.filter { it.id == app }.collect { viewModel.load() } }
  val detail = state.detail
  val piece = state.screen?.piece
  if (detail == null || piece == null || state.gone) {
    fallback()
    return
  }
  val host = remember(detail) { appSandboxHost(detail, viewModel) }
  val motion = LocalMotion.current
  val stagger = remember { Stagger(motion.staggerMillis) }
  val shape = RoundedCornerShape(settings.cornerDp.dp)
  val open = { AppLaunch.open(context, app, reduced = motion.reduced) }
  val whole = wholeScreenPart(piece)
  val backdrop = backgroundOf(piece)
  Box(Modifier.fillMaxSize().clip(shape).background(MaterialTheme.colorScheme.surfaceContainer).pressTone(shape, onClick = open)) {
    ProvideAppScreen(state.screen?.live, host, back = false, tap = viewModel::tap, hoisted = backdrop != null) {
      if (backdrop != null) SandboxBackdrop(backdrop)
      if (whole != null) {
        PieceSandbox(whole, fill = true, ownsGestures = false, onPlainTap = open)
      } else {
        Box(Modifier.fillMaxSize().padding(settings.livePaddingDp.dp)) { ScreenIn(piece, animate = false, stagger = stagger) }
      }
    }
  }
}
