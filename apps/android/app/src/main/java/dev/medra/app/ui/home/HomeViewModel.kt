package dev.medra.app.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.medra.app.data.AppEntry
import dev.medra.app.data.AppsRepository
import dev.medra.app.data.MedraApp
import dev.medra.app.data.MiniFace
import dev.medra.app.settings.HomeSettings
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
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
 * The home: the apps installed, where the person put them, and the edit mode. The layout is kept in [store] after every
 * change, and brought up to date with what is installed when the home starts and whenever an app comes or goes.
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
  /** The widgets the home hosts: which ids the system still knows, and giving one back when it leaves the home. */
  private val widgets: HostedWidgets = NoHostedWidgets,
  /** Fires when the server can be reached again: the Medra apps are read again then. */
  private val recovered: Flow<Unit> = emptyFlow(),
) : ViewModel() {
  private val scope: CoroutineScope get() = ownScope ?: viewModelScope

  private val state = MutableStateFlow<HomeUiState>(HomeUiState.Loading)
  val uiState: StateFlow<HomeUiState> = state.asStateFlow()

  private val editingState = MutableStateFlow(false)
  val editing: StateFlow<Boolean> = editingState.asStateFlow()

  private val selectedState = MutableStateFlow<String?>(null)
  val selected: StateFlow<String?> = selectedState.asStateFlow()

  private val reveals = Channel<Int>(Channel.CONFLATED)

  /** Which page of the pager to show: 0 is Today, 1 the first page of apps. */
  val revealPage: Flow<Int> = reveals.receiveAsFlow()

  private var installed: List<AppEntry> = emptyList()
  private var layout: HomeLayout? = null
  /** The Medra apps as the backend last listed them; null until it has answered once. */
  private var miniList: List<MedraApp>? = null
  private val capacity get() = settings.pageCapacity

  init {
    refresh()
    scope.launch { apps.changes().collect { refresh() } }
    scope.launch { recovered.collect { refreshMinis() } }
  }

  /** Reads what is installed again and puts the layout in line with it. */
  fun refresh() {
    scope.launch {
      try {
        val now = withContext(io) { apps.launchable() }
        val saved = layout ?: withContext(io) { store.load() }
        val alive = withContext(io) { widgets.alive() }
        val next = if (saved == null) firstRun(now, settings) else reconcile(saved.copy(columns = settings.appColumns), now, capacity, miniList, alive)
        installed = now
        update(next, save = next != saved)
        refreshMinis()
      } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
      } catch (e: Throwable) {
        if (state.value is HomeUiState.Loading) state.value = HomeUiState.Error(e)
      }
    }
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
      val l = layout ?: return@launch
      val next = reconcile(l, installed, capacity, fetched, withContext(io) { widgets.alive() })
      if (next != l) update(next) else publish()
    }
  }

  private fun update(next: HomeLayout, save: Boolean = true) {
    // A widget that left the home gives its id back to the system, which stops drawing it.
    layout?.widgetsGoneIn(next)?.forEach { runCatching { widgets.release(it.widgetId) } }
    layout = next
    publish()
    if (save) scope.launch { withContext(io) { runCatching { store.save(next) } } }
  }

  private fun publish() {
    val l = layout ?: return
    state.value =
      if (!settings.showApps) HomeUiState.Ready(emptyList(), HomeModel(HomeLayout(), emptyMap()))
      else HomeUiState.Ready(installed, HomeModel(l, installed.associateBy { it.packageName } + miniEntries(l, miniList)), miniList.orEmpty())
  }

  private fun change(f: HomeLayout.() -> HomeLayout) {
    val l = layout ?: return
    val next = l.f()
    if (next != l) update(next)
  }

  fun setEditing(on: Boolean) {
    editingState.value = on
    if (!on) selectedState.value = null
  }

  fun select(id: String?) { selectedState.value = id }

  fun move(id: String, page: Int, index: Int) = change { move(id, page, index, capacity) }

  fun shift(id: String, delta: Int) = change { shift(id, delta, capacity) }

  fun removeFromHome(id: String) {
    change { removeFromHome(id, capacity) }
    if (selectedState.value == id) selectedState.value = null
  }

  fun toDock(id: String) = change { toDock(id, settings.dockSize, capacity) }

  fun fromDock(id: String) = change { fromDock(id, capacity) }

  /** Puts an app from the drawer on the home, and shows the page it landed on. */
  fun addToHome(id: String) {
    change { addToHome(id, capacity) }
    layout?.pageOf(id)?.takeIf { it >= 0 }?.let { reveals.trySend(it + 1) }
  }

  /** Back to the Today page. */
  fun showToday() {
    reveals.trySend(0)
  }

  /** Whether the app is on the home, on a page or in the dock. */
  fun isOnHome(id: String): Boolean = layout?.placed()?.contains(id) == true

  /** Puts a Medra app on the home, like an installed app, and shows the page it landed on. */
  fun addMiniApp(app: MedraApp) {
    change { addMiniApp(app, capacity) }
    layout?.pageOf(miniHomeId(app.id))?.takeIf { it >= 0 }?.let { reveals.trySend(it + 1) }
  }

  /** Takes a Medra app off the home. The app stays, in Agents & apps. */
  fun removeMiniApp(app: String) = removeFromHome(miniHomeId(app))

  /** Puts a widget the system has bound on the home, and shows the page it landed on. */
  fun addWidget(widget: HomeItem.Widget) {
    change { addWidget(widget, capacity) }
    layout?.pageOf(widget.id)?.takeIf { it >= 0 }?.let { reveals.trySend(it + 1) }
  }

  fun isMiniOnHome(app: String): Boolean = isOnHome(miniHomeId(app))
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
  return layout.miniApps().associate { it.id to AppEntry(it.name, it.id, MiniFace(it.app, it.icon, paused = it.app in paused)) }
}

/** The layout and the apps it names, so the screen can draw what the ids stand for. */
data class HomeModel(val layout: HomeLayout, val entries: Map<String, AppEntry>) {
  fun pages(): List<List<AppEntry>> = layout.pages.map { page -> page.mapNotNull { entries[it.id] } }

  fun dock(): List<AppEntry> = layout.dock.mapNotNull { entries[it] }
}

sealed interface HomeUiState {
  data object Loading : HomeUiState

  data class Error(val throwable: Throwable) : HomeUiState

  /** [apps] is every app that can be opened, in alphabetical order, for the drawer. [minis] are the Medra apps, for the edit mode to add. */
  data class Ready(val apps: List<AppEntry>, val home: HomeModel, val minis: List<MedraApp> = emptyList()) : HomeUiState
}
