package dev.medra.app.ui.selection

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.medra.app.GeneratedPage
import dev.medra.app.R
import dev.medra.app.data.PagesClient
import dev.medra.app.settings.SelectionSettings
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.MedraEase
import dev.medra.app.ui.motion.Stagger
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.pages.PageContent
import dev.medra.app.ui.pages.PageViewModel
import dev.medra.app.ui.render.lucide
import kotlin.math.roundToInt

/** A glance asked for: [text] in its [context], to open under [anchor], the text's bounds in the window. */
data class GlanceRequest(val text: String, val context: String?, val anchor: Rect, val nonce: Long = System.nanoTime())

/** Where the glance goes: under the text when it fits, above it when it does not, and inside the screen either way. */
fun glanceTop(anchor: Rect, height: Int, screen: Int, gap: Int, margin: Int): Int {
  val below = anchor.bottom.roundToInt() + gap
  val above = anchor.top.roundToInt() - gap - height
  return when {
    below + height <= screen - margin -> below
    above >= margin -> above
    else -> (screen - margin - height).coerceAtLeast(margin)
  }
}

/**
 * The glance at a selection or a tapped word, in place under the text (docs/DECISIONS.md, "Selecting text keeps the
 * system's menu and adds Curio's two actions"). It is Medra's own answer, written by the server's explainer and drawn by
 * the same reader and pieces as the chat ([PageContent]): one sentence, or a small card when a picture says it better. Its
 * arrow grows it into the fuller answer below, in the same card. A tap beside it, or Back, puts it away; a piece in it that
 * asks Medra starts a conversation with that ([onAsk]).
 */
@Composable
fun GlanceHost(request: GlanceRequest?, settings: SelectionSettings, onClose: () -> Unit, onAsk: (String) -> Unit, modifier: Modifier = Modifier, onExpand: ((GlanceRequest, String) -> Unit)? = null) {
  val motion = LocalMotion.current
  var origin by remember { mutableStateOf(Offset.Zero) }
  // Registered when it shows, so it is the newest and comes before the screens' own back.
  if (request != null) BackHandler { onClose() }
  Box(modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInWindow() }) {
    if (request != null) Box(Modifier.fillMaxSize().testTag("glance-scrim").clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClose))
    // The last request stays drawn while the card folds away.
    var shown by remember { mutableStateOf(request) }
    if (request != null) shown = request
    val visible = remember { MutableTransitionState(false) }
    visible.targetState = request != null
    val current = shown ?: return@Box
    val anchor = current.anchor.translate(-origin)
    Layout(
      content = {
        AnimatedVisibility(
          visibleState = visible,
          enter = fadeIn(tween(if (motion.reduced) 0 else settings.openMillis, easing = MedraEase)) +
            scaleIn(tween(if (motion.reduced) 0 else settings.openMillis, easing = MedraEase), initialScale = 0.94f, transformOrigin = TransformOrigin(0.5f, 0f)),
          exit = fadeOut(tween(if (motion.reduced) 0 else settings.closeMillis, easing = MedraEase)) +
            scaleOut(tween(if (motion.reduced) 0 else settings.closeMillis, easing = MedraEase), targetScale = 0.96f, transformOrigin = TransformOrigin(0.5f, 0f)),
        ) {
          key(current.nonce) { GlanceCard(current, settings, onAsk, onExpand) }
        }
      },
    ) { measurables, constraints ->
      if (measurables.isEmpty()) return@Layout layout(constraints.maxWidth, constraints.maxHeight) {}
      val margin = settings.glanceMarginDp.dp.roundToPx()
      val width = (constraints.maxWidth - 2 * margin).coerceAtLeast(0)
      val most = (constraints.maxHeight * settings.glanceMaxHeightShare).roundToInt()
      val card = measurables.first().measure(constraints.copy(minWidth = width, maxWidth = width, minHeight = 0, maxHeight = most))
      layout(constraints.maxWidth, constraints.maxHeight) {
        card.place(margin, glanceTop(anchor, card.height, constraints.maxHeight, settings.glanceGapDp.dp.roundToPx(), margin))
      }
    }
  }
}

@Composable
private fun GlanceCard(request: GlanceRequest, settings: SelectionSettings, onAsk: (String) -> Unit, onExpand: ((GlanceRequest, String) -> Unit)?) {
  val context = LocalContext.current
  val motion = LocalMotion.current
  val colors = MaterialTheme.colorScheme
  // The glance's readers live as long as the card: closing it stops what is still being written.
  val owner = remember { object : ViewModelStoreOwner { override val viewModelStore = ViewModelStore() } }
  DisposableEffect(owner) { onDispose { owner.viewModelStore.clear() } }
  val client = remember { PagesClient() }
  val key = GeneratedPage(conversation = "", turn = 0, title = request.text)
  val glance: PageViewModel = viewModel(viewModelStoreOwner = owner, key = "glance") {
    PageViewModel(context.applicationContext, key, client, source = { client.explain(request.text, request.context) })
  }
  var more by remember { mutableStateOf(false) }
  // What the glance said so far, the fuller answer included once it was asked for: the conversation it expands into goes on from it.
  val said = remember { arrayOf("", "") }
  val shape = RoundedCornerShape(22.dp)
  val scroll = rememberScrollState()
  Column(
    Modifier.fillMaxWidth().background(colors.surfaceContainerHigh, shape).border(BorderStroke(1.dp, colors.outlineVariant), shape)
      .clickable(remember { MutableInteractionSource() }, indication = null) {}
      .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 6.dp).testTag("glance"),
  ) {
    Text(
      request.text.trim().take(settings.glanceTitleChars),
      style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
    Column(Modifier.weight(1f, fill = false).verticalScroll(scroll).padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
      val state by glance.state.collectAsStateWithLifecycle()
      said[0] = state.text
      val stagger = remember { Stagger(motion.staggerMillis) }
      LaunchedEffect(glance) { glance.asks.collect(onAsk) }
      // A glance is not selectable again inside itself: a word in it opens nothing more.
      androidx.compose.runtime.CompositionLocalProvider(LocalSelectionActions provides null) {
        PageContent(state, glance, stagger, onAsk)
        androidx.compose.animation.AnimatedVisibility(more, enter = fadeIn(tween(if (motion.reduced) 0 else settings.openMillis)) + expandVertically(tween(if (motion.reduced) 0 else settings.openMillis, easing = MedraEase))) {
          val fuller: PageViewModel = viewModel(viewModelStoreOwner = owner, key = "more") {
            PageViewModel(context.applicationContext, key, client, source = { client.explain(request.text, request.context, more = true) })
          }
          val moreState by fuller.state.collectAsStateWithLifecycle()
          said[1] = moreState.text
          LaunchedEffect(fuller) { fuller.asks.collect(onAsk) }
          Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { PageContent(moreState, fuller, remember { Stagger(motion.staggerMillis) }, onAsk) }
        }
      }
    }
    val turn by animateFloatAsState(if (more) 90f else 0f, tween(if (motion.reduced) 0 else settings.openMillis, easing = MedraEase), label = "arrow")
    val label = stringResource(if (more) R.string.glance_less else R.string.glance_more)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
      // The same explanation, continued as a conversation full screen.
      if (onExpand != null) {
        val expand = stringResource(R.string.chat_expand)
        Box(
          Modifier.size(40.dp).pressTone(RoundedCornerShape(12.dp)) { onExpand(request, said.filter { it.isNotBlank() }.joinToString("\n\n")) }
            .semantics { contentDescription = expand }.testTag("glance-expand"),
          contentAlignment = Alignment.Center,
        ) {
          lucide("maximize-2")?.let { Icon(it, null, Modifier.size(18.dp), tint = colors.onSurfaceVariant) }
        }
      }
      Box(
        Modifier.size(40.dp).pressTone(RoundedCornerShape(12.dp)) { more = !more }.semantics { contentDescription = label }.testTag("glance-more"),
        contentAlignment = Alignment.Center,
      ) {
        lucide("chevron-right")?.let { Icon(it, null, Modifier.size(20.dp).graphicsLayer { rotationZ = turn }, tint = colors.onSurfaceVariant) }
      }
    }
  }
}
