package dev.medra.app

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
import dev.medra.app.ui.home.isOpen
import dev.medra.app.ui.home.splitDock
import dev.medra.app.ui.motion.DockHandle
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.LocalSharedTransitionScope
import dev.medra.app.ui.motion.LocalSharedVisibilityScope
import dev.medra.app.ui.motion.LocalTravelMotion
import dev.medra.app.ui.motion.fractionOf
import dev.medra.app.ui.motion.rememberDockFold
import dev.medra.app.ui.motion.tweenOrSnap
import kotlin.math.roundToInt

/** Marks the entries that hand the shared bar to each other, so only the home and a conversation travel together. */
private const val TravelMetadata = "medra.travel"

private fun Scene<NavKey>.travels() = entries.lastOrNull()?.metadata?.containsKey(TravelMetadata) == true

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
  val travel = LocalTravelMotion.current

  // A scenario and step, or an OpenUI sample, can be opened from outside, for checking a screen quickly:
  // adb shell am start -n dev.medra.app/.MainActivity --es scenario rain --ei step 1
  // adb shell am start -n dev.medra.app/.MainActivity --es openui morning
  LaunchedEffect(open) { if (open != null) backStack.add(open) }

  val homeModel: HomeViewModel = viewModel { HomeViewModel(PackageManagerApps(context.applicationContext)) }
  val state by homeModel.uiState.collectAsStateWithLifecycle()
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

  Box(Modifier.fillMaxSize()) {
    // The dock sits under the screens. Its height, bottom inset included, is taken out of theirs and out of their inset padding.
    Column(
      Modifier.align(Alignment.BottomCenter).fillMaxWidth().layout { measurable, constraints ->
        val placeable = measurable.measure(constraints)
        val h = (placeable.height * fold.value).roundToInt()
        reserved = h
        layout(placeable.width, h) { placeable.place(0, 0) }
      },
    ) {
      Dock(dockApps, open = dockOpen, fold = fold)
      Box(Modifier.windowInsetsBottomHeight(WindowInsets.safeDrawing))
    }
    SharedTransitionLayout(
      Modifier.fillMaxSize().consumeWindowInsets(ReservedBottom { reserved }).layout { measurable, constraints ->
        val h = (constraints.maxHeight - reserved).coerceAtLeast(0)
        val placeable = measurable.measure(constraints.copy(minHeight = h, maxHeight = h))
        layout(placeable.width, placeable.height) { placeable.place(0, 0) }
      },
    ) {
      CompositionLocalProvider(LocalSharedTransitionScope provides this) {
        val forward: AnimatedContentTransitionScope<Scene<NavKey>>.() -> ContentTransform = {
          if (initialState.travels() && targetState.travels()) {
            // The home's content has wiped out by the time the conversation comes in; the bar travels the whole time.
            val wait = fractionOf(motion.openMillis, travel.arriveDelayFraction)
            fadeIn(motion.tweenOrSnap(motion.openMillis - wait, wait)) togetherWith ExitTransition.KeepUntilTransitionsFinished
          } else {
            fadeIn(motion.tweenOrSnap(motion.openMillis)) togetherWith fadeOut(motion.tweenOrSnap(fractionOf(motion.openMillis, travel.leaveFraction)))
          }
        }
        val back: AnimatedContentTransitionScope<Scene<NavKey>>.() -> ContentTransform = {
          if (initialState.travels() && targetState.travels()) {
            // The conversation's content goes first, then the bar settles and the home's content wipes back in.
            EnterTransition.None togetherWith fadeOut(motion.tweenOrSnap(fractionOf(motion.closeMillis, travel.chatLeaveFraction)))
          } else {
            fadeIn(motion.tweenOrSnap(motion.closeMillis)) togetherWith fadeOut(motion.tweenOrSnap(fractionOf(motion.closeMillis, travel.chatLeaveFraction)))
          }
        }
        NavDisplay(
          backStack = backStack,
          onBack = { backStack.removeLastOrNull() },
          entryDecorators = listOf(rememberSaveableStateHolderNavEntryDecorator(), sharedScopeDecorator),
          transitionSpec = forward,
          popTransitionSpec = back,
          predictivePopTransitionSpec = { back() },
          entryProvider =
            entryProvider {
              entry<Home>(metadata = mapOf(TravelMetadata to true)) {
                HomeScreen(apps = gridApps, columns = homeModel.settings.appColumns, onAsk = { backStack.add(Chat()) }, onConversations = { backStack.add(Conversations) }, onAgents = { backStack.add(Agents) }, onScenarios = { backStack.add(Scenarios) }, modifier = Modifier.safeDrawingPadding())
              }
              entry<Agents> { AgentsScreen(onTalk = { backStack.add(Chat(agent = it)) }, modifier = Modifier.safeDrawingPadding()) }
              entry<Scenarios> { ScenarioListScreen(onOpen = { backStack.add(Player(it)) }, modifier = Modifier.safeDrawingPadding()) }
              // The window already resizes for the keyboard, so only the system bars are left out here.
              entry<Conversations> { ConversationsScreen(onOpen = { backStack.add(Chat(it)) }, onNew = { backStack.add(Chat()) }, modifier = Modifier.systemBarsPadding()) }
              // One mechanism for the insets, as the Android edge-to-edge guide asks: safeDrawing already holds the keyboard, so nothing
              // else (imePadding) is added below it, or the composer would sit too high.
              entry<Chat>(metadata = mapOf(TravelMetadata to true)) { key -> ChatScreen(key.id, key.agent, onExit = { backStack.removeLastOrNull() }, modifier = Modifier.safeDrawingPadding()) }
              entry<Preview> { key -> OpenUiPreview(key.sample, onExit = { backStack.removeLastOrNull() }, modifier = Modifier.safeDrawingPadding()) }
              entry<Player> { key -> ScenarioPlayer(key.id, key.step, key.chrome, onExit = { backStack.removeLastOrNull() }, modifier = Modifier.safeDrawingPadding()) }
            },
        )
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
  }
}
