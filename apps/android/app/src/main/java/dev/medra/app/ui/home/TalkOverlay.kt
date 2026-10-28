package dev.medra.app.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.medra.app.R
import dev.medra.app.settings.BarSettings
import dev.medra.app.ui.chat.ChatPanel
import dev.medra.app.ui.chat.ChatViewModel
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.MedraEase

/** What the field opened by holding Home, or by Ask Medra on a selection, says before the person writes: a quote, or nothing. */
data class TalkRequest(
  val quote: String? = null,
  /** Said at once as the conversation opens (what was typed in the Ask widget, the person's own words for a widget's tap). */
  val say: String? = null,
  /** The app the chat is opened from (a widget's), which the conversation has in context, and its name. */
  val app: String? = null,
  val appName: String? = null,
  val nonce: Long = System.nanoTime(),
)

/**
 * The conversation that holding Home (or Ask Medra on a selection) opens over the current screen. It lives apart from
 * any screen, so it goes on while the person comes and goes: opened again within [BarSettings.talkKeepMinutes] it is the
 * same conversation, later (or with a new quote, or once it was expanded) a new one.
 */
class TalkChat {
  private class Owner : ViewModelStoreOwner { override val viewModelStore = ViewModelStore() }
  private var owner = Owner()
  private var closedAt = 0L
  var generation by mutableIntStateOf(0)
    private set

  val store: ViewModelStoreOwner get() = owner

  /** The panel opens with [request] at [now]: a quote, or a gap longer than [keepMinutes], starts a new conversation. */
  fun opening(request: TalkRequest, keepMinutes: Int, now: Long = System.currentTimeMillis()) {
    if (startsNew(request.quote, closedAt, now, keepMinutes) || request.app != null || !request.say.isNullOrBlank()) fresh()
  }

  fun closed(now: Long = System.currentTimeMillis()) { closedAt = now }

  /** The next opening starts a new conversation; the one there is ends here (its run goes on, on the server). */
  fun fresh() {
    owner.viewModelStore.clear()
    owner = Owner()
    closedAt = 0L
    generation++
  }
}

/** Whether opening the chat over the screen starts a new conversation: with a quote, the first time, or after [keepMinutes] closed. */
fun startsNew(quote: String?, closedAt: Long, now: Long, keepMinutes: Int): Boolean =
  !quote.isNullOrBlank() || closedAt == 0L || now - closedAt > keepMinutes * 60_000L

/**
 * Talking to Medra from anywhere stays on the screen (docs/DECISIONS.md): holding Home, or sliding up from it, opens a
 * chat over whatever is open, as the chats inside apps do: a compact panel with the field and the microphone, where the
 * answer streams in and is drawn with the same pieces as in a conversation ([ChatPanel]). Its expand button opens the same
 * conversation full screen ([onExpand], with its id, or null before anything was said). A tap above it, or Back, puts it
 * away; what was said stays for the next time.
 */
@Composable
fun TalkOverlay(request: TalkRequest?, chats: TalkChat, settings: BarSettings, onExpand: (conversation: String?) -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier) {
  val motion = LocalMotion.current
  val context = LocalContext.current
  // Registered when it shows, so it is the newest and comes before the screens' own back.
  if (request != null) BackHandler { onClose() }
  // Decided before the panel draws, so a new conversation never shows the old one for a frame.
  remember(request?.nonce) { if (request != null) chats.opening(request, settings.talkKeepMinutes) else chats.closed(); 0 }
  // The last request stays while the panel folds away.
  var shown by remember { mutableStateOf(request) }
  if (request != null) shown = request
  Box(modifier.fillMaxSize()) {
    if (request != null) Box(Modifier.fillMaxSize().testTag("talk-scrim").clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClose))
    AnimatedVisibility(
      request != null,
      Modifier.align(Alignment.BottomCenter),
      enter = slideInVertically(tween(if (motion.reduced) 0 else motion.openMillis, easing = MedraEase)) { it } + fadeIn(tween(if (motion.reduced) 0 else motion.closeMillis)),
      exit = slideOutVertically(tween(if (motion.reduced) 0 else motion.closeMillis, easing = MedraEase)) { it } + fadeOut(tween(if (motion.reduced) 0 else motion.closeMillis)),
    ) {
      val now = shown ?: return@AnimatedVisibility
      key(chats.generation) {
        val chat: ChatViewModel = viewModel(viewModelStoreOwner = chats.store, key = "talk-${chats.generation}") { ChatViewModel(context.applicationContext, opening = now.say?.takeIf { it.isNotBlank() }, app = now.app, appName = now.appName) }
        val face by chat.agent.collectAsStateWithLifecycle()
        // While the panel shows, a question the conversation asks needs no notification: the person is looking at it.
        DisposableEffect(chat, request != null) {
          chat.onScreen(request != null)
          onDispose { chat.onScreen(false) }
        }
        ChatPanel(
          chat,
          title = face.name,
          onClose = onClose,
          modifier = Modifier.imePadding().testTag("talk-sheet"),
          maxHeight = LocalConfiguration.current.screenHeightDp.dp * settings.talkHeightShare,
          onNew = { chats.fresh() },
          onExpand = { val id = chat.conversation; chats.fresh(); onExpand(id) },
          quote = now.quote,
          quoteFormat = stringResource(R.string.ask_with_quote),
          writeAtStart = true,
        )
      }
    }
  }
}

/** The message a conversation opens with, the quoted selection first when there is one, as [format] lays them out. */
fun talkMessage(said: String, quote: String?, format: String): String = if (quote.isNullOrBlank()) said else format.format(quote.trim(), said.trim())
