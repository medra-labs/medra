package dev.medra.app.ui.components

import dev.medra.app.ui.home.keyboardHeight
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.ui.platform.LocalDensity
import kotlinx.coroutines.delay
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import dev.medra.app.R
import dev.medra.app.settings.PickerSettings
import dev.medra.app.ui.motion.Disclosure
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.close
import dev.medra.app.ui.motion.open
import dev.medra.app.ui.motion.press
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.render.lucide
import java.text.Normalizer
import java.util.Locale

/** One thing a picker offers: its [key], what it is called, a quieter [line] under it, and [names] the search also finds it by. */
data class PickerItem(val key: String, val title: String, val line: String? = null, val names: List<String> = emptyList(), val dim: Boolean = false)

/** The one rule for what a picker's search finds, for every list that uses it: words without accents or case, all of them somewhere. */
object PickerSearch {
  private val marks = Regex("\\p{Mn}+")

  fun fold(text: String): String = marks.replace(Normalizer.normalize(text, Normalizer.Form.NFD), "").lowercase(Locale.ROOT)

  /** How well [query] matches [names] (the first is the title): lower is better, null when one of its words is nowhere. */
  fun rank(query: String, names: List<String>): Int? {
    val terms = fold(query).split(' ').filter { it.isNotBlank() }
    if (terms.isEmpty()) return 0
    val folded = names.map(::fold)
    val title = folded.firstOrNull().orEmpty()
    val others = folded.drop(1)
    var total = 0
    for (term in terms) {
      total +=
        when {
          title == term -> 0
          title.startsWith(term) -> 1
          words(title).any { it.startsWith(term) } -> 2
          others.any { it == term || it.startsWith(term) } -> 3
          others.any { name -> words(name).any { it.startsWith(term) } } -> 4
          folded.any { term in it } -> 5
          else -> return null
        }
    }
    return total
  }

  private fun words(text: String): List<String> = text.split(' ', '-', '/', '(', ')').filter { it.isNotEmpty() }

  /** The items that match [query], best first, keeping their order among equals. */
  fun filter(query: String, items: List<PickerItem>): List<PickerItem> = filterBy(query, items) { listOf(it.title) + it.names }

  /** Any list's things that match [query] by their [names] (the first is the title), best first, keeping their order among equals. */
  fun <T> filterBy(query: String, items: List<T>, names: (T) -> List<String>): List<T> =
    if (query.isBlank()) items
    else items.mapIndexedNotNull { i, item -> rank(query, names(item))?.let { Triple(it, i, item) } }.sortedWith(compareBy({ it.first }, { it.second })).map { it.third }
}

/**
 * Picking one thing from a long list by typing (elastic-ui's Combobox): a tray that says what is chosen and, tapped, grows
 * down in place into a search field and the options. The search filters as it is typed, the chosen option takes the fill
 * tone with a check, and picking one folds the tray back. [items] are already filtered by the caller (with
 * [PickerSearch.filter] for a list on the phone, or a server's answer to [query]); [footer] is a last row that is always
 * there, such as "add by address". The open tray takes the focus to its field, so the keyboard comes up ready.
 *
 * With [many], it picks several: every key in it takes the fill tone with a check, a tap on one turns it on or off through
 * [onPick], and the tray stays open until it is tapped closed.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SearchPicker(
  label: String,
  items: List<PickerItem>,
  chosen: String?,
  chosenTitle: String?,
  query: String,
  onQuery: (String) -> Unit,
  open: Boolean,
  onOpen: (Boolean) -> Unit,
  onPick: (String) -> Unit,
  modifier: Modifier = Modifier,
  many: Set<String>? = null,
  placeholder: String = stringResource(R.string.picker_choose),
  searchLabel: String = stringResource(R.string.search),
  emptyText: String = pickerEmptyText(query, stringResource(R.string.picker_none), stringResource(R.string.picker_nothing, query.trim())),
  tag: String = "picker",
  loading: Boolean = false,
  settings: PickerSettings = PickerSettings(),
  footer: (@Composable () -> Unit)? = null,
  /**
   * Whether it has a trigger that says what is chosen. A picker that only adds (an agent's "Añadir") opens straight to its
   * search with nothing chosen, so its label is its header and a cross there folds it.
   */
  trigger: Boolean = true,
) {
  val colors = MaterialTheme.colorScheme
  val motion = LocalMotion.current
  val shape = RoundedCornerShape(16.dp)
  val focus = remember { FocusRequester() }
  val source = remember { MutableInteractionSource() }
  val focused by source.collectIsFocusedAsState()
  val tray by animateColorAsState(if (open || focused) colors.surfaceContainerHigh else colors.surfaceContainer, motion.press(), label = "picker tray")
  LaunchedEffect(open) { if (open) runCatching { focus.requestFocus() } }
  // Back folds an open tray before it leaves the screen, as it closes any other thing opened in place.
  BackHandler(enabled = open) { onOpen(false) }
  // Open, the tray and its options are scrolled into view above the keyboard, again as the keyboard or the options change.
  val seen = remember { BringIntoViewRequester() }
  val keyboard = keyboardHeight()
  LaunchedEffect(open, keyboard, items.size) {
    if (open) {
      delay(settings.revealDelayMillis)
      runCatching { seen.bringIntoView() }
    }
  }
  Column(modifier.fillMaxWidth().testTag(tag), verticalArrangement = Arrangement.spacedBy(6.dp)) {
    if (trigger) {
      Text(label, Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
    } else {
      val close = stringResource(R.string.cancel)
      Row(Modifier.fillMaxWidth().heightIn(min = 40.dp).padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
        Box(
          Modifier.size(40.dp).pressTone(RoundedCornerShape(20.dp), role = Role.Button) { onOpen(false) }.semantics { contentDescription = close }.testTag("$tag-close"),
          contentAlignment = Alignment.Center,
        ) { lucide("x")?.let { Icon(it, null, Modifier.size(18.dp), tint = colors.onSurfaceVariant) } }
      }
    }
    Column(Modifier.fillMaxWidth().bringIntoViewRequester(seen).animateContentSize(if (open) motion.open() else motion.close()).clip(shape).background(tray, shape)) {
      // The trigger: what is chosen, and a chevron that says it opens.
      if (trigger) Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).pressTone(shape, role = Role.Button) { onOpen(!open) }.padding(horizontal = 14.dp, vertical = 10.dp).testTag("$tag-trigger"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        FadingText(
          chosenTitle ?: placeholder,
          Modifier.weight(1f),
          style = MaterialTheme.typography.bodyLarge.copy(fontWeight = if (chosenTitle != null) FontWeight.Medium else FontWeight.Normal),
          color = if (chosenTitle != null) colors.onSurface else colors.onSurfaceVariant,
        )
        lucide(if (open) "chevron-up" else "chevron-down")?.let { Icon(it, null, Modifier.size(18.dp), tint = colors.onSurfaceVariant) }
      }
      Disclosure(open) {
        Column(Modifier.fillMaxWidth().padding(start = 6.dp, end = 6.dp, bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
          PickerSearchField(query, onQuery, searchLabel, "$tag-search", focus = focus, source = source)
          if (items.isEmpty() && !loading) {
            Text(emptyText, Modifier.padding(horizontal = 10.dp, vertical = 14.dp).testTag("$tag-empty"), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
          }
          LazyColumn(Modifier.fillMaxWidth().heightIn(max = settings.listMaxHeightDp.dp).testTag("$tag-list"), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            items(items, key = { it.key }) { item ->
              val on = if (many != null) item.key in many else item.key == chosen
              PickerRow(item, on, "$tag-item-${item.key}", if (many != null) Role.Checkbox else Role.RadioButton) { onPick(item.key) }
            }
          }
          footer?.invoke()
        }
      }
    }
  }
}

/**
 * The search field of a picker, for any list searched by typing (a picker's tray, a sheet's list): a tray a tone above
 * what it sits on, with its icon and a cross to clear it. What it finds is [PickerSearch]'s rule, applied by the caller.
 */
@Composable
fun PickerSearchField(
  query: String,
  onQuery: (String) -> Unit,
  label: String,
  tag: String,
  modifier: Modifier = Modifier,
  focus: FocusRequester = remember { FocusRequester() },
  source: MutableInteractionSource = remember { MutableInteractionSource() },
) {
  val colors = MaterialTheme.colorScheme
  val focusManager = LocalFocusManager.current
  Row(
    modifier.fillMaxWidth().height(44.dp).clip(RoundedCornerShape(12.dp)).background(colors.surfaceContainerHighest).padding(horizontal = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    lucide("search")?.let { Icon(it, null, Modifier.size(18.dp), tint = colors.onSurfaceVariant) }
    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
      if (query.isEmpty()) Text(label, style = MaterialTheme.typography.bodyLarge, color = colors.onSurfaceVariant)
      BasicTextField(
        query,
        onQuery,
        Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = label }.testTag(tag),
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
        cursorBrush = SolidColor(colors.onSurface),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
        interactionSource = source,
      )
    }
    if (query.isNotEmpty()) {
      lucide("x")?.let {
        Icon(it, stringResource(R.string.clear), Modifier.size(28.dp).clip(RoundedCornerShape(50)).pressTone(RoundedCornerShape(50)) { onQuery(""); runCatching { focus.requestFocus() } }.padding(5.dp), tint = colors.onSurfaceVariant)
      }
    }
  }
}

/** One option: chosen is the fill tone with a check (docs/DESIGN.md), the rest sit on the tray and take a tone when pressed. */
@Composable
private fun PickerRow(item: PickerItem, chosen: Boolean, tag: String, role: Role, onClick: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  val motion = LocalMotion.current
  val ground by animateColorAsState(if (chosen) colors.primary else colors.surfaceContainerHigh.copy(alpha = 0f), motion.press(), label = "option tone")
  val ink by animateColorAsState(if (chosen) colors.onPrimary else colors.onSurface, motion.press(), label = "option ink")
  val shape = RoundedCornerShape(12.dp)
  Row(
    Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(shape).background(ground).semantics { selected = chosen }
      .pressTone(shape, role = role, onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp).testTag(tag),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      FadingText(item.title, style = MaterialTheme.typography.bodyLarge, color = if (item.dim && !chosen) ink.copy(alpha = 0.55f) else ink)
      // A registry server's description can be long: two lines, then it is cut where it fits.
      item.line?.let { Text(it, Modifier.heightIn(max = 40.dp), style = MaterialTheme.typography.bodySmall, color = ink.copy(alpha = if (chosen) 0.8f else 0.65f), maxLines = 2) }
    }
    if (chosen) lucide("check")?.let { Icon(it, null, Modifier.size(18.dp), tint = ink) }
  }
}

/** What an empty list says: with nothing searched, that there is nothing to choose; with a search, that nothing matches it. */
internal fun pickerEmptyText(query: String, none: String, nothingMatches: String): String = if (query.isBlank()) none else nothingMatches
