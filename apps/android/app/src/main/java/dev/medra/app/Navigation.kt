package dev.medra.app

import dev.medra.app.ui.home.keyboardInsets
import dev.medra.app.ui.home.screenInsets
import dev.medra.app.ui.home.keyboardIsUp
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
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.ui.zIndex
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import dev.medra.app.ui.home.KeyboardRoom
import dev.medra.app.ui.home.screenReshapedByKeyboard
import dev.medra.app.ui.home.Layer
import dev.medra.app.ui.home.LocalOverHome
import dev.medra.app.ui.home.OverHome
import dev.medra.app.ui.home.barTakesRoom
import dev.medra.app.ui.home.bottomBehind
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.res.stringResource
import dev.medra.app.R
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import dev.medra.app.settings.BarButton
import dev.medra.app.ui.home.AppDrawer
import dev.medra.app.ui.home.DrawerActions
import dev.medra.app.ui.home.HomeActions
import dev.medra.app.ui.home.HomeLayout
import dev.medra.app.ui.home.HomeModel
import dev.medra.app.ui.home.JsonHomeStore
import dev.medra.app.ui.home.MedraBar
import dev.medra.app.ui.home.HoldHintStore
import dev.medra.app.ui.home.OpenAppsActions
import dev.medra.app.ui.home.OpenAppsView
import dev.medra.app.ui.home.OpenCard
import dev.medra.app.ui.home.OpenThings
import dev.medra.app.ui.home.TalkRequest
import dev.medra.app.ui.home.TalkOverlay
import dev.medra.app.ui.home.TalkChat
import dev.medra.app.ui.home.homeButtonState
import dev.medra.app.ui.home.openCards
import dev.medra.app.ui.home.dismiss
import dev.medra.app.ui.home.following
import dev.medra.app.ui.home.openedChats
import dev.medra.app.ui.selection.GlanceHost
import dev.medra.app.ui.selection.GlanceRequest
import dev.medra.app.ui.selection.LocalSelectionActions
import dev.medra.app.ui.selection.SelectionActions
import dev.medra.app.settings.SelectionSettings
import dev.medra.app.ui.home.open
import dev.medra.app.ui.home.showInfo
import dev.medra.app.ui.home.DrawerSheet
import dev.medra.app.ui.home.UninstallOutcome
import dev.medra.app.ui.home.isInstalled
import dev.medra.app.ui.home.rememberDrawerSheet
import dev.medra.app.ui.home.uninstallIntent
import dev.medra.app.ui.home.uninstallOutcome
import dev.medra.app.ui.motion.AnchoredMenuLayer
import dev.medra.app.ui.motion.HeldMenu
import dev.medra.app.ui.motion.HeldMenus
import dev.medra.app.ui.motion.LocalHeldMenus
import dev.medra.app.ui.motion.MenuItem
import dev.medra.app.data.Connection
import dev.medra.app.data.AwayClient
import dev.medra.app.ui.home.AwayTarget
import dev.medra.app.ui.home.awayTarget
import dev.medra.app.ui.home.routinesKey
import dev.medra.app.ui.home.changeAnswer
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.LifecycleEventObserver
import dev.medra.app.data.Reach
import dev.medra.app.ui.connection.ConnectionLine
import dev.medra.app.ui.connection.connectionRoom
import dev.medra.app.ui.connection.UpdateNotice
import dev.medra.app.ui.connection.PairScreen
import dev.medra.app.ui.connection.WhatsNewScreen
import dev.medra.app.data.Updater
import dev.medra.app.data.AppEntry
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.geometry.Rect
import dev.medra.app.ui.motion.OpenOrigins
import dev.medra.app.ui.motion.ProvideOrigins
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
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavEntryDecorator
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.scene.Scene
import androidx.navigation3.ui.LocalNavAnimatedContentScope
import androidx.navigation3.ui.NavDisplay
import dev.medra.app.data.MedraApp
import dev.medra.app.data.MedraAppsClient
import dev.medra.app.settings.WidgetSettings
import dev.medra.app.ui.home.HoldAction
import dev.medra.app.ui.home.HoldFacts
import dev.medra.app.ui.home.HoldKind
import dev.medra.app.ui.home.HoldPlace
import dev.medra.app.ui.home.holdOf
import dev.medra.app.ui.home.heldMenuOf
import dev.medra.app.ui.home.HomeDrags
import dev.medra.app.ui.home.DragFrom
import dev.medra.app.ui.home.followHomeDrags
import dev.medra.app.ui.home.AppShortcuts
import dev.medra.app.ui.home.otherWidgetGroups
import dev.medra.app.ui.home.PageActions
import dev.medra.app.ui.home.DropActions
import dev.medra.app.ui.home.ChoosingActions
import dev.medra.app.ui.home.dockItems
import dev.medra.app.ui.home.widgetSettingsOf
import dev.medra.app.ui.home.WidgetOffer
import dev.medra.app.data.AgentsClient
import dev.medra.app.data.ConversationStore
import dev.medra.app.data.AssistantClient
import dev.medra.app.ui.home.BlockActions
import dev.medra.app.ui.home.HomeItem
import dev.medra.app.ui.home.HomeWallpaper
import dev.medra.app.ui.settings.AdvancedScreen
import dev.medra.app.ui.settings.SettingsPlace
import dev.medra.app.ui.settings.SettingsScreen
import dev.medra.app.ui.models.ModelsScreen
import dev.medra.app.ui.profile.ProfileScreen
import dev.medra.app.ui.home.Wallpaper
import dev.medra.app.ui.home.keepWallpaper
import dev.medra.app.ui.home.photoGlass
import dev.medra.app.widgets.AskWidgetReceiver
import androidx.activity.result.PickVisualMediaRequest
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import dev.medra.app.widgets.LaunchRequest
import dev.medra.app.widgets.MedraAppWidgetReceiver
import dev.medra.app.widgets.MedraWidgetHost
import dev.medra.app.widgets.MedraWidgets
import dev.medra.app.widgets.WidgetAsk
import dev.medra.app.widgets.WidgetLaunch
import dev.medra.app.widgets.WidgetPin
import dev.medra.app.widgets.rememberWidgetPlacer
import dev.medra.app.widgets.spanFor
import dev.medra.app.data.PackageManagerApps
import dev.medra.app.ui.apps.AppChanges
import dev.medra.app.ui.apps.AppLaunch
import dev.medra.app.ui.apps.AppAction
import dev.medra.app.ui.apps.appActionOpensPage
import dev.medra.app.ui.apps.appFactsOf
import dev.medra.app.ui.home.appActionOf
import dev.medra.app.ui.actions.Removals
import dev.medra.app.ui.actions.removalPlan
import dev.medra.app.settings.RemovalKind
import androidx.compose.ui.graphics.toArgb
import dev.medra.app.ui.apps.AppLocal
import dev.medra.app.ui.home.HideSystemNavigationBar
import dev.medra.app.ui.home.miniApps
import dev.medra.app.settings.AppsSettings
import dev.medra.app.ui.apps.LocalOpenApp
import dev.medra.app.ui.apps.appOriginKey
import dev.medra.app.settings.ToastPosition
import dev.medra.app.settings.ToastSettings
import dev.medra.app.ui.agents.AgentsScreen
import dev.medra.app.ui.agents.RoutinesScreen
import dev.medra.app.ui.agents.WakeLogScreen
import dev.medra.app.ui.memory.LocalOpenNote
import dev.medra.app.ui.memory.MemoryNoteScreen
import dev.medra.app.ui.memory.MemoryScreen
import dev.medra.app.ui.skills.SkillPageScreen
import dev.medra.app.ui.skills.SkillsScreen
import dev.medra.app.data.RoutinesClient
import dev.medra.app.ui.chat.ChatScreen
import dev.medra.app.ui.pages.PageAsks
import dev.medra.app.ui.pages.PageScreen
import dev.medra.app.ui.chat.ConversationsScreen
import dev.medra.app.ui.demo.OpenUiPreview
import dev.medra.app.ui.demo.ScenarioListScreen
import dev.medra.app.ui.demo.ScenarioPlayer
import dev.medra.app.ui.home.Dock
import dev.medra.app.ui.home.DockMode
import dev.medra.app.ui.home.HomeScreen
import dev.medra.app.ui.home.HomeUiState
import dev.medra.app.ui.home.homeShows
import dev.medra.app.ui.home.HomeViewModel
import dev.medra.app.ui.home.Place
import dev.medra.app.ui.home.dockModeFor
import dev.medra.app.ui.home.hasHandle
import dev.medra.app.ui.home.HomePress
import dev.medra.app.ui.home.homePressGoesFirst
import dev.medra.app.ui.home.screensHeight
import dev.medra.app.ui.home.homeRoom
import dev.medra.app.ui.home.keepHeight
import dev.medra.app.ui.home.isOpen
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

/**
 * The widgets of the person's apps that are still the system's snapshot in the widget picker: an app's template widget,
 * which no agent wrote for it. Every widget that was written ([widgets], `written`) is offered as one of Medra's own and
 * drawn live (medraWidgetGroups), so it is not offered twice.
 */
private fun widgetOffers(context: android.content.Context, settings: WidgetSettings, minis: List<MedraApp>, widgets: dev.medra.app.data.WidgetsList?, place: (WidgetAsk) -> Unit): List<WidgetOffer> =
  minis.filter { app -> widgets?.of("${app.id}/main")?.written != true }.map { app ->
    WidgetOffer("app:" + app.id, context.getString(R.string.add_widget_of, app.name), app.icon, settings.appSpan.columns, settings.appSpan.rows) { place(WidgetAsk(MedraWidgets.app(context), settings.appSpan, app.id)) }
  }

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
fun MainNavigation(open: NavKey? = null, launch: LaunchRequest? = null, homePressed: HomePress? = null, question: Pair<String, Long>? = null) {
  val backStack = rememberNavBackStack(Home)
  val context = LocalContext.current
  val motion = LocalMotion.current
  val look = LocalContainerMotion.current
  val askOrigin = remember { AskBarOrigin() }
  val toastSettings = remember { ToastSettings() }
  val toasts = remember { ToastHost(toastSettings) }
  // Something the person asked for that could not reach the server is not done, and says so (data/Offline.kt, batch V4).
  LaunchedEffect(Unit) { Connection.shared().refusals.collect { toasts.show(context.getString(R.string.offline_not_done), context.getString(R.string.offline_not_done_hint)) } }

  // A scenario and step, or an OpenUI sample, can be opened from outside, for checking a screen quickly:
  // adb shell am start -n dev.medra.app/.MainActivity --es scenario rain --ei step 1
  // adb shell am start -n dev.medra.app/.MainActivity --es openui morning
  LaunchedEffect(open) { if (open != null) backStack.add(open) }

  val appsClient = remember { MedraAppsClient() }
  val awayClient = remember { AwayClient() }
  val learningClient = remember { dev.medra.app.data.LearningClient() }
  val homeModel: HomeViewModel = viewModel {
    val app = context.applicationContext
    val agentsClient = AgentsClient()
    val conversations = ConversationStore(app)
    HomeViewModel(
      PackageManagerApps(app), store = JsonHomeStore(app),
      // The dock's icons are read while the apps are listed, so a cold start draws them with the rest.
      warm = { l ->
        val styled = l.look.iconStyle != dev.medra.app.ui.home.IconStyle.Default
        val px = (dev.medra.app.settings.HomeSettings().iconSizeDp * app.resources.displayMetrics.density).toInt().coerceAtLeast(1)
        dev.medra.app.ui.home.warmAppIcons(app, l.dockItems().filterIsInstance<dev.medra.app.ui.home.HomeItem.App>().map { it.id }, if (styled) px else null)
      },
      dropFile = { name -> java.io.File(app.filesDir, "home/pieces/$name").delete() },
      minis = { appsClient.list()?.also { AppLocal.reconcile(app, it) } }, widgets = MedraWidgetHost, recovered = Connection.shared().recovered,
      agents = { agentsClient.list() },
      // The titles the server gave the conversations come with them (docs/DECISIONS.md, titles).
      conversations = { conversations.listed(AssistantClient().conversations()) }, appChanges = AppChanges.changes,
      // A run that is still going or waits is watched like one the phone started, so a question it asks becomes the same
      // notification (questions/QuestionWatch.kt).
      away = {
        awayClient.block(java.util.Locale.getDefault().toLanguageTag())?.also { block ->
          block.entries.filter { (it.needsYou || it.status == "info") && it.source in setOf("routine", "run") && it.conversation != null }
            .forEach { dev.medra.app.questions.QuestionWatch.watch(it.conversation!!, it.agentName ?: it.agent, 0) }
        }
      },
      awaySeen = { ids, conversation -> awayClient.seen(ids, conversation) },
      // One thing Medra can add, gently, at the end of that block (docs/DECISIONS.md, "Learning through permissions, on the phone").
      offer = if (dev.medra.app.learning.Collectors.settings.offerOnHome) ({ learningClient.offers()?.firstOrNull() }) else null,
      // Every piece of the home is one of Medra's widgets (docs/DECISIONS.md, "Nothing on the home is fixed").
      pieces = dev.medra.app.data.WidgetsClient(),
      systemPiece = { w, list -> dev.medra.app.ui.home.systemWidgetPiece(w, list, MedraWidgets.app(app).flattenToString(), MedraWidgets.ask(app).flattenToString(), android.content.ComponentName(app, "dev.medra.app.widgets.DayWidgetReceiver").flattenToString()) },
    )
  }
  val state by homeModel.uiState.collectAsStateWithLifecycle()
  val editing by homeModel.editing.collectAsStateWithLifecycle()
  val selected by homeModel.selected.collectAsStateWithLifecycle()
  val choosing by homeModel.selecting.collectAsStateWithLifecycle()
  val feed by homeModel.feed.collectAsStateWithLifecycle()
  val homeSettings = homeModel.settings
  val barSettings = homeSettings.bar
  // Medra's widgets, which every piece of the home is: read with the home, and kept while the server cannot be reached.
  val widgetList by homeModel.widgetList.collectAsStateWithLifecycle()
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  // What is installed is read again whenever Medra comes to the front, besides when the system says an app came or went.
  LaunchedEffect(homeModel) { lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { homeModel.refresh() } }
  // While Medra is in front the blocks are read again now and then, so what a routine did while the home was open shows.
  LaunchedEffect(homeModel) {
    lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
      while (true) {
        kotlinx.coroutines.delay(homeModel.settings.feedRefreshSeconds.coerceAtLeast(10) * 1000L)
        homeModel.refreshFeed()
      }
    }
  }
  val ready = state as? HomeUiState.Ready
  val homeLayout = ready?.home ?: HomeModel(HomeLayout(), emptyMap())
  val dockApps = homeLayout.layout.dockItems().filter { it !is HomeItem.App || it.id in homeLayout.entries }

  val origins = remember { OpenOrigins() }
  val menus = remember { HeldMenus() }
  // The drawer of all apps is a sheet that comes up from the bottom: pulled up from the home with the finger, or opened by
  // the All apps button the same way.
  val drawer = rememberDrawerSheet(homeSettings.drawer)
  // The Medra page left of the home's first page (ui/home/MedraPage.kt), what it and the drawer's search read, and whether
  // the person has it.
  val medraPage = dev.medra.app.ui.home.rememberMedraPageState()
  val medraIndex = remember(context) { dev.medra.app.ui.home.MedraIndex(context) }
  val medraData by medraIndex.data.collectAsStateWithLifecycle()
  val medraPageOn = dev.medra.app.ui.home.medraPageOn(homeLayout.layout.look, homeSettings.medraPage)
  LaunchedEffect(drawer.isOpen) { if (drawer.isOpen) runCatching { medraIndex.refresh() } }
  // The one way into Medra's settings: the Medra page's gear, the zoomed-out home's Ajustes, the bar and a link all come here.
  val openSettings = { menus.dismiss(); drawer.close(); homeModel.setEditing(false); if (backStack.lastOrNull() !is MedraSettings) backStack.add(MedraSettings) }
  // Open apps, Medra's field with the microphone, and the glance at a selection: each over whatever is open
  // (docs/DECISIONS.md, "The bottom of the home is a dock and three buttons" and "Selecting text keeps the system's menu").
  var openAppsShown by rememberSaveable { mutableStateOf(false) }
  var talk by remember { mutableStateOf<TalkRequest?>(null) }
  val talkChats = remember { TalkChat() }
  // Where a widget on the home goes when it is tapped or asks medra.open (ui/home/PieceTap.kt): the chat over the screen
  // (with the widget's app in context), a conversation, a new one with an agent, or an app in its own task.
  val openFromHome: (dev.medra.app.ui.home.OpenRequest) -> Unit = { request ->
    when (request) {
      is dev.medra.app.ui.home.OpenRequest.Chat -> {
        val name = request.app?.let { app -> homeModel.widgetList.value?.widgets?.firstOrNull { it.app == app }?.appName }
        talk = TalkRequest(say = request.text.ifBlank { null }, app = request.app, appName = name)
      }
      is dev.medra.app.ui.home.OpenRequest.Conversation -> { talk = null; backStack.add(Chat(request.id)) }
      is dev.medra.app.ui.home.OpenRequest.Agent -> { talk = null; backStack.add(Chat(agent = request.id)) }
      is dev.medra.app.ui.home.OpenRequest.App -> AppLaunch.open(context, request.id)
      is dev.medra.app.ui.home.OpenRequest.MedraPage -> {
        talk = null
        dev.medra.app.ui.home.medraPageOpen(request.section, medraPageOn)?.let { backStack.add(it) } ?: medraPage.show()
      }
    }
  }
  var glance by remember { mutableStateOf<GlanceRequest?>(null) }
  val selectionSettings = remember { SelectionSettings() }
  /**
   * What Open apps knows besides what it reads when it opens: the Medra apps whose task is open, the conversations opened
   * in this session, and what the person took away, kept on the phone so neither a refresh nor a restart brings it back.
   */
  var openState by remember {
    mutableStateOf(dev.medra.app.ui.home.OpenState(dismissed = dev.medra.app.ui.home.OpenAppsMemory.load(context, System.currentTimeMillis(), homeSettings.openApps.lookBackHours)))
  }
  LaunchedEffect(openState.dismissed) { dev.medra.app.ui.home.OpenAppsMemory.save(context, openState.dismissed) }
  // The All apps button (the dock's, the bar's) opens the drawer; the sheet itself opens its search, as for every way in.
  val openDrawer = { drawer.open() }
  // A Medra app opens as an app does: in its own task, growing out of whatever was tapped (its icon on the home, a row of
  // Agents & apps, the line a conversation left when it was made), or with the system's app-open motion.
  val rootView = LocalView.current
  val appsSettings = remember { AppsSettings() }
  val openAppFrom: (String) -> Unit = remember(origins, rootView, motion) {
    { id -> AppLaunch.open(context, id, from = rootView, rect = origins.live(appOriginKey(id)).takeIf { appsSettings.openGrowsFromIcon }, reduced = motion.reduced) }
  }
  // A link's tap lands here: a new conversation, the Today page, one of Medra's places from an app's own bar, or an app,
  // which opens in its own task.
  LaunchedEffect(launch) {
    when (val target = launch?.launch) {
      null -> Unit
      WidgetLaunch.Chat -> { drawer.close(); while (backStack.pop()) Unit; backStack.add(Chat()) }
      // The chat over an app's own task, expanded: the same conversation, full screen, over whatever Medra had open.
      is WidgetLaunch.Conversation -> { drawer.close(); openAppsShown = false; talk = null; if ((backStack.lastOrNull() as? Chat)?.id != target.id) backStack.add(Chat(target.id)) }
      WidgetLaunch.Today -> { drawer.close(); homeModel.setEditing(false); while (backStack.pop()) Unit; homeModel.showToday() }
      WidgetLaunch.Drawer -> { homeModel.setEditing(false); while (backStack.pop()) Unit; drawer.open() }
      WidgetLaunch.Conversations -> { drawer.close(); if (backStack.lastOrNull() !is Conversations) backStack.add(Conversations) }
      WidgetLaunch.Agents -> { drawer.close(); if (backStack.lastOrNull() !is Agents) backStack.add(Agents) }
      WidgetLaunch.Settings -> openSettings()
      WidgetLaunch.Connections -> { drawer.close(); if (backStack.lastOrNull() !is Connections) backStack.add(Connections()) }
      WidgetLaunch.OpenApps -> { drawer.close(); talk = null; openAppsShown = true }
      WidgetLaunch.Talk -> { drawer.close(); openAppsShown = false; talk = TalkRequest() }
      WidgetLaunch.Alarms -> { drawer.close(); talk = null; if (backStack.lastOrNull() !is Alarms) backStack.add(Alarms()) }
      is WidgetLaunch.App -> AppLaunch.open(context, target.id, reduced = motion.reduced)
      is WidgetLaunch.Pair -> { drawer.close(); backStack.add(Connect(target.invite.url, target.invite.code)) }
    }
  }
  // A question's notification opens its conversation, which reads its log and shows the question at its end.
  LaunchedEffect(question) {
    val id = question?.first ?: return@LaunchedEffect
    drawer.close()
    homeModel.setEditing(false)
    if ((backStack.lastOrNull() as? Chat)?.id != id) backStack.add(Chat(id))
  }
  // Widgets go on Medra's own home through the system's host: the first time, the system asks the person to allow it.
  val widgetSettings = homeSettings.widgets
  // The page a widget picked in the Add sheet goes to first; one added from elsewhere goes to the first page with room.
  var widgetPage by remember { mutableIntStateOf(0) }
  // A widget an agent asked for (phone_home_add_widget) is waited for here: it goes on the home without leaving the conversation.
  var agentWidget by remember { mutableStateOf<kotlinx.coroutines.CompletableDeferred<Boolean>?>(null) }
  val widgetPlacer = rememberWidgetPlacer(
    onPlaced = { item ->
      val asked = agentWidget
      if (asked != null) {
        homeModel.addWidget(item, 0)
        agentWidget = null
        asked.complete(true)
      } else {
        homeModel.addWidget(item, widgetPage)
        widgetPage = 0
        while (backStack.pop()) Unit
        toasts.show(context.getString(R.string.widget_placed))
      }
    },
    onFailed = {
      val asked = agentWidget
      if (asked != null) { agentWidget = null; asked.complete(false) } else toasts.show(context.getString(R.string.widget_not_placed))
    },
  )
  DisposableEffect(widgetPlacer) {
    val handler: suspend (WidgetAsk) -> Boolean = { ask ->
      val waiting = kotlinx.coroutines.CompletableDeferred<Boolean>()
      agentWidget = waiting
      kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { widgetPlacer.place(ask) }
      val done = kotlinx.coroutines.withTimeoutOrNull(120_000L) { waiting.await() } ?: false
      if (agentWidget === waiting) agentWidget = null
      done
    }
    dev.medra.app.phone.WidgetRequests.attach(handler)
    onDispose { dev.medra.app.phone.WidgetRequests.detach(handler) }
  }
  // Photos an agent asks the person to pick (phone_home_place, image, source=pick): the system's picker, which needs no permission.
  var agentPhotos by remember { mutableStateOf<kotlinx.coroutines.CompletableDeferred<List<android.net.Uri>>?>(null) }
  val pickPhotos = androidx.activity.compose.rememberLauncherForActivityResult(
    androidx.activity.result.contract.ActivityResultContracts.PickMultipleVisualMedia(dev.medra.app.settings.HomeSettings().agentImage.maxPicks),
  ) { uris -> agentPhotos?.complete(uris); agentPhotos = null }
  DisposableEffect(pickPhotos) {
    val handler: suspend (Int) -> List<android.net.Uri>? = { max ->
      val waiting = kotlinx.coroutines.CompletableDeferred<List<android.net.Uri>>()
      agentPhotos = waiting
      kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
        pickPhotos.launch(androidx.activity.result.PickVisualMediaRequest(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly))
      }
      val chosen = kotlinx.coroutines.withTimeoutOrNull(180_000L) { waiting.await() } ?: emptyList()
      if (agentPhotos === waiting) agentPhotos = null
      chosen.take(max)
    }
    dev.medra.app.phone.PhotoRequests.attach(handler)
    onDispose { dev.medra.app.phone.PhotoRequests.detach(handler) }
  }
  /** An app's widget always goes on Medra's own home, where it can be moved and resized like anything else. */
  val addAppWidget: (MedraApp) -> Unit = { app ->
    widgetPage = 0
    // A widget written for the app is drawn live by Medra itself; a template's widget is still the system's snapshot.
    val written = homeModel.widgetList.value?.of("${app.id}/main")?.takeIf { it.written }
    if (written != null) { homeModel.addPiece(written); while (backStack.pop()) Unit; toasts.show(context.getString(R.string.widget_placed)) }
    else widgetPlacer.place(WidgetAsk(MedraWidgets.app(context), widgetSettings.appSpan, app.id))
  }
  /** The second way, from a widget's menu: ask the phone's launcher to pin one of Medra's widgets there too. */
  val pinToLauncher: (HomeItem.Widget) -> Unit = { w ->
    val cls = when (w.provider.substringAfter('/').substringAfterLast('.')) {
      AskWidgetReceiver::class.java.simpleName -> AskWidgetReceiver::class.java
      else -> MedraAppWidgetReceiver::class.java
    }
    if (WidgetPin.request(context, cls, w.app)) toasts.show(context.getString(R.string.widget_pin_asked))
    else toasts.show(context.getString(R.string.widget_pin_unsupported))
  }
  // The wallpaper's photo is picked with the system's photo picker, which needs no permission, and copied into Medra.
  val scope = rememberCoroutineScope()
  val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
    if (uri == null) return@rememberLauncherForActivityResult
    scope.launch {
      val look = (homeModel.uiState.value as? HomeUiState.Ready)?.home?.layout?.look ?: return@launch
      val dm = context.resources.displayMetrics
      val path = keepWallpaper(context, uri, maxOf(dm.widthPixels, dm.heightPixels), look.photo)
      if (path != null) homeModel.setLook(look.copy(wallpaper = Wallpaper.Photo, photo = path))
      else toasts.show(context.getString(R.string.wallpaper_not_read))
    }
  }

  // The system's navigation bar is Medra's to replace only while Medra is in front: it goes when the window is up and comes
  // back when it is left.
  val barOn = barSettings.enabled && barSettings.buttons.isNotEmpty()
  // Where the phone is on gestures the strip at the bottom edge is the system's (a swipe there goes to its home), so its
  // bar stays and Medra's rests above it: the same rule the home line follows inside apps (homeLinePlan).
  val navigationMode = remember { dev.medra.app.ui.apps.navigationModeNow(context) }
  HideSystemNavigationBar(barOn && dev.medra.app.ui.apps.hidesSystemBar(navigationMode, dev.medra.app.settings.AppsSettings().homeLine))

  // The dock holds the All apps button whenever Medra's bar does not, so the drawer has a visible way in besides the swipe up.
  val dockHasAllApps = !(barOn && BarButton.AllApps in barSettings.buttons)
  // The dock folds away in a conversation; the handle brings it back until the person moves on. With no apps and no All apps
  // button it has nothing to show.
  // Hidden in the home's settings ("Mostrar dock"), it is gone and the pages take its room.
  val mode = if (!homeLayout.layout.look.dock || (dockApps.isEmpty() && !dockHasAllApps)) DockMode.Gone else dockModeFor(backStack.lastOrNull().place(), homeSettings.hideDockInConversation)
  var peeking by remember { mutableStateOf(false) }
  LaunchedEffect(backStack.size, mode) { peeking = false }
  // The zoomed-out pages have the room under them for their buttons, as on One UI: the dock steps aside meanwhile.
  val dockOpen = mode.isOpen(peeking) && !editing
  val fold = rememberDockFold(dockOpen)
  val homeDrags = remember { HomeDrags() }
  // Leaving the home ends the editing: the screens above it are not part of it.
  LaunchedEffect(backStack.size) { if (backStack.size > 1) homeModel.setEditing(false) }

  val density = LocalDensity.current
  val insetBottom = WindowInsets.safeDrawing.getBottom(density)
  val keyboardUp = keyboardIsUp()
  var reserved by remember { mutableIntStateOf(0) }
  // The dock's whole height, however folded, and the height the home's pages keep while the dock and the bar settle.
  var dockFull by remember { mutableIntStateOf(0) }
  var homeHeight by remember { mutableIntStateOf(0) }
  // A keyboard raised by anything over the home (the drawer, the chat over the screen, a glance, Open apps, a folder) is that
  // layer's: the bar, the dock and the screens behind keep their room and nothing on them moves (KeyboardRoom).
  val overHome = remember { OverHome() }
  val keyboardRoom = remember { KeyboardRoom() }
  val over = overHome.layers + listOfNotNull(Layer.Drawer.takeIf { drawer.visible }, Layer.Talk.takeIf { talk != null }, Layer.Glance.takeIf { glance != null }, Layer.OpenApps.takeIf { openAppsShown })
  val keyboardShapes = keyboardRoom.shapesScreens(keyboardUp, over, backStack.lastOrNull()) && screenReshapedByKeyboard(backStack.lastOrNull())
  val behindBottom = bottomBehind(WindowInsets.systemBars.getBottom(density), barOn)
  val behindInsets = if (keyboardShapes) WindowInsets.safeDrawing
  else WindowInsets.systemBars.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal).union(WindowInsets.displayCutout).union(WindowInsets(bottom = behindBottom))
  val barShown = barTakesRoom(barOn, keyboardShapes, barSettings.hideWithKeyboard)
  val barFraction by animateFloatAsState(if (barShown) 1f else 0f, tween(look.pageOutMillis.coerceAtLeast(1)), label = "bar")
  val barHeightPx = with(density) { barSettings.heightDp.dp.roundToPx() }
  // Home, from Medra's bar or the system's button (the system sends Medra its home intent again), closes what is open and
  // goes back to Today.
  // Coming back from another app with the home gesture closes what is open and leaves the page where it was, as a launcher
  // does; only Home pressed on the home itself goes to the first page (homePressGoesFirst).
  val goHome: (Boolean) -> Unit = { toFirst -> menus.dismiss(); drawer.close(); openAppsShown = false; talk = null; glance = null; homeModel.setEditing(false); homeModel.stopSelecting(); homeModel.select(null); while (backStack.pop()) Unit; if (toFirst) { medraPage.hide(); homeModel.showToday() } }
  LaunchedEffect(homePressed) { homePressed?.let { goHome(homePressGoesFirst(it.alreadyOnHome)) } }
  // Uninstalling goes through the system, which asks the person and answers here.
  var uninstalling by remember { mutableStateOf<AppEntry?>(null) }
  val uninstaller = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
    val app = uninstalling ?: return@rememberLauncherForActivityResult
    uninstalling = null
    when (uninstallOutcome(result.resultCode, context.isInstalled(app.packageName))) {
      UninstallOutcome.Removed -> { homeModel.refresh(); toasts.show(context.getString(R.string.app_uninstalled, app.label)) }
      UninstallOutcome.Failed -> toasts.show(context.getString(R.string.app_not_uninstalled, app.label))
      UninstallOutcome.Cancelled -> Unit
    }
  }
  val uninstall: (AppEntry) -> Unit = { app ->
    uninstalling = app
    runCatching { uninstaller.launch(uninstallIntent(app)) }.onFailure { uninstalling = null; toasts.show(context.getString(R.string.app_not_uninstalled, app.label)) }
  }
  val latestLayout by rememberUpdatedState(homeLayout.layout)
  val holdWords = HoldAction.entries.associateWith { stringResource(it.label) }
  val iconTones = androidx.compose.material3.MaterialTheme.colorScheme
  val appCommands = remember(context) { dev.medra.app.ui.apps.AppCommands.of(context, appsSettings) }
  val canPinApps = remember(context) { !WidgetPin.medraIsHome(context) && dev.medra.app.ui.apps.AppShortcuts.canPin(context) }
  /**
   * Does one of an app's own actions, chosen on its icon's menu ([appActionsPlan]): refreshing it and its versions or a copy
   * open its page to do it there; its widget and a shortcut on the phone's launcher are the home's; pausing, resuming and
   * forgetting what was allowed are done here with a toast; deleting hides it at once with Undo and deletes it after.
   */
  val runAppAction: (MedraApp, AppAction, Rect) -> Unit = { app, action, anchor ->
    if (appActionOpensPage(action)) {
      AppLaunch.open(context, app.id, from = rootView, rect = anchor.takeIf { appsSettings.openGrowsFromIcon }, reduced = motion.reduced, action = action)
    } else when (action) {
      AppAction.AddWidget -> addAppWidget(app)
      AppAction.PinToPhone -> {
        val px = with(density) { 108.dp.roundToPx() }
        val icon = dev.medra.app.ui.apps.AppIconBitmap.draw(context, app.icon, px, iconTones.surfaceVariant.toArgb(), iconTones.onSurface.toArgb(), appsSettings.glyphShare, adaptive = true)
        toasts.show(context.getString(if (dev.medra.app.ui.apps.AppShortcuts.pin(context, app, icon)) R.string.widget_pin_asked else R.string.app_pin_unsupported))
      }
      AppAction.Pause, AppAction.Resume -> scope.launch {
        val paused = action == AppAction.Pause
        val done = appCommands.setPaused(app.id, paused).ok
        toasts.show(context.getString(if (!done) R.string.app_unreachable else if (paused) R.string.app_paused_notice else R.string.app_resumed_notice))
      }
      AppAction.ForgetAnswers -> scope.launch {
        toasts.show(context.getString(if (appCommands.forgetAnswers(app.id).ok) R.string.app_forgot_answers else R.string.app_unreachable))
      }
      AppAction.Delete -> {
        val removal = removalPlan(RemovalKind.App)
        Removals.shared.remove(
          RemovalKind.App, context.getString(removal.words, app.name), removal.detail?.let(context::getString),
          hide = { homeModel.hideApp(app.id, true) },
          restore = { homeModel.hideApp(app.id, false) },
          commit = { appCommands.delete(app.id) },
        )
      }
      AppAction.Refresh, AppAction.Versions, AppAction.Duplicate -> Unit
    }
  }
  /**
   * Shows the popup by something held on a page, in the dock or in the drawer, as [holdOf] says for its kind and place: an
   * installed app's own shortcuts first (holding one pins it on the home), then the system's actions. A Medra app's own
   * actions are there too, the same wherever it is held.
   */
  val showMenu: (AppEntry?, HomeItem, Rect, HoldPlace) -> Unit = { app, item, anchor, place ->
    val id = item.id
    // A Medra app's widgets that are not on the home lead its popup, as an app's shortcuts do: a tap puts one there.
    val miniApp = (item as? HomeItem.MiniApp)?.app
    val placedKeys = homeModel.piecesOf(miniApp.orEmpty()).mapTo(HashSet()) { it.key }
    val appWidgets = miniApp?.let { m -> widgetList?.widgets?.filter { it.app == m && it.written && it.key !in placedKeys } }.orEmpty()
    // What the server's list says of it, for its own actions; its widget is offered by name above when it has some.
    val medraApp = miniApp?.let { m -> (homeModel.uiState.value as? HomeUiState.Ready)?.minis?.firstOrNull { it.id == m } }
    val facts = medraApp?.let { appFactsOf(it, canAddWidget = appWidgets.isEmpty(), canPinToPhone = canPinApps) }
    val hold = holdOf(dev.medra.app.ui.home.holdKindOf(item), HoldFacts(place = place, onHome = homeModel.isOnHome(id), removable = app?.removable ?: false, widgets = appWidgets.isNotEmpty(), app = facts))
    val shortcuts = if (appWidgets.isNotEmpty()) {
      appWidgets.take(homeSettings.popupShortcuts).map { w ->
        MenuItem(context.getString(R.string.hold_add_widget, w.name.ifBlank { w.appName }), "layout-template") { drawer.close(); homeModel.addPiece(w); while (backStack.pop()) Unit }
      }
    } else if (hold.shortcuts && app != null && app.mini == null) {
      AppShortcuts.of(context, app.packageName, homeSettings.popupShortcuts, homeSettings.shortcutIconPx).map { s ->
        MenuItem(
          s.label, "link", image = s.image,
          onHold = {
            homeModel.addShortcut(HomeItem.Shortcut(s.packageName, s.id, s.label))
            AppShortcuts.pin(context, s.packageName, homeModel.pinnedShortcuts(s.packageName))
            drawer.close()
            toasts.show(context.getString(R.string.shortcut_added, s.label))
          },
        ) { AppShortcuts.open(context, s.packageName, s.id, android.graphics.Rect(anchor.left.toInt(), anchor.top.toInt(), anchor.right.toInt(), anchor.bottom.toInt())) }
      }
    } else emptyList()
    val name = app?.label ?: (item as? HomeItem.Folder)?.name?.ifBlank { null } ?: context.getString(R.string.folder)
    val radius = with(density) { 20.dp.toPx() }
    menus.show(
      heldMenuOf(hold, anchor, context.getString(R.string.app_menu, name), radius, { holdWords[it].orEmpty() }, shortcuts = shortcuts, run = { action ->
        when (action) {
          HoldAction.AddToHome -> { homeModel.addToHome(id); drawer.close() }
          HoldAction.RemoveFromHome, HoldAction.RemoveFolder, HoldAction.Remove -> homeModel.removeFromHome(id)
          HoldAction.TakeOutOfDock -> homeModel.fromDock(id)
          HoldAction.AppInfo -> app?.let { context.showInfo(it) }
          HoldAction.Uninstall -> app?.let(uninstall)
          HoldAction.Select -> homeModel.startSelecting(id)
          else -> {
            val own = appActionOf(action)
            // Pinning to the phone is a widget's too; held on a Medra app it pins the app.
            if (own != null && medraApp != null) {
              if (appActionOpensPage(own) || own == AppAction.AddWidget) drawer.close()
              runAppAction(medraApp, own, anchor)
            }
          }
        }
      }),
    )
  }
  /** What an entry of the drawer or the dock is as a home item. */
  fun itemOf(entry: AppEntry): HomeItem = entry.mini?.let { HomeItem.MiniApp(it.app, entry.label, it.icon) } ?: HomeItem.App(entry.packageName)
  val medraIsHome = remember(context) { WidgetPin.medraIsHome(context) }
  val actions = remember(homeModel, context, medraIsHome) {
    HomeActions(
      onOpen = { entry -> entry.mini?.let { openAppFrom(it.app) } ?: context.open(entry) },
      onEditing = homeModel::setEditing,
      onSelect = homeModel::select,
      onMoveTo = homeModel::moveTo,
      onNudge = homeModel::nudge,
      onResize = homeModel::resize,
      onMerge = homeModel::merge,
      onRemove = homeModel::removeFromHome,
      onTakeOutOfFolder = homeModel::takeOutOfFolder,
      onTakeOutOfStack = homeModel::takeOutOfStack,
      onShowInStack = homeModel::showInStack,
      onTakeOutOfGroup = homeModel::takeOutOfGroup,
      onShowInGroup = homeModel::showInGroup,
      onRotate = homeModel::setRotate,
      onPieceBackground = homeModel::setPieceBackground,
      onRenameFolder = homeModel::renameFolder,
      onAddBlock = homeModel::addBlock,
      onAddPiece = homeModel::addPiece,
      onAddGeneric = homeModel::addGeneric,
      onUpdateGeneric = homeModel::updateGeneric,
      onAddingOn = { widgetPage = it },
      onLook = homeModel::setLook,
      onLookPreview = { homeModel.setLook(it, save = false) },
      onPickPhoto = { runCatching { photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) } },
      onSettings = openSettings,
      onAppMenu = { app, anchor -> showMenu(app, itemOf(app), anchor, HoldPlace.Page) },
      // When Medra is the phone's launcher, there is no other home screen to pin to.
      onPinToLauncher = if (medraIsHome) null else pinToLauncher,
      widgetSettings = { w -> widgetSettingsOf(context, w) },
      onOpenShortcut = { s, box -> AppShortcuts.open(context, s.packageName, s.shortcutId, android.graphics.Rect(box.left.toInt(), box.top.toInt(), box.right.toInt(), box.bottom.toInt())) },
      onResizeTo = homeModel::resizeTo,
      pages = PageActions(onAdd = homeModel::addPage, onRemove = homeModel::removePage, onMove = homeModel::movePage),
      drops = DropActions(
        onToDock = { id, at -> homeModel.toDock(id, at) },
        onToDockItem = { item, at -> homeModel.toDockItem(item, at) },
        onMoveInDock = homeModel::moveInDock,
        onFromDockTo = homeModel::fromDockTo,
        onDropIn = homeModel::dropIn,
      ),
      choosing = ChoosingActions(
        onStart = homeModel::startSelecting,
        onToggle = homeModel::toggleSelected,
        onStop = homeModel::stopSelecting,
        onGroup = homeModel::groupSelected,
        onRemove = homeModel::removeSelected,
      ),
      blocks = BlockActions(
        onAsk = { askOrigin.armed = true; backStack.add(Chat()) },
        onAgents = { backStack.add(Agents) },
        onAgent = { backStack.add(Chat(agent = it)) },
        onConversations = { backStack.add(Conversations) },
        onConversation = { id, agent -> backStack.add(Chat(id, agent = agent)) },
        onOpen = { entry -> entry.mini?.let { openAppFrom(it.app) } },
        onAway = { entry ->
          homeModel.openedAway(entry)
          when (val target = awayTarget(entry)) {
            is AwayTarget.Conversation -> backStack.add(Chat(target.id, agent = target.agent))
            is AwayTarget.App -> openAppFrom(target.id)
            is AwayTarget.Note -> backStack.add(MemoryNotePage(target.name, target.line))
            AwayTarget.Known -> backStack.add(WhatIKnow)
            is AwayTarget.Routine -> backStack.add(routinesKey(target))
            AwayTarget.Home -> Unit
          }
        },
        onAnswer = { entry, allow -> (entry.change?.let { awayClient.change(it, changeAnswer(allow)) } ?: entry.ask?.let { awayClient.answer(it, allow) } ?: false).also { homeModel.refreshFeed() } },
        onUndo = { entry -> (entry.change?.let { awayClient.change(it, "undo") } ?: false).also { homeModel.refreshFeed() } },
        onRetry = { entry -> (entry.retry?.let { awayClient.retry(it) } ?: false).also { homeModel.refreshFeed() } },
        onAwayShown = homeModel::showingAway,
        onWakeLog = { backStack.add(WakeLog()) },
        onOffer = { backStack.add(Offers) },
        onOfferDismiss = { offer -> (learningClient.dismiss(offer.id) != null).also { if (it) homeModel.dropOffer() } },
      ),
    )
  }
  // Back on the home from a conversation or Agents & apps, the blocks read their agents and conversations again, and the
  // apps agents made, in case one was made on the server meanwhile. Leaving the home counts what its "while you were
  // away" block showed as seen, and a conversation that was open counts as seen up to now.
  val chatsOpen = remember { mutableSetOf<String>() }
  LaunchedEffect(backStack.size) {
    val now = backStack.filterIsInstance<Chat>().mapNotNull { it.id }.toSet()
    // A glance belongs to the screen it was opened on.
    glance = null
    // Open apps shows the conversations opened in this session, latest first; one opened again comes back if it was taken away.
    openState = openState.openedChats(backStack.filterIsInstance<Chat>().mapNotNull { it.id })
    (chatsOpen - now).forEach(homeModel::sawConversation)
    chatsOpen.clear(); chatsOpen += now
    if (backStack.size == 1) { homeModel.refreshFeed(); homeModel.refreshMinis() } else homeModel.leftHome()
  }
  DisposableEffect(lifecycle) {
    val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP && backStack.size == 1) homeModel.leftHome() }
    lifecycle.addObserver(observer)
    onDispose { lifecycle.removeObserver(observer) }
  }
  val dispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
  val canGoBack = backStack.size > 1 || drawer.isOpen || editing || menus.current != null || choosing != null || selected != null

  val openNote = remember(backStack) { { name: String, line: Int? -> backStack.add(MemoryNotePage(name, line)); Unit } }
  val openConnections = remember(backStack) { { entry: String? -> backStack.add(Connections(add = entry)); Unit } }
  // Every Medra app's icon takes the look chosen in Personalizar, wherever it is drawn (ui/apps/AppFaces.kt).
  val appIconLook = (state as? HomeUiState.Ready)?.home?.layout?.look?.appIcons ?: dev.medra.app.ui.home.AppIconLook.Neutral
  // What Open apps shows is read when it opens: the phone's recent apps (with usage access) and the Medra apps' own tasks.
  var phoneRecent by remember { mutableStateOf(emptyList<Pair<AppEntry, Long>>()) }
  var usageAllowed by remember { mutableStateOf(true) }
  var shizukuReady by remember { mutableStateOf(false) }
  val taskShots = remember { dev.medra.app.phone.screen.ShizukuScreenHost() }
  // An agent's card comes back once its state changes.
  LaunchedEffect(feed.agents) { openState = openState.following(feed.agents) }
  LaunchedEffect(openAppsShown) {
    if (!openAppsShown) return@LaunchedEffect
    usageAllowed = dev.medra.app.learning.Permissions.granted(context, dev.medra.app.learning.PhonePermission.UsageAccess)
    shizukuReady = dev.medra.app.phone.screen.ShizukuAccess.status(context) == dev.medra.app.phone.screen.ShizukuStatus.Ready
    val installed = (homeModel.uiState.value as? HomeUiState.Ready)?.apps.orEmpty()
    phoneRecent = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { if (usageAllowed) OpenThings.recentApps(context, installed, homeSettings.openApps) else emptyList() }
    val medraTasks = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { OpenThings.openMedraApps(context) }
    openState = openState.following(feed.agents, medraTasks)
    // The last screen of each card: Medra's own as Medra kept them, the phone's apps from the system's snapshots when
    // Shizuku is ready; without it they keep their icon.
    val open = homeSettings.openApps
    if (open.previews) {
      dev.medra.app.ui.home.ScreenPictures.load(context, openCards(phoneRecent, openState.medraApps, ready?.drawer.orEmpty(), feed.recent, feed.agents, openState.opened, openState.dismissed, System.currentTimeMillis(), open).mapNotNull { dev.medra.app.ui.home.pictureKey(it) })
      if (open.phonePreviewsWithShizuku && phoneRecent.isNotEmpty() && shizukuReady) {
        val maxSide = with(density) { open.cardHeightDp.dp.roundToPx() }
        taskShots.taskShots(phoneRecent.map { it.first.packageName }, maxSide, open.previewQuality).getOrNull()
          ?.forEach { (pkg, jpeg) -> dev.medra.app.ui.home.ScreenPictures.keep(context, "phone:$pkg", jpeg) }
      }
    }
  }
  LaunchedEffect(openAppsShown) { dev.medra.app.ui.home.ScreenPictures.covered = openAppsShown }
  val pictures by dev.medra.app.ui.home.ScreenPictures.shown.collectAsStateWithLifecycle()
  val cards = openCards(phoneRecent, openState.medraApps, ready?.drawer.orEmpty(), feed.recent, feed.agents, openState.opened, openState.dismissed, System.currentTimeMillis(), homeSettings.openApps)
  // Taking cards away, one or all: the state first, so no refresh can bring them back, then what has to go outside, as
  // the one rule for each kind says (removalOf).
  val dismissCards: (List<OpenCard>) -> Unit = { gone ->
    val removeTasks = homeSettings.openApps.removePhoneTasksWithShizuku && shizukuReady
    val (next, removals) = openState.dismiss(gone, System.currentTimeMillis(), removeTasks)
    openState = next
    gone.filterNot { it is OpenCard.AgentAtWork }.forEach { dev.medra.app.ui.home.ScreenPictures.forget(context, it.key) }
    removals.forEach { removal ->
      when (removal) {
        is dev.medra.app.ui.home.Removal.MedraTask -> AppLaunch.closeTasks(context, removal.id)
        // The conversation leaves the screens behind too, so closing Open apps never lands on it.
        is dev.medra.app.ui.home.Removal.Conversation -> backStack.removeAll { it is Chat && it.id == removal.id }
        else -> Unit
      }
    }
    val tasks = removals.filterIsInstance<dev.medra.app.ui.home.Removal.PhoneTask>().map { it.packageName }
    if (tasks.isNotEmpty()) scope.launch { taskShots.removeTasks(tasks) }
  }
  // Holding Home is taught once, with one quiet line over it the first time the home shows, and never again.
  var teachHold by remember { mutableStateOf(false) }
  LaunchedEffect(backStack.lastOrNull() is Home) {
    if (backStack.lastOrNull() !is Home || !barOn || !barSettings.teachHold || BarButton.Home !in barSettings.buttons || HoldHintStore.shown(context)) return@LaunchedEffect
    kotlinx.coroutines.delay(1200)
    HoldHintStore.markShown(context)
    teachHold = true
    kotlinx.coroutines.delay(barSettings.teachHoldMillis.toLong())
    teachHold = false
  }
  val selectionActions = remember(backStack, selectionSettings) {
    SelectionActions(
      explain = { text, around, anchor -> glance = GlanceRequest(text, around, anchor) },
      ask = { text -> glance = null; talk = TalkRequest(quote = text) },
      say = { message -> glance = null; backStack.add(Chat(say = message)) },
      settings = selectionSettings,
    )
  }
  CompositionLocalProvider(LocalSelectionActions provides selectionActions, dev.medra.app.ui.actions.LocalBottomBar provides barSettings, dev.medra.app.ui.apps.LocalAppIconLook provides appIconLook, LocalAskBarOrigin provides askOrigin, LocalToasts provides toasts, LocalOpenApp provides openAppFrom, LocalHeldMenus provides menus, LocalOpenNote provides openNote, dev.medra.app.ui.agents.LocalOpenConnections provides openConnections, LocalOverHome provides overHome) {
  ProvideOrigins(origins) {
  // Back on the home with nothing open does nothing, as on any launcher: without this the system would send Medra, the home
  // screen, to the back and bring it straight back. Registered first, so every other back handler comes before it.
  BackHandler(enabled = backStack.size == 1) {}
  // The one line that says the server cannot be reached (and why). It sits under the status bar, the same on every screen,
  // and everything below moves down by its height while it shows. A new version is a notice over the home instead.
  val connection = remember { Connection.shared() }
  val reach by connection.state.collectAsStateWithLifecycle()
  // The first time Medra runs, before it is paired, the welcome opens over the home; pairing is a tap away from it.
  val welcomeFirst = remember { dev.medra.app.ui.connection.welcomeOpensByItself(dev.medra.app.settings.WelcomeSettings(), dev.medra.app.ui.connection.WelcomeStore.seen(context), connection.paired()) }
  LaunchedEffect(Unit) { if (welcomeFirst && backStack.none { it is Welcome }) backStack.add(Welcome) }
  // Before pairing there is nothing to talk to: the pairing screen opens, once, over the home, unless the welcome came first.
  LaunchedEffect(reach) { if (reach == Reach.NotPaired && !welcomeFirst && backStack.none { it is Connect }) backStack.add(Connect()) }
  var lineHeight by remember { mutableIntStateOf(0) }
  // The first open after an update shows, once, what it brought.
  LaunchedEffect(Unit) { Updater.shared()?.notesAfterUpdate()?.let { backStack.add(WhatsNewPage(it)) } }
  // On the home the line floats over the pages and takes no room, so the home never moves when the server comes and goes;
  // over any other screen it pushes it down, so its header stays in sight. Before the line is measured the room is the
  // status bar's, read from the insets, so the first frame is already where the home stays.
  val homeInFront = backStack.lastOrNull() is Home
  val statusTop = WindowInsets.safeDrawing.getTop(density)
  val topRoom = connectionRoom(lineHeight, statusTop, homeInFront)
  ConnectionLine(
    floating = homeInFront,
    onConnectAgain = { if (backStack.lastOrNull() !is Connect) backStack.add(Connect()) },
    // The surface's box passes its full size down as a minimum: the line takes only its own height.
    modifier = Modifier.zIndex(1f).wrapContentHeight(Alignment.Top).fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top)).onSizeChanged { lineHeight = it.height },
  )
  // A new version floats over the top of the home and takes no room, so the home is never pushed down or cut.
  UpdateNotice(
    onWhatsNew = { if (backStack.lastOrNull() !is WhatsNewPage) backStack.add(WhatsNewPage()) },
    visible = backStack.lastOrNull() is Home,
    modifier = Modifier.zIndex(2f).wrapContentSize(Alignment.TopCenter).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top)).padding(top = 4.dp),
  )
  // The home's wallpaper is behind everything, the dock and the bar too, while the home is in front; it fades as a screen covers it.
  val onHome = backStack.lastOrNull() is Home
  val wallpaperShown by animateFloatAsState(if (onHome) 1f else 0f, motion.tweenOrSnap(if (onHome) look.pageInMillis else look.pageOutMillis), label = "wallpaper")
  if (wallpaperShown > 0f) HomeWallpaper(homeLayout.layout.look, homeSettings.wallpapers, Modifier.fillMaxSize().graphicsLayer { alpha = wallpaperShown })
  // Drags that cross between the drawer, the dock and the pages are followed over all of them.
  val dragSlop = with(density) { homeSettings.drawer.pullSlopDp.dp.toPx() }
  // Until the saved home is read, nothing of it is drawn: an empty stand-in (a dock with only All apps, fewer page dots)
  // would show first and then fill in, which reads as the home moving. It appears once, whole (homeDrawn).
  val homeDrawn = homeShows(state)
  Box(Modifier.fillMaxSize().graphicsLayer { alpha = if (homeDrawn) 1f else 0f }.padding(top = with(density) { topRoom.toDp() }).followHomeDrags(homeDrags, dragSlop) { menus.dismiss(); drawer.close() }) {
    // The dock and the screens above it are laid out together, in one measure pass: the screens get what the dock leaves, so a
    // dock that is still folding out never leaves them a stale height (a row of the grid under the dock, drawn over its apps).
    // The Medra page has no dock: it fades as the page comes in and is back whole on the home, while the page's own tone
    // fills the room it leaves, so the page reads to the bottom. The dock keeps its room, so the home does not move.
    val pageTone = androidx.compose.material3.MaterialTheme.colorScheme.surface
    val dockShown = { dev.medra.app.ui.home.dockShownBeside(medraPage.shown, homeSettings.medraPage) }
    Layout(
      modifier = Modifier.fillMaxSize().drawBehind { (1f - dockShown()).takeIf { it > 0f }?.let { drawRect(pageTone, alpha = it) } },
      content = {
        // The dock sits under the screens. Its height, bottom inset included, is taken out of theirs and out of their inset padding.
        Column(
          Modifier.fillMaxWidth().layout { measurable, constraints ->
            val placeable = measurable.measure(constraints)
            // Its whole height, however folded, is the room the home's pages keep for it (homeRoom).
            dockFull = placeable.height
            layout(placeable.width, (placeable.height * fold.value).roundToInt()) { placeable.place(0, 0) }
          },
        ) {
          Dock(
            dockApps, homeLayout.entries, open = dockOpen, fold = fold, settings = homeSettings, drags = homeDrags,
            onOpen = { entry -> entry.mini?.let { openAppFrom(it.app) } ?: context.open(entry) },
            onOpenFolder = homeModel::openFolder,
            onHold = { item, anchor -> showMenu(homeLayout.entries[item.id], item, anchor, HoldPlace.Dock) },
            onAllApps = if (dockHasAllApps) openDrawer else null,
            look = homeLayout.layout.look,
            glass = homeSettings.photoGlass(homeLayout.layout.look, wallpaperShown),
            modifier = Modifier.graphicsLayer { alpha = dockShown() }.then(if (medraPage.isOpen && homeSettings.medraPage.hideDock) Modifier.pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial).changes.forEach { it.consume() } } } else Modifier),
          )
          Box(Modifier.windowInsetsBottomHeight(behindInsets))
        }
        // While a layer's keyboard is up the screens do not see it, so a conversation under the chat over the screen stays still too.
        SharedTransitionLayout(Modifier.fillMaxSize().consumeWindowInsets(ReservedBottom { reserved }).then(if (keyboardShapes) Modifier else Modifier.consumeWindowInsets(keyboardInsets()))) {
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
          // Each screen keeps its own view model, cleared when it leaves the stack, so opening it again reads everything fresh.
          entryDecorators = listOf(rememberSaveableStateHolderNavEntryDecorator(), rememberViewModelStoreNavEntryDecorator(), sharedScopeDecorator),
          transitionSpec = forward,
          popTransitionSpec = back,
          predictivePopTransitionSpec = { back() },
          entryProvider =
            entryProvider {
              entry<Home>(metadata = mapOf(TravelMetadata to TravelHome)) {
                dev.medra.app.ui.home.RefreshWhenShown(medraPage, medraIndex)
                dev.medra.app.ui.home.MedraPageHost(
                  medraPage,
                  enabled = medraPageOn && !editing && choosing == null,
                  settings = homeSettings.medraPage,
                  page = {
                    dev.medra.app.ui.home.MedraPage(
                      medraData.copy(apps = ready?.minis.orEmpty()), homeSettings.medraPage,
                      dev.medra.app.ui.home.MedraPageActions(
                        onOpen = { target ->
                          when (target) {
                            is dev.medra.app.ui.home.PageTarget.Go -> backStack.add(target.key)
                            is dev.medra.app.ui.home.PageTarget.App -> openAppFrom(target.id)
                          }
                        },
                        onSeeAll = { kind -> backStack.add(dev.medra.app.ui.home.seeAllOf(kind)) },
                        onSettings = openSettings,
                        onNew = { backStack.add(Chat()) },
                      ),
                    )
                  },
                ) {
                androidx.compose.runtime.CompositionLocalProvider(dev.medra.app.ui.home.LocalOpener provides openFromHome, dev.medra.app.ui.home.LocalMedraPage provides medraPage.takeIf { medraPageOn }) { HomeScreen(
                  model = homeLayout, editing = editing, selected = selected, settings = homeSettings, actions = actions, revealPage = homeModel.revealPage,
                  modifier = Modifier.keepHeight { homeHeight }.windowInsetsPadding(behindInsets), feed = feed, minis = ready?.minis.orEmpty(), drawer = drawer,
                  widgets = widgetList,
                  widgetOffers = widgetOffers(context, widgetSettings, ready?.minis.orEmpty(), widgetList, place = widgetPlacer::place),
                  otherWidgets = {
                    if (!widgetSettings.offerOtherApps) emptyList()
                    else otherWidgetGroups(context, widgetSettings, homeSettings.appColumns, homeSettings.pageRows) { info, span -> widgetPlacer.place(WidgetAsk(info.provider, span)) }
                  },
                  customizeRequests = homeModel.customizeRequests,
                  folderRequests = homeModel.folderRequests,
                  choosing = choosing,
                  drags = homeDrags,
                ) }
                }
              }
              entry<Agents> { AgentsScreen(onTalk = { backStack.add(Chat(agent = it)) }, onRoutines = { backStack.add(Routines(it)) }, onMemory = { backStack.add(Memory(it)) }, onConnections = { backStack.add(Connections(it)) }, onSkill = { backStack.add(SkillPage(it)) }, onConnection = { agent, name -> backStack.add(Connections(agent, open = name)) }, modifier = Modifier.screenInsets()) }
              entry<Memory> { key -> MemoryScreen(key.agent, onBack = { backStack.pop() }, onOpen = { backStack.add(MemoryNotePage(it)) }, modifier = Modifier.safeDrawingPadding()) }
              entry<Skills> { SkillsScreen(onBack = { backStack.pop() }, onOpen = { backStack.add(SkillPage(it)) }, onNew = { backStack.add(SkillPage()) }, modifier = Modifier.safeDrawingPadding()) }
              entry<SkillPage> { key -> SkillPageScreen(key.name, onBack = { backStack.pop() }, modifier = Modifier.safeDrawingPadding()) }
              entry<MemoryNotePage> { key -> MemoryNoteScreen(key.name, key.line, onBack = { backStack.pop() }, modifier = Modifier.safeDrawingPadding()) }
              entry<Connections> { key -> dev.medra.app.ui.agents.ConnectionsScreen(key.agent, onBack = { backStack.pop() }, modifier = Modifier.safeDrawingPadding(), addEntry = key.add, openEntry = key.open) }
              entry<HomeAssistantSettings> { dev.medra.app.ui.agents.HomeAssistantScreen(onBack = { backStack.pop() }, modifier = Modifier.safeDrawingPadding()) }
              // A problem's fix that is one of Medra's own screens, for every card that offers one.
              val openInApp: (dev.medra.app.ui.agents.FixPlace) -> Unit = { place ->
                when (place) {
                  dev.medra.app.ui.agents.FixPlace.HomeAssistant -> backStack.add(HomeAssistantSettings)
                  dev.medra.app.ui.agents.FixPlace.Learning -> backStack.add(WhatIKnow)
                  dev.medra.app.ui.agents.FixPlace.Advanced -> backStack.add(AdvancedSettings())
                  else -> Unit
                }
              }
              entry<MedraList> { key ->
                dev.medra.app.ui.home.PageKind.of(key.kind)?.let { kind ->
                  LaunchedEffect(kind) { runCatching { medraIndex.refresh() } }
                  dev.medra.app.ui.home.MedraListScreen(
                    kind, medraData, onBack = { backStack.pop() },
                    onOpen = { target ->
                      when (target) {
                        is dev.medra.app.ui.home.PageTarget.Go -> backStack.add(target.key)
                        is dev.medra.app.ui.home.PageTarget.App -> openAppFrom(target.id)
                      }
                    },
                    modifier = Modifier.safeDrawingPadding(),
                  )
                }
              }
              entry<Routines> { key -> RoutinesScreen(key.agent, focus = key.focus, onBack = { backStack.pop() }, onLog = { backStack.add(WakeLog(key.agent)) }, modifier = Modifier.safeDrawingPadding(), onExplain = { agent, say -> backStack.add(Chat(agent = agent, say = say)) }, onIdeas = { backStack.add(RoutineIdeas) }, onOpenInApp = openInApp) }
              // A draft made from an idea opens in its agent's routines, where it is turned on.
              entry<RoutineIdeas> { dev.medra.app.ui.agents.RoutineIdeasScreen(onBack = { backStack.pop() }, onMade = { made -> backStack.pop(); if (backStack.lastOrNull() is Routines) backStack.pop(); backStack.add(Routines(made.agent, focus = made.id)) }, modifier = Modifier.safeDrawingPadding(), onOpenInApp = openInApp) }
              entry<WakeLog> { key ->
                WakeLogScreen(
                  key.agent, onBack = { backStack.pop() },
                  // The morning summary has no conversation: it is on the home.
                  onOpen = { if (it.conversation.isBlank()) { while (backStack.pop()) Unit } else backStack.add(Chat(it.conversation, agent = it.agent)) },
                  modifier = Modifier.safeDrawingPadding(),
                  onOpenEntry = { entry ->
                    when (val target = awayTarget(entry)) {
                      is AwayTarget.Conversation -> backStack.add(Chat(target.id, agent = target.agent))
                      is AwayTarget.App -> openAppFrom(target.id)
                      is AwayTarget.Note -> backStack.add(MemoryNotePage(target.name, target.line))
                      AwayTarget.Known -> backStack.add(WhatIKnow)
                      is AwayTarget.Routine -> backStack.add(routinesKey(target))
                      AwayTarget.Home -> while (backStack.pop()) Unit
                    }
                  },
                )
              }
              entry<MedraSettings> {
                SettingsScreen(
                  onBack = { backStack.pop() },
                  onOpen = { place ->
                    when (place) {
                      SettingsPlace.Personalization -> backStack.add(Profile)
                      SettingsPlace.Models -> backStack.add(Models)
                      SettingsPlace.Connections -> backStack.add(Connections())
                      SettingsPlace.HomeAssistant -> backStack.add(HomeAssistantSettings)
                      SettingsPlace.Notifications -> backStack.add(NotificationSources)
                      SettingsPlace.Offers -> backStack.add(Offers)
                      SettingsPlace.Learning -> backStack.add(WhatIKnow)
                      // The home's look is changed on the home itself, with the panel at its foot.
                      SettingsPlace.Appearance -> { while (backStack.pop()) Unit; homeModel.openCustomize() }
                      SettingsPlace.Wallpaper -> { while (backStack.pop()) Unit; homeModel.openCustomize(dev.medra.app.ui.home.HomePanel.Wallpapers) }
                      SettingsPlace.Agents -> backStack.add(Agents)
                      SettingsPlace.Skills -> backStack.add(Skills)
                      SettingsPlace.Autonomy -> backStack.add(AutonomyPage)
                      SettingsPlace.Server -> backStack.add(Connect())
                      SettingsPlace.Features -> backStack.add(FeatureSettings)
                      SettingsPlace.PhoneControl -> backStack.add(PhoneControlPage)
                      SettingsPlace.Advanced -> backStack.add(AdvancedSettings())
                      SettingsPlace.WhatsNew -> backStack.add(WhatsNewPage(dev.medra.app.data.Updater.shared()?.installedNotes()))
                      SettingsPlace.Welcome -> backStack.add(Welcome)
                      SettingsPlace.Privacy -> backStack.add(Privacy)
                      SettingsPlace.Credits -> backStack.add(Credits)
                      SettingsPlace.Scenarios -> backStack.add(Scenarios)
                    }
                  },
                  onSetting = { backStack.add(AdvancedSettings(it)) },
                  modifier = Modifier.safeDrawingPadding(),
                  // The home's own switches head its group: each applies at once and the switch reads the kept look back.
                  home = homeLayout.layout.look.let { look ->
                    listOf(
                      dev.medra.app.ui.settings.HomeSwitch(context.getString(R.string.show_dock), look.dock, "dock", "home-switch-dock") { homeModel.setLook(look.copy(dock = it)) },
                      dev.medra.app.ui.settings.HomeSwitch(context.getString(R.string.medra_page_switch), medraPageOn, "panel-left", "home-switch-medra-page") { homeModel.setLook(look.copy(medraPage = it)) },
                    )
                  },
                )
              }
              entry<Alarms> { key -> dev.medra.app.ui.alarms.AlarmsHost(onBack = { backStack.pop() }, modifier = Modifier.safeDrawingPadding(), open = key.open) }
              entry<NotificationSources> { dev.medra.app.ui.notifications.NotificationsScreen(onBack = { backStack.pop() }, modifier = Modifier.screenInsets()) }
              entry<Offers> { dev.medra.app.ui.learning.OffersScreen(onBack = { backStack.pop() }, modifier = Modifier.screenInsets()) }
              entry<WhatIKnow> {
                dev.medra.app.ui.learning.LearningScreen(
                  onBack = { backStack.pop() },
                  onOffers = { backStack.add(Offers) },
                  // The adviser hired is talked to like any agent; one not hired yet is offered with the rest.
                  onAdviser = { hired -> backStack.add(if (hired) Chat(agent = dev.medra.app.ui.learning.ADVISER) else Offers) },
                  onNote = { backStack.add(MemoryNotePage(it)) },
                  onNotes = { backStack.add(Memory()) },
                  onPreferences = { backStack.add(Profile) },
                  onConversation = { id, agent -> backStack.add(Chat(id, agent = agent)) },
                  modifier = Modifier.safeDrawingPadding(),
                )
              }
              entry<Models> { ModelsScreen(onBack = { backStack.pop() }, modifier = Modifier.safeDrawingPadding()) }
              entry<Profile> { ProfileScreen(onBack = { backStack.pop() }, modifier = Modifier.safeDrawingPadding(), onKnown = { backStack.add(WhatIKnow) }) }
              entry<AutonomyPage> { dev.medra.app.ui.settings.AutonomyScreen(onBack = { backStack.pop() }, modifier = Modifier.screenInsets()) }
              entry<PhoneControlPage> { dev.medra.app.ui.settings.PhoneControlScreen(onBack = { backStack.pop() }, modifier = Modifier.screenInsets()) }
              entry<FeatureSettings> { dev.medra.app.ui.settings.FeaturesScreen(onBack = { backStack.pop() }, onSetting = { backStack.add(AdvancedSettings(it)) }, modifier = Modifier.screenInsets()) }
              entry<AdvancedSettings> { key -> AdvancedScreen(onBack = { backStack.pop() }, modifier = Modifier.safeDrawingPadding(), focus = key.focus) }
              entry<WhatsNewPage> { key -> WhatsNewScreen(key.installed, onBack = { backStack.pop() }, modifier = Modifier.screenInsets()) }
              entry<Welcome> {
                dev.medra.app.ui.connection.WelcomeScreen(
                  onConnect = { backStack.add(Connect()) },
                  // A request to try starts a conversation with it, in place of the welcome.
                  onTry = { say -> backStack.removeAll { it is Welcome }; backStack.add(Chat(say = say)) },
                  onDone = { backStack.removeAll { it is Welcome } },
                  modifier = Modifier.safeDrawingPadding(),
                  onShown = { dev.medra.app.ui.connection.WelcomeStore.markSeen(context) },
                )
              }
              entry<Credits> { dev.medra.app.ui.settings.CreditsScreen(onBack = { backStack.pop() }, modifier = Modifier.screenInsets()) }
              entry<Privacy> { dev.medra.app.ui.settings.PrivacyScreen(onBack = { backStack.pop() }, onLearning = { backStack.add(WhatIKnow) }, modifier = Modifier.screenInsets()) }
              entry<Connect> { key -> PairScreen(onDone = { backStack.pop() }, modifier = Modifier.safeDrawingPadding(), url = key.url, code = key.code) }
              entry<Scenarios> { ScenarioListScreen(onOpen = { backStack.add(Player(it)) }, modifier = Modifier.screenInsets()) }
              // The window already resizes for the keyboard, so only the system bars are left out here.
              entry<Conversations> { ConversationsScreen(onOpen = { id, agent -> backStack.add(Chat(id, agent = agent)) }, onNew = { backStack.add(Chat()) }, modifier = Modifier.systemBarsPadding()) }
              // One mechanism for the insets, as the Android edge-to-edge guide asks: safeDrawing already holds the keyboard, so nothing
              // else (imePadding) is added below it, or the composer would sit too high.
              entry<Chat>(metadata = mapOf(TravelMetadata to TravelChat)) { key ->
                ChatScreen(key.id, key.agent, opening = key.say, about = key.about, onExit = { backStack.pop() }, modifier = Modifier.safeDrawingPadding(), onNew = { backStack.add(Chat()) }, onConversations = { backStack.add(Conversations) }, onOpenPage = { backStack.add(it) }, incognito = key.incognito, onNewIncognito = { backStack.add(Chat(incognito = true)) }, prior = key.priorAsk?.let { ask -> key.priorAnswer?.let { ask to it } })
              }
              // A page opened by a tap goes over its conversation, with back; a page tapped inside it goes over it in turn.
              entry<GeneratedPage> { key ->
                PageScreen(
                  key,
                  onBack = { backStack.pop() },
                  onOpen = { backStack.add(it) },
                  // A tap inside a page that asks the agent closes the pages and goes to the conversation as its next message.
                  onAsk = { said ->
                    while (backStack.lastOrNull() is GeneratedPage && backStack.pop()) Unit
                    PageAsks.ask(key.conversation, said)
                  },
                  modifier = Modifier.safeDrawingPadding(),
                )
              }
              entry<Preview> { key -> OpenUiPreview(key.sample, onExit = { backStack.pop() }, modifier = Modifier.safeDrawingPadding()) }
              entry<Player> { key -> ScenarioPlayer(key.id, key.step, key.chrome, onExit = { backStack.pop() }, modifier = Modifier.safeDrawingPadding()) }
            },
        )
      }
    }
        // Medra's own bar sits at the very bottom, under the dock; it hides while the keyboard is up.
        if (barOn) {
          MedraBar(
            barSettings, canGoBack = canGoBack,
            onBack = { dispatcher?.onBackPressed() },
            onHome = { goHome(true) },
            onAllApps = openDrawer,
            modifier = Modifier.graphicsLayer { alpha = barFraction },
            onOpenApps = {
              menus.dismiss(); drawer.close(); talk = null; glance = null
              // The screen being left is pictured for its card before the cards cover it.
              if (!openAppsShown) dev.medra.app.ui.home.ScreenPictures.askAll()
              openAppsShown = !openAppsShown
            },
            onTalk = { menus.dismiss(); openAppsShown = false; glance = null; teachHold = false; talk = TalkRequest() },
            home = homeButtonState(feed.agents, feed.away),
            teachHold = teachHold,
            onConversations = { menus.dismiss(); drawer.close(); if (backStack.lastOrNull() !is Conversations) backStack.add(Conversations) },
            onAgents = { menus.dismiss(); drawer.close(); if (backStack.lastOrNull() !is Agents) backStack.add(Agents) },
            onSettings = openSettings,
            glass = homeSettings.photoGlass(homeLayout.layout.look, wallpaperShown),
          )
        }
      },
    ) { measurables, constraints ->
      val loose = constraints.copy(minWidth = 0, minHeight = 0)
      val barPlaceable = if (barOn) measurables[2].measure(loose) else null
      val barH = ((barPlaceable?.height ?: 0) * barFraction).roundToInt()
      val dockPlaceable = measurables[0].measure(loose)
      reserved = dockPlaceable.height + barH
      // Zoomed out, the pages take the dock's room on purpose, as on One UI.
      homeHeight = if (editing) 0 else homeRoom(constraints.maxHeight, dockFull, if (barShown) barPlaceable?.height ?: 0 else 0, keyboardShapes) ?: 0
      val h = screensHeight(constraints.maxHeight, reserved)
      val screens = measurables[1].measure(constraints.copy(minHeight = h, maxHeight = h))
      layout(constraints.maxWidth, constraints.maxHeight) {
        screens.place(0, 0)
        dockPlaceable.place(0, constraints.maxHeight - barH - dockPlaceable.height)
        barPlaceable?.place(0, constraints.maxHeight - barH)
      }
    }
    // The drawer of all apps covers the screens and the dock, and stops above the bar so Back and Home stay in reach.
    val barDp = with(density) { (barHeightPx * barFraction).toDp() }
    // While the drawer's keyboard is up the bar keeps its room under it, so the drawer stops at whichever is higher.
    val drawerInsets = WindowInsets(bottom = barDp).add(WindowInsets.systemBars.union(WindowInsets.displayCutout)).union(WindowInsets.safeDrawing)
    DrawerSheet(drawer, Modifier.windowInsetsPadding(drawerInsets)) {
      AppDrawer(
        apps = ready?.drawer.orEmpty(),
        settings = homeSettings,
        actions = DrawerActions(
          onOpen = { entry -> drawer.close(); entry.mini?.let { openAppFrom(it.app) } ?: context.open(entry) },
          // Held, an app shows its popup; moving the finger then drags it out of the drawer onto a page or the dock, as on One UI.
          onFound = { item ->
            drawer.close()
            (dev.medra.app.ui.home.targetOf(item) as? dev.medra.app.ui.home.PageTarget.Go)?.let { backStack.add(it.key) }
          },
          onMenu = { app, anchor ->
            val item = itemOf(app)
            showMenu(app, item, anchor, HoldPlace.Drawer)
            homeDrags.arm(item, app, DragFrom.Drawer)
          },
        ),
        sheet = drawer,
        finds = { query -> dev.medra.app.ui.home.drawerFinds(medraData, query, homeSettings.medraPage) },
      )
    }
    // The handle sits in the strip under the screens, where the system bar is, so it costs the conversation no room.
    val handleBottom = with(density) { (insetBottom.toDp() - 18.dp).coerceAtLeast(0.dp) }
    DockHandle(
      open = dockOpen,
      visible = mode.hasHandle(),
      onClick = { peeking = !peeking },
      modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = handleBottom + barDp),
    )
    // Open apps covers the screens and the dock and stops above the bar, so its three buttons stay in reach.
    OpenAppsView(
      openAppsShown, cards, homeSettings.openApps,
      OpenAppsActions(
        onOpen = { card ->
          openAppsShown = false
          when (card) {
            is OpenCard.Phone -> context.open(card.app)
            is OpenCard.MedraApp -> openAppFrom(card.id)
            is OpenCard.Chat -> if ((backStack.lastOrNull() as? Chat)?.id != card.conversation.id) backStack.add(Chat(card.conversation.id, agent = card.conversation.agentId))
            is OpenCard.AgentAtWork -> backStack.add(Chat(card.conversation, agent = card.agent.id))
          }
        },
        onDismiss = { card -> dismissCards(listOf(card)) },
        // Close all takes every card away, seen or not, and goes back to the home, as the S21 does.
        onDismissAll = { all -> dismissCards(all); goHome(true) },
        onClose = { openAppsShown = false },
        onAllowRecent = if (usageAllowed) null else ({
          (dev.medra.app.learning.Permissions.next(context, dev.medra.app.learning.PhonePermission.UsageAccess) as? dev.medra.app.learning.Ask.Screen)?.let { ask ->
            runCatching { context.startActivity(ask.intent) }.recoverCatching { context.startActivity(ask.fallback) }
          }
          Unit
        }),
      ),
      homeLayout.layout.look,
      Modifier.padding(bottom = barDp),
      pictures = pictures,
    )
    // The menu held open at an app's icon sits over the home, the dock and the drawer.
    AnchoredMenuLayer(menus)
    // The chat over the current screen, from holding Home or from Ask Medra on a selection: it rises over everything but
    // Medra's bar, and its expand button opens the same conversation full screen.
    TalkOverlay(
      talk, talkChats, barSettings,
      onExpand = { id -> talk = null; backStack.add(Chat(id)) },
      onClose = { talk = null },
      // It stops above whichever is higher, its own keyboard or the bar that keeps its room under it.
      modifier = Modifier.windowInsetsPadding(WindowInsets(bottom = barDp).union(keyboardInsets().only(WindowInsetsSides.Bottom))),
    )
    // The glance at a selection or a tapped word, in place under the text.
    GlanceHost(
      glance, selectionSettings, onClose = { glance = null }, onAsk = { said -> glance = null; backStack.add(Chat(say = said)) },
      // Expanded, the explanation goes on as a conversation full screen: the glance is what came before it.
      onExpand = { asked, said ->
        glance = null
        val word = asked.text.trim().take(selectionSettings.glanceTitleChars)
        backStack.add(Chat(say = context.getString(R.string.glance_continue, word), priorAsk = context.getString(R.string.glance_prior, word, asked.context.orEmpty().take(selectionSettings.contextChars)), priorAnswer = said.ifBlank { null }))
      },
    )
    // Messages that arrive and go sit over everything, at the edge the settings choose.
    Toaster(toasts, toastSettings, Modifier.align(if (toastSettings.position == ToastPosition.Top) Alignment.TopCenter else Alignment.BottomCenter))
    // What was just deleted or changed, with Undo while its time lasts (ui/actions/Removals.kt).
    dev.medra.app.ui.actions.UndoToasts(toasts)
  }
  }
  }
}
