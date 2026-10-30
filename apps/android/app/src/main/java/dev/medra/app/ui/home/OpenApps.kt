package dev.medra.app.ui.home

import android.app.ActivityManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.medra.app.R
import dev.medra.app.data.Agent
import dev.medra.app.data.AppEntry
import dev.medra.app.data.Conversation
import dev.medra.app.data.shownTitle
import dev.medra.app.learning.Readers
import dev.medra.app.settings.OpenAppsSettings
import dev.medra.app.ui.agents.AgentAvatar
import dev.medra.app.ui.agents.AgentStatus
import dev.medra.app.ui.agents.agentStatus
import dev.medra.app.ui.apps.AppActivity
import dev.medra.app.ui.apps.AppLaunch
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.MedraEase
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.render.lucide
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * One card of Open apps (docs/DECISIONS.md, "The bottom of the home is a dock and three buttons"): one of the phone's recent
 * apps, or something open inside Medra, its apps, a conversation or an agent at work, as a card of its own. [key] tells the
 * cards apart; [dismissKey] is what a dismissal remembers.
 */
sealed interface OpenCard {
  val key: String
  val dismissKey: String get() = key

  /** One of the phone's apps, last in front at [usedAt]. */
  data class Phone(val app: AppEntry, val usedAt: Long = 0L) : OpenCard { override val key = "phone:${app.packageName}" }

  /** A Medra app whose own task is open; [entry] is how the home draws it, null while its name is not known. */
  data class MedraApp(val id: String, val entry: AppEntry?) : OpenCard { override val key = "app:$id" }

  data class Chat(val conversation: Conversation) : OpenCard { override val key = "chat:${conversation.id}" }

  /** An agent working or waiting for the person, opening its latest [conversation] when there is one. Dismissed in one state, it comes back in another. */
  data class AgentAtWork(val agent: Agent, val conversation: String?) : OpenCard {
    override val key = "agent:${agent.id}"
    override val dismissKey get() = "agent:${agent.id}:${agentStatus(agent).name}"
  }
}

/**
 * The conversation an agent at work is in, the one its card opens and pictures: where the server says it waits or works
 * ([Agent.at]); from a server that does not say, its newest conversation on the phone.
 */
internal fun agentConversation(agent: Agent, conversations: List<Conversation>): String? =
  agent.at ?: conversations.filter { it.agentId == agent.id }.maxByOrNull { it.updated }?.id

/** A time the server or the phone kept, in milliseconds whether it came in seconds or milliseconds. */
internal fun millisOf(time: Long): Long = if (time in 1 until 100_000_000_000L) time * 1000 else time

/**
 * The cards, in one order for every kind: Medra's agents at work first (they are what is happening now), then its
 * conversations (those opened in this session, latest first, then the latest changed within `recentMinutes`), its open apps,
 * and the phone's recent apps, latest first. What the person took away ([dismissed], see [OpenState.dismiss]) stays away:
 * a phone app until it is used after its mark, a conversation until it is opened again, a Medra app while its task lingers,
 * an agent while it stays in the state it was in. Each kind keeps to its cap.
 */
fun openCards(
  phone: List<Pair<AppEntry, Long>>,
  medraApps: List<String>,
  drawer: List<AppEntry>,
  conversations: List<Conversation>,
  agents: List<Agent>?,
  opened: List<String>,
  dismissed: Map<String, Long>,
  now: Long,
  settings: OpenAppsSettings,
): List<OpenCard> {
  val medra = if (!settings.showMedra) emptyList() else buildList {
    val byId = conversations.associateBy { it.id }
    agents.orEmpty().filter { agentStatus(it) == AgentStatus.Working || agentStatus(it) == AgentStatus.Waiting }.forEach { agent ->
      add(OpenCard.AgentAtWork(agent, agentConversation(agent, conversations)))
    }
    val recent = conversations.filter { now - millisOf(it.updated) <= settings.recentMinutes * 60_000L }.sortedByDescending { it.updated }
    (opened.mapNotNull { byId[it] } + recent).distinctBy { it.id }
      .filterNot { "chat:${it.id}" in dismissed }
      .take(settings.maxConversations).forEach { add(OpenCard.Chat(it)) }
    medraApps.distinct().forEach { id -> add(OpenCard.MedraApp(id, drawer.firstOrNull { it.mini?.app == id })) }
  }.filterNot { it.dismissKey in dismissed }
  val apps = phone.sortedByDescending { it.second }.distinctBy { it.first.packageName }
    .filterNot { (app, at) -> dismissed["phone:${app.packageName}"]?.let { it >= at } == true }
    .take(settings.maxPhoneApps).map { OpenCard.Phone(it.first, it.second) }
  return medra + apps
}

/** What the phone can say about its own open things: its recent apps (with usage access) and the Medra apps whose tasks are open. */
object OpenThings {
  /** The installed apps used in the last `lookBackHours`, each with when it was last in front, leaving out Medra and the launchers. */
  fun recentApps(context: Context, installed: List<AppEntry>, settings: OpenAppsSettings, now: Long = System.currentTimeMillis()): List<Pair<AppEntry, Long>> {
    val from = now - settings.lookBackHours * 3_600_000L
    val skip = Readers.homes(context) + context.packageName
    val byPackage = installed.associateBy { it.packageName }
    return Readers.appMoves(context, from, now).filter { it.resumed && it.app !in skip }
      .groupBy { it.app }.mapNotNull { (pkg, moves) -> byPackage[pkg]?.let { it to moves.maxOf { m -> m.at } } }
  }

  /** The ids of the Medra apps whose own task is open now. */
  fun openMedraApps(context: Context): List<String> {
    val manager = context.getSystemService(ActivityManager::class.java) ?: return emptyList()
    return runCatching {
      manager.appTasks.mapNotNull { task ->
        val base = runCatching { task.taskInfo }.getOrNull()?.baseIntent ?: return@mapNotNull null
        if (base.component?.className == AppActivity::class.java.name) AppLaunch.idOf(base) else null
      }
    }.getOrDefault(emptyList())
  }
}

/** What a tap and a swipe on a card do, given by the place that knows how to open each kind. */
class OpenAppsActions(
  val onOpen: (OpenCard) -> Unit,
  val onDismiss: (OpenCard) -> Unit,
  /** Close all: every card goes, as [onDismiss] takes one, and the view closes back to the home. */
  val onDismissAll: (List<OpenCard>) -> Unit,
  val onClose: () -> Unit,
  /** Asks for usage access, when it is not given and the phone's apps cannot be read; null when it is given. */
  val onAllowRecent: (() -> Unit)? = null,
)

/**
 * Open apps: the cards of what is open, swiped sideways as on a Samsung S21, over the screen in the surface's tone. A tap
 * goes straight back to it; a card pushed up follows the finger and, past `dismissDp` or flung faster than
 * `dismissVelocityDp`, flies off while the others close the gap (short of that it goes back). "Close all" under them sends
 * every card off in turn, takes them all away and goes home. With nothing left it says so. A tap beside the cards, Back or
 * Home closes it. Medra's bar stays under it.
 */
@Composable
fun OpenAppsView(visible: Boolean, cards: List<OpenCard>, settings: OpenAppsSettings, actions: OpenAppsActions, look: HomeLook, modifier: Modifier = Modifier, pictures: Map<String, androidx.compose.ui.graphics.ImageBitmap> = emptyMap()) {
  val motion = LocalMotion.current
  // Registered when it shows, so it is the newest and comes before the screens' own back.
  if (visible) BackHandler { actions.onClose() }
  AnimatedVisibility(
    visible,
    modifier,
    enter = fadeIn(tween(if (motion.reduced) 0 else motion.openMillis, easing = MedraEase)),
    exit = fadeOut(tween(if (motion.reduced) 0 else motion.closeMillis, easing = MedraEase)),
  ) {
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(
      Modifier.fillMaxSize().testTag("open-apps")
        .background(colors.background.copy(alpha = settings.veil))
        .clickable(remember { MutableInteractionSource() }, indication = null, onClick = actions.onClose),
      contentAlignment = Alignment.Center,
    ) {
      val side = ((maxWidth - settings.cardWidthDp.dp) / 2).coerceAtLeast(0.dp)
      val scope = rememberCoroutineScope()
      // Remembered inside what shows, so each opening starts afresh and a close-all cut short never leaves cards half gone.
      var clearing by remember { mutableStateOf(false) }
      val state = rememberLazyListState()
      Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        if (cards.isEmpty()) {
          Column(Modifier.testTag("open-apps-empty"), horizontalAlignment = Alignment.CenterHorizontally) {
            lucide("layers")?.let { Icon(it, null, Modifier.size(28.dp), tint = colors.onSurfaceVariant) }
            Spacer(Modifier.height(10.dp))
            Text(stringResource(R.string.open_apps_none), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
          }
        } else {
          LazyRow(
            state = state,
            flingBehavior = rememberSnapFlingBehavior(state, SnapPosition.Center),
            contentPadding = PaddingValues(horizontal = side),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            userScrollEnabled = !clearing,
            modifier = Modifier.fillMaxWidth(),
          ) {
            items(cards, key = { it.key }) { card ->
              // Close all sends the cards in view off one after the other, from the first one seen.
              val order = (cards.indexOf(card) - state.firstVisibleItemIndex).coerceAtLeast(0)
              CardView(
                card, settings, look,
                picture = if (settings.previews) pictureKey(card)?.let(pictures::get) else null,
                clearing = clearing, delayMillis = order * settings.clearStaggerMillis,
                onOpen = { actions.onOpen(card) }, onGone = { actions.onDismiss(card) },
                modifier = Modifier.animateItem(),
              )
            }
          }
        }
        actions.onAllowRecent?.let { allow ->
          Spacer(Modifier.height(16.dp))
          Text(
            stringResource(R.string.open_apps_allow_recent),
            Modifier.clip(RoundedCornerShape(16.dp)).pressTone(RoundedCornerShape(16.dp), onClick = allow).padding(horizontal = 14.dp, vertical = 10.dp),
            style = MaterialTheme.typography.labelLarge,
            color = colors.onSurfaceVariant,
            textAlign = TextAlign.Center,
          )
        }
        if (cards.isNotEmpty()) {
          Spacer(Modifier.height(22.dp))
          // "Close all", an icon and its words as on the S21: every card in view flies off in turn, then all of them,
          // seen or not, are taken away at once and the view goes home.
          val shape = RoundedCornerShape(24.dp)
          Row(
            Modifier.height(48.dp).clip(shape).background(colors.surfaceVariant)
              .pressTone(shape) {
                if (clearing) return@pressTone
                clearing = true
                val all = cards
                scope.launch {
                  val shown = state.layoutInfo.visibleItemsInfo.size
                  if (!motion.reduced) delay((settings.dismissMillis + shown * settings.clearStaggerMillis).toLong())
                  actions.onDismissAll(all)
                }
              }
              .testTag("open-apps-clear")
              .padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            lucide("x")?.let { Icon(it, null, Modifier.size(20.dp), tint = colors.onSurface) }
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.open_apps_clear), style = MaterialTheme.typography.labelLarge, color = colors.onSurface)
          }
        }
      }
    }
  }
}

@Composable
internal fun CardView(card: OpenCard, settings: OpenAppsSettings, look: HomeLook, picture: androidx.compose.ui.graphics.ImageBitmap?, clearing: Boolean, delayMillis: Int, onOpen: () -> Unit, onGone: () -> Unit, modifier: Modifier = Modifier) {
  val colors = MaterialTheme.colorScheme
  val density = LocalDensity.current
  val motion = LocalMotion.current
  // The card's lift follows the finger in plain state, so a late drag step can never cut the flight or the way back short.
  var lift by remember { mutableFloatStateOf(0f) }
  var leaving by remember { mutableStateOf(false) }
  // Far enough to leave the screen from where a card sits, so it is gone before the others close the gap.
  val travel = with(density) { (settings.cardHeightDp.dp + LocalConfiguration.current.screenHeightDp.dp).toPx() }
  val fly: suspend (Float) -> Unit = { from ->
    val millis = if (motion.reduced) 0 else (settings.dismissMillis * (1f + from / travel)).toInt().coerceAtLeast(1)
    animate(from, -travel, animationSpec = tween(millis, easing = MedraEase)) { value, _ -> lift = value }
  }
  // Close all: the card flies off in its turn; taking them away is the view's, once all are off.
  LaunchedEffect(clearing) { if (clearing && !leaving) { leaving = true; delay(delayMillis.toLong()); fly(lift) } }
  val title = cardTitle(card)
  Column(
    modifier.width(settings.cardWidthDp.dp)
      .graphicsLayer { translationY = lift; alpha = 1f - (-lift / travel * 1.6f).coerceIn(0f, 1f) }
      .draggable(
        rememberDraggableState { delta -> lift = (lift + delta).coerceAtMost(0f) },
        Orientation.Vertical,
        enabled = !leaving,
        onDragStopped = { velocity ->
          val leaves = cardLeaves(lift, velocity, with(density) { settings.dismissDp.dp.toPx() }, with(density) { settings.dismissVelocityDp.dp.toPx() })
          if (leaves) {
            leaving = true
            // Taken away even if the view closes mid-flight, so it never comes back.
            try { fly(lift) } finally { onGone() }
          } else animate(lift, 0f, animationSpec = tween(if (motion.reduced) 0 else motion.closeMillis, easing = MedraEase)) { value, _ -> lift = value }
        },
      )
      .testTag("open-card")
      .semantics(mergeDescendants = true) { contentDescription = title },
  ) {
    Row(Modifier.padding(start = 4.dp, end = 4.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
      CardIcon(card, 22.dp, look)
      Spacer(Modifier.width(8.dp))
      Text(title, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    val shape = RoundedCornerShape(22.dp)
    Box(
      Modifier.fillMaxWidth().height(settings.cardHeightDp.dp).clip(shape).background(colors.surfaceContainer)
        .border(BorderStroke(1.dp, colors.outlineVariant), shape).pressTone(shape) { if (!leaving) onOpen() },
      contentAlignment = Alignment.Center,
    ) {
      // The last screen, as a Samsung's recents show it, from its top; without one, the app's icon.
      if (picture != null) {
        androidx.compose.foundation.Image(picture, null, Modifier.fillMaxSize().testTag("open-card-picture"), contentScale = androidx.compose.ui.layout.ContentScale.Crop, alignment = Alignment.TopCenter)
        cardLine(card)?.let { line ->
          Text(line, Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(colors.surfaceContainer.copy(alpha = 0.92f)).padding(10.dp), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
      } else Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(16.dp)) {
        CardIcon(card, 56.dp, look)
        val line = cardLine(card)
        if (line != null) {
          Spacer(Modifier.height(14.dp))
          Text(line, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, textAlign = TextAlign.Center, maxLines = 4, overflow = TextOverflow.Ellipsis)
        }
      }
    }
  }
}

@Composable
private fun cardTitle(card: OpenCard): String = when (card) {
  is OpenCard.Phone -> card.app.label
  is OpenCard.MedraApp -> card.entry?.label ?: card.id
  is OpenCard.Chat -> card.conversation.shownTitle(6).ifBlank { stringResource(R.string.conversations) }
  is OpenCard.AgentAtWork -> card.agent.name
}

/** The one line a Medra card adds under its picture: what an agent is doing. */
@Composable
private fun cardLine(card: OpenCard): String? = when (card) {
  is OpenCard.AgentAtWork -> stringResource(if (agentStatus(card.agent) == AgentStatus.Waiting) R.string.agent_status_waiting else R.string.agent_status_working)
  else -> null
}

@Composable
private fun CardIcon(card: OpenCard, size: androidx.compose.ui.unit.Dp, look: HomeLook) {
  val colors = MaterialTheme.colorScheme
  when (card) {
    is OpenCard.Phone -> AppIconImage(card.app, size = size, style = look.iconStyle, tint = look.tint)
    is OpenCard.MedraApp -> card.entry?.let { AppIconImage(it, size = size, style = look.iconStyle, tint = look.tint) } ?: GlyphTile("layout-grid", size)
    is OpenCard.Chat -> GlyphTile(card.conversation.icon.ifBlank { "message-circle" }, size)
    is OpenCard.AgentAtWork -> AgentAvatar(card.agent, size)
  }
}

@Composable
private fun GlyphTile(icon: String, size: androidx.compose.ui.unit.Dp) {
  val colors = MaterialTheme.colorScheme
  Box(Modifier.size(size).clip(RoundedCornerShape(size * 0.32f)).background(colors.surfaceVariant), contentAlignment = Alignment.Center) {
    lucide(icon)?.let { Icon(it, null, Modifier.size(size * 0.5f), tint = colors.onSurface) }
  }
}
