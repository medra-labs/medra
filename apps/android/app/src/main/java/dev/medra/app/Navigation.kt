package dev.medra.app

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.res.stringResource
import dev.medra.app.R
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import dev.medra.app.ui.home.DayCardSection
import dev.medra.app.ui.home.DayCardViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.NavEntryDecorator
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.scene.Scene
import androidx.navigation3.ui.LocalNavAnimatedContentScope
import androidx.navigation3.ui.NavDisplay
import dev.medra.app.data.PackageManagerApps
import dev.medra.app.settings.ToastPosition
import dev.medra.app.settings.ToastSettings
import dev.medra.app.ui.agents.AgentsScreen
import dev.medra.app.ui.chat.ChatScreen
import dev.medra.app.ui.chat.ConversationsScreen
import dev.medra.app.ui.demo.OpenUiPreview
import dev.medra.app.ui.demo.ScenarioListScreen
import dev.medra.app.ui.demo.ScenarioPlayer
import dev.medra.app.ui.home.Dock
import dev.medra.app.ui.home.DockMode
import dev.medra.app.ui.home.HomeScreen
import dev.medra.app.ui.home.HomeUiState
import dev.medra.app.ui.home.HomeViewModel
import dev.medra.app.ui.home.Place
import dev.medra.app.ui.home.dockModeFor
import dev.medra.app.ui.home.hasHandle
import dev.medra.app.ui.home.screensHeight
import dev.medra.app.ui.home.isOpen
import dev.medra.app.ui.home.splitDock
import dev.medra.app.ui.motion.DockHandle
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.LocalSharedTransitionScope
import dev.medra.app.ui.motion.LocalSharedVisibilityScope
import dev.medra.app.ui.motion.AskBarOrigin
import dev.medra.app.ui.motion.EaseOutCss
import dev.medra.app.ui.motion.LocalAskBarOrigin
import dev.medra.app.ui.motion.LocalContainerMotion
import dev.medra.app.ui.motion.LocalToasts
import dev.medra.app.ui.motion.ToastHost
import dev.medra.app.ui.motion.Toaster
import dev.medra.app.ui.motion.rememberDockFold
import dev.medra.app.ui.motion.tweenOrSnap
import kotlin.math.roundToInt

/** Marks the entries that hand the ask bar to each other, so only the home and a conversation travel together. */
private const val TravelMetadata = "medra.travel"
private const val TravelHome = "home"
private const val TravelChat = "chat"

private fun Scene<NavKey>.travel(): Any? = entries.lastOrNull()?.metadata?.get(TravelMetadata)

/** Whether the change is the home and a conversation, in either direction: the conversation grows out of the bar or folds back into it. */
private fun travels(from: Scene<NavKey>, to: Scene<NavKey>) = setOf(from.travel(), to.travel()) == setOf(TravelHome, TravelChat)

/** The space the dock takes at the bottom, as insets, so the screens above it leave it out of their own padding. */
private class ReservedBottom(private val px: () -> Int) : WindowInsets {
  override fun getBottom(density: Density) = px()
  override fun getLeft(density: Density, layoutDirection: LayoutDirection) = 0
  override fun getRight(density: Density, layoutDirection: LayoutDirection) = 0
  override fun getTop(density: Density) = 0
}

/** Gives every screen the scope of its own transition, which the shared bar and the content wipes need. */
private val sharedScopeDecorator =
  NavEntryDecorator<NavKey>(decorate = { entry ->
    CompositionLocalProvider(LocalSharedVisibilityScope provides LocalNavAnimatedContentScope.current) { entry.Content() }
  })

/** Takes the top entry off, never the last one: a second back in the same frame must not empty the stack (NavDisplay throws on that). */
internal fun <T> MutableList<T>.pop(): Boolean {
  if (size <= 1) return false
  removeAt(lastIndex)
  return true
}

private fun NavKey?.place() =
  when (this) {
    is Home -> Place.Home
    is Chat -> Place.Conversation
    else -> Place.Elsewhere
  }

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun MainNavigation(open: NavKey? = null) {
  val backStack = rememberNavBackStack(Home)
  val context = LocalContext.current
  val motion = LocalMotion.current
  val look = LocalContainerMotion.current
  val askOrigin = remember { AskBarOrigin() }
  val toastSettings = remember { ToastSettings() }
  val toasts = remember { ToastHost(toastSettings) }

  // A scenario and step, or an OpenUI sample, can be opened from outside, for checking a screen quickly:
  // adb shell am start -n dev.medra.app/.MainActivity --es scenario rain --ei step 1
  // adb shell am start -n dev.medra.app/.MainActivity --es openui morning
  LaunchedEffect(open) { if (open != null) backStack.add(open) }

  val homeModel: HomeViewModel = viewModel { HomeViewModel(PackageManagerApps(context.applicationContext)) }
  val state by homeModel.uiState.collectAsStateWithLifecycle()
  // The day card loads on its own, apart from the apps and the dock: nothing on the home waits for it.
  val dayCardSettings = homeModel.settings.dayCard
  val dayCardModel: DayCardViewModel = viewModel { DayCardViewModel.create(context.applicationContext, dayCardSettings) }
  val dayCard by dayCardModel.state.collectAsStateWithLifecycle()
  // Saying something from the day card opens the conversation with it already said.
  LaunchedEffect(dayCardModel) {
    dayCardModel.asks.collect { ask -> if (backStack.lastOrNull() is Home) { askOrigin.armed = true; backStack.add(Chat(say = ask.message, about = ask.about)) } }
  }
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  LaunchedEffect(dayCardModel) { lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { dayCardModel.onShown() } }
  val (dockApps, gridApps) = splitDock((state as? HomeUiState.Ready)?.apps.orEmpty(), homeModel.settings.dockSize)

  // The dock folds away in a conversation; the handle brings it back until the person moves on.
  val mode = if (dockApps.isEmpty()) DockMode.Gone else dockModeFor(backStack.lastOrNull().place(), homeModel.settings.hideDockInConversation)
  var peeking by remember { mutableStateOf(false) }
  LaunchedEffect(backStack.size, mode) { peeking = false }
  val dockOpen = mode.isOpen(peeking)
  val fold = rememberDockFold(dockOpen)

  val density = LocalDensity.current
  val insetBottom = WindowInsets.safeDrawing.getBottom(density)
  var reserved by remember { mutableIntStateOf(0) }

  CompositionLocalProvider(LocalAskBarOrigin provides askOrigin, LocalToasts provides toasts) {
  Box(Modifier.fillMaxSize()) {
    // The dock and the screens above it are laid out together, in one measure pass: the screens get what the dock leaves, so a
    // dock that is still folding out never leaves them a stale height (a row of the grid under the dock, drawn over its apps).
    Layout(
      modifier = Modifier.fillMaxSize(),
      content = {
        // The dock sits under the screens. Its height, bottom inset included, is taken out of theirs and out of their inset padding.
        Column(
          Modifier.fillMaxWidth().layout { measurable, constraints ->
            val placeable = measurable.measure(constraints)
            layout(placeable.width, (placeable.height * fold.value).roundToInt()) { placeable.place(0, 0) }
          },
        ) {
          Dock(dockApps, open = dockOpen, fold = fold)
          Box(Modifier.windowInsetsBottomHeight(WindowInsets.safeDrawing))
        }
        SharedTransitionLayout(Modifier.fillMaxSize().consumeWindowInsets(ReservedBottom { reserved })) {
      CompositionLocalProvider(LocalSharedTransitionScope provides this) {
        // The conversation grows out of the home's bar (ChatMorph) and folds back into it: the screens themselves do not fade,
        // their own content and the box do the moving. Every other change is a page change (PageTransition): the old
        // page fades out, the new one fades in, and only the content changes.
        val page: ContentTransform =
          fadeIn(motion.tweenOrSnap(look.pageInMillis, look.pageOutMillis, EaseOutCss)) togetherWith fadeOut(motion.tweenOrSnap(look.pageOutMillis, 0, LinearEasing))
        val forward: AnimatedContentTransitionScope<Scene<NavKey>>.() -> ContentTransform = {
          if (travels(initialState, targetState)) EnterTransition.None togetherWith ExitTransition.KeepUntilTransitionsFinished else page
        }
        val back: AnimatedContentTransitionScope<Scene<NavKey>>.() -> ContentTransform = {
          // The conversation stays above the home while it folds back into the bar.
          if (travels(initialState, targetState)) (EnterTransition.None togetherWith ExitTransition.KeepUntilTransitionsFinished).apply { targetContentZIndex = -1f } else page
        }
        NavDisplay(
          backStack = backStack,
          onBack = { backStack.pop() },
          entryDecorators = listOf(rememberSaveableStateHolderNavEntryDecorator(), sharedScopeDecorator),
          transitionSpec = forward,
          popTransitionSpec = back,
          predictivePopTransitionSpec = { back() },
          entryProvider =
            entryProvider {
              entry<Home>(metadata = mapOf(TravelMetadata to TravelHome)) {
                HomeScreen(apps = gridApps, columns = homeModel.settings.appColumns, onAsk = { askOrigin.armed = true; backStack.add(Chat()) }, onConversations = { backStack.add(Conversations) }, onAgents = { backStack.add(Agents) }, onScenarios = { backStack.add(Scenarios) }, modifier = Modifier.safeDrawingPadding(), dayCardPlace = dayCardSettings.place, dayCard = { each ->
                  val ask = stringResource(R.string.day_card_ask_message)
                  DayCardSection(dayCard, dayCardSettings, onRefresh = dayCardModel::refresh, onAsk = { dayCardModel.say(ask) }, onSay = { dayCardModel.say(it) }, onPress = dayCardModel::press, onArrived = dayCardModel::arrived, modifier = each)
                })
              }
              entry<Agents> { AgentsScreen(onTalk = { backStack.add(Chat(agent = it)) }, modifier = Modifier.safeDrawingPadding()) }
              entry<Scenarios> { ScenarioListScreen(onOpen = { backStack.add(Player(it)) }, modifier = Modifier.safeDrawingPadding()) }
              // The window already resizes for the keyboard, so only the system bars are left out here.
              entry<Conversations> { ConversationsScreen(onOpen = { backStack.add(Chat(it)) }, onNew = { backStack.add(Chat()) }, modifier = Modifier.systemBarsPadding()) }
              // One mechanism for the insets, as the Android edge-to-edge guide asks: safeDrawing already holds the keyboard, so nothing
              // else (imePadding) is added below it, or the composer would sit too high.
              entry<Chat>(metadata = mapOf(TravelMetadata to TravelChat)) { key ->
                ChatScreen(key.id, key.agent, opening = key.say, about = key.about, onExit = { backStack.pop() }, modifier = Modifier.safeDrawingPadding(), onNew = { backStack.add(Chat()) }, onConversations = { backStack.add(Conversations) })
              }
              entry<Preview> { key -> OpenUiPreview(key.sample, onExit = { backStack.pop() }, modifier = Modifier.safeDrawingPadding()) }
              entry<Player> { key -> ScenarioPlayer(key.id, key.step, key.chrome, onExit = { backStack.pop() }, modifier = Modifier.safeDrawingPadding()) }
            },
        )
      }
    }
      },
    ) { measurables, constraints ->
      val loose = constraints.copy(minWidth = 0, minHeight = 0)
      val dockPlaceable = measurables[0].measure(loose)
      reserved = dockPlaceable.height
      val h = screensHeight(constraints.maxHeight, dockPlaceable.height)
      val screens = measurables[1].measure(constraints.copy(minHeight = h, maxHeight = h))
      layout(constraints.maxWidth, constraints.maxHeight) {
        screens.place(0, 0)
        dockPlaceable.place(0, constraints.maxHeight - dockPlaceable.height)
      }
    }
    // The handle sits in the strip under the screens, where the system bar is, so it costs the conversation no room.
    val handleBottom = with(density) { (insetBottom.toDp() - 18.dp).coerceAtLeast(0.dp) }
    DockHandle(
      open = dockOpen,
      visible = mode.hasHandle(),
      onClick = { peeking = !peeking },
      modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = handleBottom),
    )
    // Messages that arrive and go sit over everything, at the edge the settings choose.
    Toaster(toasts, toastSettings, Modifier.align(if (toastSettings.position == ToastPosition.Top) Alignment.TopCenter else Alignment.BottomCenter))
  }
  }
}
