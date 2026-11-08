package dev.medra.app.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.medra.app.data.Agent
import dev.medra.app.data.AppEntry
import dev.medra.app.data.AppsRepository
import dev.medra.app.data.Conversation
import dev.medra.app.data.MedraApp
import dev.medra.app.data.MiniFace
import dev.medra.app.data.AwayBlock
import dev.medra.app.data.MedraWidget
import dev.medra.app.data.WidgetsList
import dev.medra.app.data.WidgetsSource
import dev.medra.app.data.AwayEntry
import dev.medra.app.settings.HomeSettings
import dev.medra.app.data.byLabel
import dev.medra.app.ui.apps.AppChange
import dev.medra.app.ui.apps.AppChangeKind
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * What Medra's own blocks show: the agents (null until the backend answered once), the latest conversations, and what
 * agents did in the background since the person last looked, in the server's order (services/src/medra/wake/away.py).
 */
data class HomeFeed(
  val agents: List<Agent>? = null,
  val recent: List<Conversation> = emptyList(),
  val away: List<AwayEntry> = emptyList(),
  /** One thing Medra can add (`GET /offers`), shown gently at the end of the "while you were away" block; null when there is none. */
  val offer: dev.medra.app.data.AddOffer? = null,
)

/**
 * The home: the apps installed, where the person put things, how the home looks, and the edit mode. The layout is kept in
 * [store] after every change, and brought up to date with what is installed when the home starts and whenever an app comes or
 * goes.
 */
class HomeViewModel(
  private val apps: AppsRepository,
  val settings: HomeSettings = HomeSettings(),
  private val store: HomeStore = NoHomeStore,
  private val io: CoroutineDispatcher = Dispatchers.IO,
  /** Where the work runs; the view model's own scope unless a test gives its own. */
  private val ownScope: CoroutineScope? = null,
  /** The Medra apps the backend has, or null when it cannot be reached. Without it the home holds installed apps only. */
  private val minis: (suspend () -> List<MedraApp>?)? = null,
  /** Takes the picture of a generic piece off the phone once no piece on the home uses it. */
  private val dropFile: (String) -> Unit = {},
  /** The widgets the home hosts: which ids the system still knows, and giving one back when it leaves the home. */
  private val widgets: HostedWidgets = NoHostedWidgets,
  /** Fires when the server can be reached again: the Medra apps and the agents are read again then. */
  private val recovered: Flow<Unit> = emptyFlow(),
  /** The person's agents, for the Agents block; null when the backend cannot be reached. */
  private val agents: (suspend () -> List<Agent>?)? = null,
  /** The conversations kept on the phone, newest first, for the Recent block. */
  private val conversations: (suspend () -> List<Conversation>)? = null,
  /** A new key for a folder or a stack. */
  private val newKey: () -> String = { java.util.UUID.randomUUID().toString().take(8) },
  /** What the phone says changed about the apps agents make ([dev.medra.app.ui.apps.AppChanges]): each one is followed. */
  private val appChanges: Flow<AppChange> = emptyFlow(),
  /** What agents did since the person last looked (`GET /away`), for the "while you were away" block; null when the backend cannot be reached. */
  private val away: (suspend () -> AwayBlock?)? = null,
  /** Tells the server the person saw these entries, or opened this conversation (`POST /away/seen`). */
  private val awaySeen: suspend (List<String>, String?) -> Unit = { _, _ -> },
  /** The first thing Medra offers to add, or null (none, or the backend cannot be reached). */
  private val offer: (suspend () -> dev.medra.app.data.AddOffer?)? = null,
  /** Medra's widgets (`GET /widgets`): every piece of the home is one of them. Null leaves the home as it is. */
  private val pieces: WidgetsSource? = null,
  /** Which of Medra's widgets a system-hosted widget on the home now is, when Medra draws it itself (see [movedToWidgets]). */
  private val systemPiece: (HomeItem.Widget, WidgetsList) -> HomeItem.Piece? = { _, _ -> null },
  /** Reads the dock's icons into memory while the installed apps are listed, so they are there when the home first draws. */
  private val warm: suspend (HomeLayout) -> Unit = {},
) : ViewModel() {
  private val scope: CoroutineScope get() = ownScope ?: viewModelScope

  private val state = MutableStateFlow<HomeUiState>(HomeUiState.Loading)
  val uiState: StateFlow<HomeUiState> = state.asStateFlow()

  private val editingState = MutableStateFlow(false)
  /** Whether the pages are zoomed out (held background, as on One UI), with Wallpapers, Widgets and Settings under them. */
  val editing: StateFlow<Boolean> = editingState.asStateFlow()

  private val selectedState = MutableStateFlow<String?>(null)
  /** The widget or block that was held, whose resize handles show round it until a tap elsewhere or Back. */
  val selected: StateFlow<String?> = selectedState.asStateFlow()

  private val selectingState = MutableStateFlow<Set<String>?>(null)
  /** One UI's Select: the icons chosen, or null when no choosing is going on. */
  val selecting: StateFlow<Set<String>?> = selectingState.asStateFlow()

  private val folderAsks = Channel<String>(Channel.CONFLATED)
  /** A folder to open over the home (one in the dock is opened from there). */
  val folderRequests: Flow<String> = folderAsks.receiveAsFlow()

  fun openFolder(id: String) { folderAsks.trySend(id) }

  /** Starts choosing with [id] chosen, as Select in an icon's popup does. */
  fun startSelecting(id: String) { editingState.value = false; selectedState.value = null; selectingState.value = setOf(id) }

  fun toggleSelected(id: String) { selectingState.value = selectingState.value?.let { if (id in it) it - id else it + id } }

  fun stopSelecting() { selectingState.value = null }

  /** Makes a folder of the chosen icons, at the first one's place, and stops choosing. */
  fun groupSelected() {
    val ids = selectingState.value ?: return
    change { group(ids.toList(), newKey()) }
    selectingState.value = null
  }

  /** Takes the chosen icons off the home (installed apps stay in the drawer) and stops choosing. */
  fun removeSelected() {
    val ids = selectingState.value ?: return
    change { ids.fold(this) { l, id -> l.remove(id) } }
    selectingState.value = null
  }

  private val feedState = MutableStateFlow(HomeFeed())
  val feed: StateFlow<HomeFeed> = feedState.asStateFlow()

  private val reveals = Channel<Int>(Channel.CONFLATED)

  /** Which page of the home to show. */
  val revealPage: Flow<Int> = reveals.receiveAsFlow()

  private var installed: List<AppEntry> = emptyList()
  private var layout: HomeLayout? = null
  /** The Medra apps as the backend last listed them; null until it has answered once. */
  private var miniList: List<MedraApp>? = null
  /** The apps deleted from their icon's menu whose Undo is still offered: they are drawn nowhere until it is over. */
  private var going: Set<String> = emptySet()
  /** Apps deleted since the phone started: their widgets go once the server's list no longer has them ([retirePieces]). */
  private var deletedApps: Set<String> = emptySet()

  private val editor = dev.medra.app.phone.HomeEditor { change ->
    withContext(Dispatchers.Main) {
      val l = layout ?: return@withContext null
      val next = change(l)
      if (next != l) update(next)
      layout
    }
  }

  override fun onCleared() { dev.medra.app.phone.HomeActions.detach(editor); super.onCleared() }

  init {
    dev.medra.app.phone.HomeActions.attach(editor)
    refresh()
    scope.launch { apps.changes().collect { refresh() } }
    scope.launch { recovered.collect { refreshMinis(); refreshFeed(); refreshPieces() } }
    scope.launch { appChanges.collect(::follow) }
  }

  /**
   * Follows one change to the apps agents make, whatever made it (a conversation, an app's page, a widget, the server's
   * list): a deleted app leaves the home at once, and the list is read again so a new app reaches the home, Add and the
   * drawer, and a changed one its name, icon and paused state. A deleted app stays among the seen until the server's list
   * no longer has it ([seeMinis]), so a list read a moment too early does not put it back. Its widgets on the home go only
   * when the server's list of widgets no longer has them ([refreshPieces]): a widget with no app is in no list of apps, so
   * the list of apps never decides about one.
   */
  fun follow(what: AppChange) {
    if (what.kind == AppChangeKind.Made) deletedApps = deletedApps - what.id
    if (what.deleted) { going = going - what.id; deletedApps = deletedApps + what.id; change { remove(miniHomeId(what.id)) } }
    refreshMinis()
    refreshPieces()
  }

  /** Reads what is installed again and puts the layout in line with it. */
  fun refresh() {
    scope.launch {
      try {
        val stored = layout ?: withContext(io) { store.load() }
        // The dock's icons are read in the time the list of apps takes (the slow part of a cold start), not after the home draws.
        val now = coroutineScope {
          val warmed = stored?.let { l -> async(io) { runCatching { warm(l) } } }
          withContext(io) { apps.launchable() }.also { warmed?.await() }
        }
        val alive = withContext(io) { widgets.alive() }
        // Taken again after the waits: an edit the person made meanwhile is the home to bring up to date, never the copy from before it.
        val saved = layout ?: stored
        val read = if (saved == null) firstRun(now, settings) else reconcile(saved.fitGrid(settings.appColumns, settings.pageRows), now, miniList, alive, settings.placeNewMedraApps)
        installed = now
        // Widgets already read (an earlier read that came before the home was laid out) are applied now, not left waiting.
        val next = widgetListState.value?.let { read.withPieces(it) } ?: read
        update(next, save = next != saved)
        offerAway()
        refreshMinis()
        refreshPieces()
      } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
      } catch (e: Throwable) {
        if (state.value is HomeUiState.Loading) state.value = HomeUiState.Error(e)
      }
    }
    refreshFeed()
  }

  /**
   * Reads the Medra apps again, apart from the installed ones so a backend that is slow to answer never holds the home
   * back: a deleted one leaves the home and the others take their latest name, icon and paused state.
   */
  fun refreshMinis() {
    val source = minis ?: return
    scope.launch {
      val fetched = withContext(io) { runCatching { source() }.getOrNull() } ?: return@launch
      miniList = fetched
      if (layout == null) return@launch
      val alive = withContext(io) { widgets.alive() }
      // The layout as it is after that wait, so an edit made meanwhile is not undone by one built from the layout before it.
      val l = layout ?: return@launch
      val next = reconcile(l, installed, fetched, alive, settings.placeNewMedraApps)
      if (next != l) update(next) else publish()
    }
  }

  /** Reads the agents and the latest conversations again, for the blocks that show them. */
  fun refreshFeed() {
    agents?.let { source ->
      scope.launch {
        val list = withContext(io) { runCatching { source() }.getOrNull() } ?: return@launch
        feedState.value = feedState.value.copy(agents = list)
      }
    }
    conversations?.let { source ->
      scope.launch {
        val list = withContext(io) { runCatching { source() }.getOrDefault(emptyList()) }
        feedState.value = feedState.value.copy(recent = list.take(settings.recentCount.coerceAtLeast(0)))
      }
    }
    away?.let { source ->
      scope.launch {
        val block = withContext(io) { runCatching { source() }.getOrNull() } ?: return@launch
        feedState.value = feedState.value.copy(away = block.entries.take(settings.awayCount.coerceAtLeast(0)))
        offerAway()
      }
    }
    offer?.let { source ->
      scope.launch {
        val found = withContext(io) { runCatching { source() }.getOrNull() }
        feedState.value = feedState.value.copy(offer = found)
        offerAway()
      }
    }
  }

  /** The person said Not now to the home's offer: it leaves the block at once. */
  fun dropOffer() {
    feedState.value = feedState.value.copy(offer = null)
  }

  /** The entries of the "while you were away" block that are on screen now, as the block drew them. */
  private var awayShown: Set<String> = emptySet()

  fun showingAway(ids: List<String>) {
    awayShown = ids.toSet()
  }

  /**
   * The person left the home with the block on screen: what it showed is seen, so it clears, and stays in the wake log.
   * What waits for their answer stays. Off with [HomeSettings.awayClearOnLeave].
   */
  fun leftHome() {
    if (!settings.awayClearOnLeave) return
    val ids = seenOnLeave(feedState.value.away.filter { it.id in awayShown })
    if (ids.isEmpty()) return
    scope.launch { withContext(io) { runCatching { awaySeen(ids, null) } } }
  }

  /** The person opened an entry: it is seen, and what happened in its conversation until now. It leaves the block at once. */
  fun openedAway(entry: AwayEntry) {
    val (ids, conversation) = seenOnOpen(entry)
    if (ids.isNotEmpty()) feedState.value = feedState.value.copy(away = feedState.value.away.filterNot { it.id in ids })
    scope.launch { withContext(io) { runCatching { awaySeen(ids, conversation) } } }
  }

  /** A conversation was open: what happened in it until now is seen. */
  fun sawConversation(conversation: String) {
    scope.launch { withContext(io) { runCatching { awaySeen(emptyList(), conversation) } } }
  }

  /** A home made before the "while you were away" block existed is given it the first time a routine has done something. */
  private fun offerAway() {
    if (feedState.value.away.isEmpty() && feedState.value.offer == null) return
    val span = settings.blockSize[BlockKind.Away]
    change { offerBlock(BlockKind.Away, (span?.columns ?: columns) to (span?.rows ?: 1)) }
  }

  private fun update(next: HomeLayout, save: Boolean = true) {
    // A widget that left the home gives its id back to the system, which stops drawing it.
    layout?.widgetsGoneIn(next)?.forEach { runCatching { widgets.release(it.widgetId) } }
    layout = next
    SharedLook.set(next.look)
    publish()
    if (save) unsaved = false
    if (save) scope.launch { withContext(io) { runCatching { store.save(next) } } }
  }

  private fun publish() {
    val l = layout ?: return
    // An app being deleted with Undo is not drawn anywhere, and comes back where it was if Undo is tapped.
    val listed = miniList?.filterNot { it.id in going }
    val entries = miniEntries(l, listed).filterValues { e -> e.mini?.app !in going }
    state.value =
      if (!settings.showApps) HomeUiState.Ready(emptyList(), HomeModel(HomeLayout(look = l.look), emptyMap()), drawer = drawerApps(emptyList(), listed))
      else HomeUiState.Ready(installed, HomeModel(l, installed.associateBy { it.packageName } + entries), listed.orEmpty(), drawerApps(installed, listed))
  }

  /**
   * Hides app [app] from the home, the dock and the drawer while its deletion can still be undone, or shows it again where
   * it was. Once it is gone for good the home follows its deletion as for any other ([follow]).
   */
  fun hideApp(app: String, hidden: Boolean) {
    going = if (hidden) going + app else going - app
    publish()
  }

  /** A layout that was shown and not written yet (a look while a slider moved). */
  private var unsaved = false

  private fun change(save: Boolean = true, f: HomeLayout.() -> HomeLayout) {
    val l = layout ?: return
    val next = l.f()
    if (next != l || (save && unsaved)) {
      if (!save) unsaved = true
      update(next, save)
    }
  }

  fun setEditing(on: Boolean) {
    editingState.value = on
    if (!on) selectedState.value = null
  }

  fun select(id: String?) { selectedState.value = id }

  /** Moves an item so its top left is at [row], [col] of [page]; what is there steps aside, or nothing moves when there is no room. */
  fun moveTo(id: String, page: Int, row: Int, col: Int) = change { moveTo(id, page, row, col) }

  /** One cell up, down, left or right (TalkBack's move actions). */
  fun nudge(id: String, dRow: Int, dCol: Int) = change { nudge(id, dRow, dCol) }

  fun resize(id: String, columns: Int, rows: Int) = change { resize(id, columns, rows, settings::sizes, { item, w, h -> settings.fitSize(item, w, h) }) }

  /** Drops one item on another: a folder of two icons, an icon into a folder, or a stack of widgets. */
  fun merge(draggedId: String, ontoId: String) = change { merge(draggedId, ontoId, newKey()) }

  fun removeFromHome(id: String) {
    val before = layout?.allItems().orEmpty()
    change { remove(id) }
    val after = layout?.allItems().orEmpty().mapNotNull { (it as? HomeItem.Generic)?.values?.get("file") }.toSet()
    before.mapNotNull { (it as? HomeItem.Generic)?.values?.get("file") }.filter { it !in after }.forEach(dropFile)
    if (selectedState.value == id) selectedState.value = null
  }

  fun takeOutOfFolder(folderId: String, appId: String) = change { takeOutOfFolder(folderId, appId) }

  fun takeOutOfStack(stackId: String, widgetId: String) = change { takeOutOfStack(stackId, widgetId) }

  fun takeOutOfGroup(groupId: String, pieceId: String) = change { takeOutOfGroup(groupId, pieceId) }

  fun showInGroup(groupId: String, index: Int) = change { showInGroup(groupId, index) }

  fun showInStack(stackId: String, index: Int) = change { showInStack(stackId, index) }

  fun setRotate(stackId: String, on: Boolean) = change { setRotate(stackId, on) }

  fun renameFolder(folderId: String, name: String) = change { renameFolder(folderId, name) }

  fun toDock(id: String, at: Int? = null) = change { toDock(id, settings.dockSize, at) }

  /** Something dragged onto the dock from the drawer: it may be on no page yet. */
  fun toDockItem(item: HomeItem, at: Int? = null) = change { toDockItem(item, settings.dockSize, at) }

  fun moveInDock(id: String, to: Int) = change { moveInDock(id, to) }

  fun fromDock(id: String) = change { fromDock(id) }

  /** A dock item dragged out onto a cell of a page. */
  fun fromDockTo(id: String, page: Int, row: Int, col: Int) = change { fromDockTo(id, page, row, col) }

  /**
   * Something dragged in from outside the pages (the drawer, an app's popup) and let go over a cell: it goes there, through
   * the one way anything is added ([addItem]), and joins [onto] when it was held over an icon or a widget long enough.
   */
  fun dropIn(item: HomeItem, page: Int, row: Int, col: Int, onto: String? = null): Boolean {
    val l = layout ?: return false
    val added = l.addItem(item, page, row to col)
    if (!added.placed) return false
    update(if (onto != null && canMerge(item, l.find(onto)?.item ?: item)) added.layout.merge(item.id, onto, newKey()) else added.layout)
    reveal(item.id)
    return true
  }

  /** Pins one of an app's shortcuts on the home, at the first free place from [page] on. */
  fun addShortcut(shortcut: HomeItem.Shortcut, page: Int = 0) {
    change { addItem(shortcut, page).layout }
    reveal(shortcut.id)
  }

  /** The shortcuts the home keeps for [packageName], so the system is told which ones are pinned. */
  fun pinnedShortcuts(packageName: String): List<String> = layout?.allItems()?.filterIsInstance<HomeItem.Shortcut>()?.filter { it.packageName == packageName }?.map { it.shortcutId }.orEmpty()

  /** A handle on any edge of a widget or block: its new place and size together. */
  fun resizeTo(id: String, row: Int, col: Int, columns: Int, rows: Int) = change { resizeTo(id, row, col, columns, rows, settings::sizes) }

  fun addPage() = change { addPage() }

  fun removePage(index: Int) = change { removePage(index) }

  fun movePage(from: Int, to: Int) = change { movePage(from, to) }

  /** Changes how the home looks: icons, labels, wallpaper. */
  /** A new look; with [save] off it only shows (a slider still moving), and the last one is kept when it is let go. */
  fun setLook(look: HomeLook, save: Boolean = true) = change(save) { copy(look = look) }

  /** Puts an app from the drawer on the home, from [page] on, and shows the page it landed on. A Medra app goes as one. */
  fun addToHome(id: String, page: Int = 0) {
    if (isMiniHomeId(id)) {
      miniList?.firstOrNull { miniHomeId(it.id) == id }?.let { addMiniApp(it, page) }
      return
    }
    change { addToHome(id, page) }
    reveal(id)
  }

  /** Back to the first page. */
  fun showToday() {
    reveals.trySend(0)
  }

  private val customizeAsks = Channel<HomePanel>(Channel.CONFLATED)

  /** Fires with the panel that should open over the home (asked from the home's group of Medra's settings). */
  val customizeRequests: Flow<HomePanel> = customizeAsks.receiveAsFlow()

  fun openCustomize(panel: HomePanel = HomePanel.Settings) {
    setEditing(true)
    customizeAsks.trySend(panel)
  }

  private fun reveal(id: String) {
    layout?.pageOf(id)?.takeIf { it >= 0 }?.let { reveals.trySend(it) }
  }

  /** Whether the app is on the home, on a page, in a folder or in the dock. */
  fun isOnHome(id: String): Boolean = layout?.placed()?.contains(id) == true

  /** Puts a Medra app on the home, like an installed app, and shows the page it landed on. */
  fun addMiniApp(app: MedraApp, page: Int = 0) {
    change { addMiniApp(app, page) }
    reveal(miniHomeId(app.id))
  }

  /** Takes a Medra app off the home. The app stays, in Agents & apps. */
  fun removeMiniApp(app: String) = removeFromHome(miniHomeId(app))

  /** Puts a widget the system has bound on the home, on the first page with room from [page] on, and shows that page. */
  fun addWidget(widget: HomeItem.Widget, page: Int = 0) {
    change { addWidget(widget, page) }
    reveal(widget.id)
  }

  /** Puts one of Medra's blocks back on the home, at its usual size. */
  fun addBlock(kind: BlockKind, page: Int = 0) {
    val span = settings.blockSize[kind]
    change { addBlock(kind, (span?.columns ?: columns) to (span?.rows ?: 1), page) }
    reveal(blockHomeId(kind))
  }

  fun isMiniOnHome(app: String): Boolean = isOnHome(miniHomeId(app))

  private val widgetListState = MutableStateFlow<WidgetsList?>(null)
  /** Medra's widgets as the server last listed them (`GET /widgets`), kept while it cannot be reached; null until read. */
  val widgetList: StateFlow<WidgetsList?> = widgetListState.asStateFlow()

  /**
   * Reads Medra's widgets again. The first time a home with blocks hears which widget each block became, they are moved in
   * place ([movedToWidgets]; the file before it is kept as `layout.v2.json`), and from then on a widget the server no
   * longer has leaves the home.
   */
  fun refreshPieces() {
    val source = pieces ?: return
    scope.launch {
      val list = withContext(io) { runCatching { source.list() }.getOrNull() } ?: return@launch
      change { withPieces(list) }
      // A widget the home still holds that this read left out (its app could not be read just then) keeps the row it had, so
      // its background and tap do not fall back to the defaults for a moment.
      val held = layout?.pieces()?.mapTo(HashSet()) { it.key }.orEmpty()
      val before = widgetListState.value?.widgets.orEmpty().filter { it.key in held && it.key !in list.keys }
      widgetListState.value = if (before.isEmpty()) list else list.copy(widgets = list.widgets + before)
    }
  }

  /**
   * [this] with the blocks moved to [list]'s widgets (once) and the widgets the server no longer has taken off. Nothing
   * here reconciles the apps and nothing is put back: a read of the widgets never changes the dock or where an app is,
   * and never returns what the person took off.
   */
  private fun HomeLayout.withPieces(list: WidgetsList): HomeLayout =
    movedToWidgets(list.home, list.removed) { w -> systemPiece(w, list) }.retirePieces(list, deletedApps)

  /** Puts one of Medra's widgets on the home at its size, on the first page with room from [page] on, and shows it. */
  /** Puts a generic piece (an image) on [page]; [values] are what its kind reads. */
  fun addGeneric(kind: String, values: Map<String, String>, page: Int = 0) {
    val piece = HomeItem.Generic(kind, newKey(), values)
    change { addItem(piece, page, size = GenericPieces.size(kind)).layout }
    reveal(piece.id)
  }

  /** Changes a generic piece's values; a picture it no longer uses goes off the phone. */
  fun updateGeneric(id: String, values: Map<String, String>) {
    val before = layout?.allItems().orEmpty().mapNotNull { (it as? HomeItem.Generic)?.values?.get("file") }
    change { updateGeneric(id, values) }
    val after = layout?.allItems().orEmpty().mapNotNull { (it as? HomeItem.Generic)?.values?.get("file") }.toSet()
    before.filter { it !in after }.distinct().forEach(dropFile)
  }

  fun addPiece(widget: MedraWidget, page: Int = 0) {
    val piece = HomeItem.Piece(widget.app, widget.id)
    change { addItem(piece, page, size = widget.columns to widget.rows).layout }
    reveal(piece.id)
  }

  /**
   * Gives one of Medra's widgets a background or none, each widget its own (the weather's background is its sky), then
   * reads the widgets again, so what shows is what the server keeps: the widget's part hears it with its context.
   */
  fun setPieceBackground(piece: HomeItem.Piece, on: Boolean) {
    val source = pieces ?: return
    scope.launch {
      val done = withContext(io) { runCatching { source.setBackground(piece.app, piece.widget, on) }.getOrDefault(false) }
      if (!done) return@launch
      refreshPieces()
    }
  }

  /** The widgets of Medra's [app] that are on the home now, by their keys. */
  fun piecesOf(app: String): List<HomeItem.Piece> = layout?.pieces()?.filter { it.app == app }.orEmpty()
}

/** The widgets the home hosts, as the system knows them. */
interface HostedWidgets {
  /** The ids the system still has for the home, or null when it cannot tell (nothing is taken off then). */
  fun alive(): Set<Int>?

  /** Gives an id back: the widget is no longer drawn anywhere. */
  fun release(widgetId: Int)
}

object NoHostedWidgets : HostedWidgets {
  override fun alive(): Set<Int>? = null

  override fun release(widgetId: Int) = Unit
}

/** What the home draws for each Medra app on it: its name and icon as kept, and whether the backend says it is paused. */
internal fun miniEntries(layout: HomeLayout, minis: List<MedraApp>?): Map<String, AppEntry> {
  val paused = minis.orEmpty().filter { it.paused }.mapTo(HashSet()) { it.id }
  val hues = minis.orEmpty().associate { it.id to it.hue }
  return layout.miniApps().associate { it.id to AppEntry(it.name, it.id, MiniFace(it.app, it.icon, paused = it.app in paused, hue = hues[it.app])) }
}

/** A Medra app as an entry of a list of apps (the drawer, the Add sheet, the apps block), opened by its id. */
fun MedraApp.entry(): AppEntry = AppEntry(name, miniHomeId(id), MiniFace(id, icon, paused = paused, hue = hue))

/**
 * What the drawer lists: the installed apps and the apps agents made, together in one alphabetical list, since an app an
 * agent made is an app like any other. Null [minis] (the server not reached yet) lists the installed ones.
 */
fun drawerApps(installed: List<AppEntry>, minis: List<MedraApp>?): List<AppEntry> =
  (installed + minis.orEmpty().map { it.entry() }).sortedWith(byLabel)

/** The layout and the apps it names, so the screen can draw what the ids stand for. */
data class HomeModel(val layout: HomeLayout, val entries: Map<String, AppEntry>) {
  fun dock(): List<AppEntry> = layout.dock.mapNotNull { entries[it] }
}

/**
 * Whether the home is drawn yet: once its saved layout is read (or could not be, which shows what there is), never while it
 * is loading, so it never shows an empty stand-in that then fills in.
 */
fun homeShows(state: HomeUiState): Boolean = state !is HomeUiState.Loading

sealed interface HomeUiState {
  data object Loading : HomeUiState

  data class Error(val throwable: Throwable) : HomeUiState

  /**
   * [apps] is every installed app that can be opened, in alphabetical order. [minis] are the Medra apps, for the edit mode to
   * add. [drawer] is both together, for the drawer ([drawerApps]).
   */
  data class Ready(val apps: List<AppEntry>, val home: HomeModel, val minis: List<MedraApp> = emptyList(), val drawer: List<AppEntry> = apps) : HomeUiState
}
