package dev.medra.app.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.medra.app.data.AppEntry
import dev.medra.app.data.AppsRepository
import dev.medra.app.settings.HomeSettings
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
  private val capacity get() = settings.pageCapacity

  init {
    refresh()
    scope.launch { apps.changes().collect { refresh() } }
  }

  /** Reads what is installed again and puts the layout in line with it. */
  fun refresh() {
    scope.launch {
      try {
        val now = withContext(io) { apps.launchable() }
        val saved = layout ?: withContext(io) { store.load() }
        val next = if (saved == null) firstRun(now, settings) else reconcile(saved, now, capacity)
        installed = now
        update(next, save = next != saved)
      } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
      } catch (e: Throwable) {
        if (state.value is HomeUiState.Loading) state.value = HomeUiState.Error(e)
      }
    }
  }

  private fun update(next: HomeLayout, save: Boolean = true) {
    layout = next
    publish()
    if (save) scope.launch { withContext(io) { runCatching { store.save(next) } } }
  }

  private fun publish() {
    val l = layout ?: return
    state.value =
      if (!settings.showApps) HomeUiState.Ready(emptyList(), HomeModel(HomeLayout(), emptyMap()))
      else HomeUiState.Ready(installed, HomeModel(l, installed.associateBy { it.packageName }))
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
}

/** The layout and the apps it names, so the screen can draw what the ids stand for. */
data class HomeModel(val layout: HomeLayout, val entries: Map<String, AppEntry>) {
  fun pages(): List<List<AppEntry>> = layout.pages.map { page -> page.mapNotNull { entries[it.id] } }

  fun dock(): List<AppEntry> = layout.dock.mapNotNull { entries[it] }
}

sealed interface HomeUiState {
  data object Loading : HomeUiState

  data class Error(val throwable: Throwable) : HomeUiState

  /** [apps] is every app that can be opened, in alphabetical order, for the drawer. */
  data class Ready(val apps: List<AppEntry>, val home: HomeModel) : HomeUiState
}
