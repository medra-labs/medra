package dev.medra.app.ui.selection

import android.app.SearchManager
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.contextmenu.builder.item
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuItem
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuKeys
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuSession
import androidx.compose.foundation.text.contextmenu.modifier.appendTextContextMenuComponents
import androidx.compose.foundation.text.contextmenu.provider.LocalTextContextMenuToolbarProvider
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuProvider
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuDataProvider
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import dev.medra.app.R
import dev.medra.app.phone.PhoneSpeech
import dev.medra.app.phone.SpeakRequest
import dev.medra.app.settings.MoreAction
import dev.medra.app.settings.SelectionSettings
import dev.medra.app.ui.actions.Hint
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.render.lucide
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * What selected or tapped text can lead to in Medra (docs/DECISIONS.md, "Selecting text keeps the system's menu and adds
 * Curio's two actions"). [explain] opens the glance at [text] in its [context], under [anchor] (the text's bounds in the
 * window); [ask] opens Medra's field with the text quoted; [say] starts a conversation that says something (Remind, Save).
 */
class SelectionActions(
  val explain: (text: String, context: String?, anchor: Rect) -> Unit,
  val ask: (text: String) -> Unit,
  val say: (message: String) -> Unit,
  val settings: SelectionSettings = SelectionSettings(),
)

/** The selection's actions where Medra draws text; null where there is nothing to explain with, and the system's menu stays as it is. */
val LocalSelectionActions = staticCompositionLocalOf<SelectionActions?> { null }

/** A tap on a word in text Medra draws ([dev.medra.app.ui.motion.WordsIn]): the word, the text it is in, and its bounds in the window. */
class WordTap(val onWord: (word: String, context: String, anchor: Rect) -> Unit, val tapMaxMillis: Int)

val LocalWordTap = staticCompositionLocalOf<WordTap?> { null }

/** The keys of Medra's two items in the system's menu. Explain carries the text it is in, so the glance reads it in place. */
private data class ExplainKey(val context: String)

private data class AskKey(val context: String)

/**
 * The clipboard as text Medra draws gets it, which can take one copy for Medra instead of the phone: the selected text
 * reaches Explain and Ask through the system's own Copy, without the person's clipboard changing.
 */
class CapturingClipboard(private val real: Clipboard) : Clipboard {
  private var waiting: CompletableDeferred<String>? = null

  override suspend fun getClipEntry(): ClipEntry? = real.getClipEntry()

  override suspend fun setClipEntry(clipEntry: ClipEntry?) {
    val taker = waiting
    if (taker != null) {
      waiting = null
      taker.complete(clipEntry?.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString().orEmpty())
      return
    }
    real.setClipEntry(clipEntry)
  }

  override val nativeClipboard get() = real.nativeClipboard

  /** Runs [copy] and gives back what it copied, without it reaching the phone's clipboard, or null after [timeoutMillis]. */
  suspend fun take(timeoutMillis: Long, copy: () -> Unit): String? {
    val taker = CompletableDeferred<String>()
    waiting = taker
    copy()
    return withTimeoutOrNull(timeoutMillis) { taker.await() }.also { if (waiting === taker) waiting = null }
  }
}

/** When a selection's bar was last shown, so the tap that puts it away is not also a tap on a word. */
private object MenuClock {
  var shownAt = 0L
  var showing = false
}

/**
 * Text Medra draws that can be selected, with Explain and Ask Medra in its menu, and a tap on a word that gives the same
 * glance without selecting. [context] is the text it is part of, which the glance reads the word in. Outside a place with
 * [LocalSelectionActions] it is the system's plain selection.
 */
@Composable
fun MedraSelectable(context: String, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
  val actions = LocalSelectionActions.current
  if (actions == null) {
    SelectionContainer(modifier) { content() }
    return
  }
  val explainLabel = stringResource(R.string.explain)
  val askLabel = stringResource(R.string.ask_medra)
  val tap = remember(actions, context) {
    WordTap({ word, around, anchor -> actions.explain(word, around, anchor) }, actions.settings.tapMaxMillis)
  }
  val real = LocalClipboard.current
  val capturing = remember(real) { CapturingClipboard(real) }
  // The clipboard and the bar are this block's own, so the bar reads this place's actions and the copy it takes for
  // Explain and Ask comes back here.
  CompositionLocalProvider(LocalClipboard provides capturing) {
    ProvideMenu(
      modifier.appendTextContextMenuComponents {
        item(ExplainKey(context), explainLabel) { close() }
        item(AskKey(context), askLabel) { close() }
      },
      capturing,
    ) {
      SelectionContainer {
        CompositionLocalProvider(LocalWordTap provides tap.takeIf { actions.settings.tapWord }) { content() }
      }
    }
  }
}

/**
 * The selection bar's provider for one block of text: while the system asks for a menu it holds what the menu offers,
 * and the block draws Medra's bar for it, until the menu is closed or the selection goes.
 */
private class MenuProvider : TextContextMenuProvider {
  var shown by mutableStateOf<Pair<TextContextMenuDataProvider, CompletableDeferred<Unit>>?>(null)

  override suspend fun showTextContextMenu(dataProvider: TextContextMenuDataProvider) {
    val done = CompletableDeferred<Unit>()
    shown = dataProvider to done
    try {
      done.await()
    } finally {
      if (shown?.second === done) shown = null
    }
  }
}

@Composable
private fun ProvideMenu(modifier: Modifier, clipboard: CapturingClipboard, content: @Composable () -> Unit) {
  val provider = remember { MenuProvider() }
  var coordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
  CompositionLocalProvider(LocalTextContextMenuToolbarProvider provides provider) {
    Box(modifier.onGloballyPositioned { coordinates = it }) {
      content()
      val open = provider.shown
      val at = coordinates
      if (open != null && at != null) {
        val session = remember(open) { object : TextContextMenuSession { override fun close() { open.second.complete(Unit) } } }
        SelectionBar(session, open.first, { at }, clipboard)
      }
    }
  }
}

/**
 * A tap on a word of text laid out as [layout]: a short press that does not move and comes while no selection bar shows.
 * It opens the word's glance through [tap], with the whole [text] as its context.
 */
fun Modifier.wordTap(tap: WordTap, text: String, layout: () -> TextLayoutResult?): Modifier = composed {
  var coordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
  val latest by rememberUpdatedState(text)
  onGloballyPositioned { coordinates = it }.pointerInput(tap) {
    awaitEachGesture {
      val down = awaitFirstDown(requireUnconsumed = false)
      val wasShowing = MenuClock.showing || (MenuClock.shownAt != 0L && SystemClock.uptimeMillis() - MenuClock.shownAt < 300)
      val up = withTimeoutOrNull(tap.tapMaxMillis.toLong()) { waitForUpOrCancellation() } ?: return@awaitEachGesture
      if (wasShowing || (up.position - down.position).getDistance() > viewConfiguration.touchSlop) return@awaitEachGesture
      val result = layout() ?: return@awaitEachGesture
      val offset = result.getOffsetForPosition(up.position)
      val range = wordAt(latest, offset) ?: return@awaitEachGesture
      // Only a tap on the word itself, not in the space beside the end of a line.
      val box = result.getBoundingBox(range.first).let { first -> first.copy(right = result.getBoundingBox(range.last).right) }
      if (!box.inflate(4f).contains(up.position)) return@awaitEachGesture
      val coords = coordinates ?: return@awaitEachGesture
      val inWindow = Rect(coords.localToWindow(box.topLeft), coords.localToWindow(box.bottomRight))
      tap.onWord(latest.substring(range), latest, inWindow)
    }
  }
}

/**
 * Medra's selection bar, in place of the system's floating one: the system's Copy and Select all, Explain and Ask Medra,
 * and More with the actions [SelectionSettings.more] lists and the system's other items. Every icon has its name on a long
 * press and for TalkBack, and none is stressed over the others.
 */
@Composable
private fun SelectionBar(session: TextContextMenuSession, data: TextContextMenuDataProvider, anchor: () -> LayoutCoordinates, clipboard: CapturingClipboard) {
  val actions = LocalSelectionActions.current
  val settings = actions?.settings ?: SelectionSettings()
  val context = LocalContext.current
  val density = LocalDensity.current
  val scope = rememberCoroutineScope()
  val colors = MaterialTheme.colorScheme
  DisposableEffect(Unit) {
    MenuClock.showing = true
    MenuClock.shownAt = SystemClock.uptimeMillis()
    onDispose { MenuClock.showing = false; MenuClock.shownAt = SystemClock.uptimeMillis() }
  }
  val items = data.data().components.filterIsInstance<TextContextMenuItem>()
  val copy = items.firstOrNull { it.key == TextContextMenuKeys.CopyKey }
  val selectAll = items.firstOrNull { it.key == TextContextMenuKeys.SelectAllKey }
  val explain = items.firstOrNull { it.key is ExplainKey }
  val ask = items.firstOrNull { it.key is AskKey }
  val system = items.filter { it !== copy && it !== selectAll && it !== explain && it !== ask }
    .map { item -> MoreItem.System(item.label) { item.onClick(session) } }
  val more = moreItems(if (actions != null && copy != null) settings.more else emptyList(), system)
  val bar = barActions(copy != null, selectAll != null, actions != null && explain != null, more.size)
  var moreOpen by remember { mutableStateOf(false) }
  // The selection's own bounds, in the window, so the bar sits above it (below when there is no room).
  val coords = anchor()
  val bounds = data.contentBounds(coords)
  val rect = Rect(coords.localToWindow(bounds.topLeft), coords.localToWindow(bounds.bottomRight))
  /** Reads the selection through the system's Copy, which stays off the phone's clipboard, then hands it on. */
  val withText: ((String) -> Unit) -> Unit = { use ->
    val copier = copy
    if (copier != null) scope.launch {
      val text = clipboard.take(settings.readSelectionMillis.toLong()) { copier.onClick(session) }
      session.close()
      if (!text.isNullOrBlank()) use(text)
    }
  }
  Popup(popupPositionProvider = remember(rect, density) { AboveOrBelow(rect, with(density) { 12.dp.roundToPx() }, with(density) { 10.dp.roundToPx() }) }, properties = PopupProperties(focusable = false, clippingEnabled = false)) {
    Column {
      val shape = RoundedCornerShape(24.dp)
      Row(
        Modifier.background(colors.surfaceContainerHigh, shape).border(BorderStroke(1.dp, colors.outlineVariant), shape).padding(4.dp).testTag("selection-bar"),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
      ) {
        bar.forEach { action ->
          when (action) {
            BarAction.Copy -> BarIcon("copy", stringResource(R.string.copy)) { copy?.onClick?.invoke(session) }
            BarAction.SelectAll -> BarIcon("scan-text", stringResource(R.string.select_all)) { selectAll?.onClick?.invoke(session) }
            BarAction.Explain -> BarIcon("lightbulb", stringResource(R.string.explain)) {
              val around = (explain?.key as? ExplainKey)?.context
              val handles = with(density) { settings.handleDp.dp.toPx() }
              withText { text -> actions?.explain?.invoke(text, around, selectionAnchor(rect, handles)) }
            }
            BarAction.Ask -> BarIcon("message-circle", stringResource(R.string.ask_medra)) { withText { text -> actions?.ask?.invoke(text) } }
            BarAction.More -> BarIcon("ellipsis-vertical", stringResource(R.string.more)) { moreOpen = !moreOpen }
          }
        }
      }
      if (moreOpen) {
        val menuShape = RoundedCornerShape(20.dp)
        Column(
          Modifier.align(androidx.compose.ui.Alignment.End).padding(top = 8.dp).width(184.dp)
            .background(colors.surfaceContainerHigh, menuShape).border(BorderStroke(1.dp, colors.outlineVariant), menuShape).padding(6.dp).testTag("selection-more"),
        ) {
          more.forEach { item ->
            when (item) {
              is MoreItem.Medra -> MoreRow(moreIcon(item.action), stringResource(moreLabel(item.action))) {
                withText { text -> runMore(context, item.action, text, actions) }
              }
              is MoreItem.System -> MoreRow(null, item.label) { item.run() }
            }
          }
        }
      }
    }
  }
}

private fun moreLabel(action: MoreAction): Int = when (action) {
  MoreAction.Share -> R.string.share
  MoreAction.Search -> R.string.search
  MoreAction.Listen -> R.string.listen
  MoreAction.Remind -> R.string.remind
  MoreAction.Save -> R.string.save_text
}

/** Does one of Medra's More actions with the selected [text]. */
private fun runMore(context: Context, action: MoreAction, text: String, actions: SelectionActions?) {
  when (action) {
    MoreAction.Share -> runCatching {
      context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
    MoreAction.Search -> runCatching {
      context.startActivity(Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, text).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
    MoreAction.Listen -> kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch {
      PhoneSpeech.speak(context.applicationContext, SpeakRequest(text, java.util.Locale.getDefault().toLanguageTag(), 1f, 1f))
    }
    MoreAction.Remind -> actions?.say?.invoke(context.getString(R.string.remind_message, text))
    MoreAction.Save -> actions?.say?.invoke(context.getString(R.string.save_message, text))
  }
}

@Composable
private fun BarIcon(icon: String, label: String, onClick: () -> Unit) {
  val shape = RoundedCornerShape(14.dp)
  Hint(label) {
    Box(Modifier.size(42.dp).pressTone(shape, onClick = onClick).semantics { contentDescription = label }, contentAlignment = androidx.compose.ui.Alignment.Center) {
      lucide(icon)?.let { Icon(it, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurface) }
    }
  }
}

@Composable
private fun MoreRow(icon: String?, label: String, onClick: () -> Unit) {
  val shape = RoundedCornerShape(14.dp)
  Row(Modifier.fillMaxWidth().height(44.dp).pressTone(shape, onClick = onClick).padding(horizontal = 10.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
    if (icon != null) lucide(icon)?.let { Icon(it, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) } else Box(Modifier.size(20.dp))
    Text(label, Modifier.padding(start = 12.dp), style = MaterialTheme.typography.bodyMedium)
  }
}

/** Puts the bar centred above [target] (in the window), or below it when there is no room above, inside the window's edges. */
private class AboveOrBelow(private val target: Rect, private val gap: Int, private val margin: Int) : PopupPositionProvider {
  override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
    val x = (target.center.x - popupContentSize.width / 2f).toInt().coerceIn(margin, (windowSize.width - popupContentSize.width - margin).coerceAtLeast(margin))
    // The bar's own row is the first ~52 dp; More opens under it, so only the row has to fit above.
    val row = popupContentSize.height.coerceAtMost(gap * 5)
    val above = target.top.toInt() - row - gap
    val y = if (above >= margin) above else target.bottom.toInt() + gap
    return IntOffset(x, y)
  }
}

/** For a test: the text a [ClipEntry] holds. */
internal fun ClipEntry.text(): String? = clipData.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()

internal fun clipOf(text: String): ClipEntry = ClipEntry(ClipData.newPlainText("", text))

