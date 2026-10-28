package dev.medra.app.ui.fields

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import dev.medra.app.R
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.blurLeft
import dev.medra.app.ui.motion.canBlur
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.render.lucide
import kotlin.math.roundToInt

/**
 * A search that grows out of its icon (elastic-ui's SearchMorph): at rest a button with a magnifier, pressed it widens
 * into the field around the icon, which never moves, and takes the focus. The text comes into focus once there is room
 * and leaves at once. Left empty it folds back into the button; with a query it stays open, with a button to clear it.
 * Escape clears the query, and then lets go of the field. The widening is a real change of width, the text is never scaled.
 */
@Composable
fun SearchMorph(
  query: String,
  onQuery: (String) -> Unit,
  modifier: Modifier = Modifier,
  label: String = stringResource(R.string.search),
  onSubmit: (() -> Boolean)? = null,
  /** A new value opens the search with the focus in it and the keyboard up, as if it had been pressed (0 asks nothing). */
  openRequest: Int = 0,
  /** Open at rest as a tray with its label, as the Medra page's search: it takes the focus only when tapped, and never folds. */
  tray: Boolean = false,
) {
  val settings = LocalFieldSettings.current
  val motion = LocalMotion.current
  val colors = MaterialTheme.colorScheme
  var open by remember { mutableStateOf(tray || query.isNotEmpty()) }
  var hadFocus by remember { mutableStateOf(false) }
  val focus = remember { FocusRequester() }
  val focusManager = LocalFocusManager.current
  val shape = RoundedCornerShape(settings.barRadius)
  val width by animateFloatAsState(if (open) 1f else 0f, tween(settings.millis(if (open) settings.searchOpenMillis else settings.searchCloseMillis, motion), easing = EmphasizedEase), label = "search width")
  val textMillis = settings.millis(if (open) settings.searchTextMillis else settings.searchTextLeaveMillis, motion)
  val textDelay = settings.millis(if (open) settings.searchTextDelayMillis else 0, motion)
  val text by animateFloatAsState(if (open) 1f else 0f, tween(textMillis, textDelay, SoftEase), label = "search text")
  val blur = with(LocalDensity.current) { 2.dp.toPx() }
  val closed = settings.searchClosedWidth
  // Opened by a press, it takes the focus once the field is there to take it.
  LaunchedEffect(open) { if (open && query.isEmpty() && !tray) focus.requestFocus() }
  // Asked from outside (the drawer opened by its button): open, or take the focus again if it is open already.
  LaunchedEffect(openRequest) { if (openRequest > 0) { if (open) focus.requestFocus() else open = true } }
  Box(
    modifier.height(closed).clip(shape).background(colors.surfaceVariant.copy(alpha = if (open) 1f else 0f), shape)
      .layout { measurable, constraints ->
        val full = constraints.maxWidth
        val w = (closed.roundToPx() + (full - closed.roundToPx()) * width).roundToInt()
        val placeable = measurable.measure(constraints.copy(minWidth = w, maxWidth = w))
        layout(w, placeable.height) { placeable.place(0, 0) }
      },
  ) {
    // The icon stays where the field's icon sits, so the button reads as opening into the field around it.
    lucide("search")?.let { Icon(it, null, Modifier.align(Alignment.CenterStart).padding(start = 11.dp).size(18.dp), tint = colors.onSurfaceVariant) }
    if (open || text > 0f) {
      Box(
        Modifier.fillMaxHeight().padding(start = 36.dp, end = 36.dp).graphicsLayer {
          alpha = text
          val radius = blurLeft(text, blur)
          if (canBlur() && radius > 0.5f) renderEffect = BlurEffect(radius, radius, TileMode.Decal)
        },
        contentAlignment = Alignment.CenterStart,
      ) {
        if (query.isEmpty()) Text(label, style = MaterialTheme.typography.bodyLarge, color = colors.onSurfaceVariant)
        BasicTextField(
          query,
          onQuery,
          Modifier.focusRequester(focus).semantics { contentDescription = label }
            .onFocusChanged {
              // The field reports "not focused" when it first appears, before the focus it asked for arrives: only a field that
              // had the focus and lost it folds, or it would close the moment it opened.
              if (it.isFocused) hadFocus = true
              else if (hadFocus) { hadFocus = false; if (searchFoldsOnBlur(query) && !tray) open = false }
            }
            .onPreviewKeyEvent {
              if (it.key == Key.Escape && it.type == KeyEventType.KeyDown) {
                when (searchEscape(query)) { EscapeStep.Clear -> onQuery(""); EscapeStep.Release -> focusManager.clearFocus() }
                true
              } else false
            },
          singleLine = true,
          textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
          cursorBrush = SolidColor(colors.onSurface),
          keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
          // The keyboard's search key does what the caller says (the drawer opens its first app); with nothing done, it puts the keyboard away.
          keyboardActions = KeyboardActions(onSearch = { if (onSubmit?.invoke() != true) focusManager.clearFocus() }),
        )
      }
    }
    if (open && query.isNotEmpty()) {
      lucide("x")?.let {
        Icon(it, stringResource(R.string.clear), Modifier.align(Alignment.CenterEnd).padding(end = 8.dp).size(24.dp).clip(RoundedCornerShape(50)).pressTone(RoundedCornerShape(50)) { onQuery(""); focus.requestFocus() }.padding(5.dp), tint = colors.onSurfaceVariant)
      }
    }
    // At rest the whole box is this button; open, it steps aside for the field.
    if (!open) Box(Modifier.matchParentSize().pressTone(shape) { open = true }.semantics { contentDescription = label })
  }
}
