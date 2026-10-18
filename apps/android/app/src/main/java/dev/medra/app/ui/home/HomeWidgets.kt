package dev.medra.app.ui.home

import android.appwidget.AppWidgetProviderInfo
import android.view.ViewGroup
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntOffsetAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import dev.medra.app.R
import dev.medra.app.data.AppEntry
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.MedraEase
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.motion.tweenOrSnap
import dev.medra.app.ui.render.lucide
import dev.medra.app.widgets.MedraWidgetHost
import kotlinx.coroutines.withTimeoutOrNull

/** What a page of the home draws: an icon (an installed app or a Medra app) or a widget it hosts. */
sealed interface PageThing {
  val id: String
  val item: HomeItem

  data class Icon(val app: AppEntry) : PageThing {
    override val id: String get() = app.packageName
    override val item: HomeItem get() = HomeItem.App(app.packageName)
  }

  data class Hosted(val widget: HomeItem.Widget) : PageThing {
    override val id: String get() = widget.id
    override val item: HomeItem get() = widget
  }
}

/** One line of the edit mode's Add menu that puts a widget on the home. */
class WidgetOffer(val label: String, val icon: String, val onPick: () -> Unit)

/**
 * A widget on a page of the home, drawn by the system's host view at its places. Outside editing it is the widget's own:
 * taps reach it, and touching and holding it edits the home. While editing, a tap chooses it, and it sits on a tone like
 * a chosen icon.
 */
@Composable
internal fun HostedWidgetCell(
  widget: HomeItem.Widget,
  cell: Cell,
  cellW: Dp,
  rowH: Dp,
  editing: Boolean,
  selected: Boolean,
  reflowMillis: Int,
  onSelect: () -> Unit,
  onHeld: () -> Unit,
) {
  val context = LocalContext.current
  val density = LocalDensity.current
  val motion = LocalMotion.current
  val target = with(density) { IntOffset((cellW * cell.col).roundToPx(), (rowH * cell.row).roundToPx()) }
  val offset by animateIntOffsetAsState(target, motion.tweenOrSnap(reflowMillis, easing = MedraEase), label = "widget slot")
  val width = cellW * cell.width
  val height = rowH * cell.height
  val tone = MaterialTheme.colorScheme.onSurface
  val toneAlpha by animateFloatAsState(if (selected) 0.12f else if (editing) 0.05f else 0f, motion.tweenOrSnap(motion.pressMillis, easing = MedraEase), label = "widget tone")
  val view = remember(widget.widgetId) { MedraWidgetHost.createView(context, widget.widgetId) }
  val label = stringResource(R.string.widget_label)
  Box(
    Modifier.offset { offset }.size(width, height).padding(4.dp)
      .drawBehind { if (toneAlpha > 0f) drawRoundRect(tone.copy(alpha = toneAlpha), cornerRadius = CornerRadius(24.dp.toPx())) }
      // Looks at the touches before the widget does and takes none of them, so the widget still gets its taps.
      .pointerInput(editing) {
        if (editing) return@pointerInput
        // A hold is a finger that stays: one that moves (a page swipe, the drawer pulled up) or lifts first is not one.
        awaitEachGesture {
          val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
          val slop = viewConfiguration.touchSlop
          val ended = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
            while (true) {
              val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
              if (!change.pressed || change.isConsumed || (change.position - down.position).getDistance() > slop) break
            }
            true
          }
          if (ended == null) onHeld()
        }
      },
  ) {
    if (view == null) {
      Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(24.dp)))
    } else {
      val wDp = width.value - 8f
      val hDp = height.value - 8f
      AndroidView(
        factory = { (view.parent as? ViewGroup)?.removeView(view); view },
        modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(24.dp)),
        update = { MedraWidgetHost.size(it, wDp, hDp) },
      )
    }
    if (editing) Box(Modifier.fillMaxSize().clickable(onClick = onSelect).semantics { contentDescription = label })
  }
}

/** The other apps' widgets, to put one on the home. A plain list: the app's name, then the widget's. */
@Composable
internal fun OtherWidgetsDialog(onPick: (AppWidgetProviderInfo) -> Unit, onDismiss: () -> Unit) {
  val context = LocalContext.current
  val providers = remember { MedraWidgetHost.othersInstalled(context) }
  val colors = MaterialTheme.colorScheme
  Dialog(onDismissRequest = onDismiss) {
    Column(Modifier.fillMaxWidth().heightIn(max = 520.dp).background(colors.surfaceContainer, RoundedCornerShape(28.dp)).padding(vertical = 16.dp)) {
      Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.other_widgets_title), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        val close = stringResource(R.string.back)
        Box(Modifier.size(40.dp).pressTone(RoundedCornerShape(20.dp), onClick = onDismiss).semantics { contentDescription = close }, contentAlignment = Alignment.Center) {
          lucide("x")?.let { Icon(it, null, Modifier.size(20.dp), tint = colors.onSurfaceVariant) }
        }
      }
      if (providers.isEmpty()) {
        Text(stringResource(R.string.other_widgets_none), Modifier.padding(20.dp), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
      } else {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(2.dp)) {
          items(providers, key = { it.provider.flattenToString() }) { info ->
            val appName = remember(info) { runCatching { context.packageManager.getApplicationLabel(context.packageManager.getApplicationInfo(info.provider.packageName, 0)).toString() }.getOrDefault(info.provider.packageName) }
            val name = remember(info) { info.loadLabel(context.packageManager) }
            Column(Modifier.fillMaxWidth().pressTone(RoundedCornerShape(16.dp)) { onPick(info) }.padding(horizontal = 20.dp, vertical = 10.dp)) {
              Text(name, style = MaterialTheme.typography.bodyLarge)
              Text(appName, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
            }
          }
        }
      }
    }
  }
}
