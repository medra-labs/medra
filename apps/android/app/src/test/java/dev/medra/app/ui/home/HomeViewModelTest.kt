package dev.medra.app.ui.home

import dev.medra.app.R
import dev.medra.app.data.AppEntry
import dev.medra.app.data.AppsRepository
import dev.medra.app.settings.HomeSettings
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.Assert.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModelTest {
  private val apps = object : AppsRepository {
    override suspend fun launchable() = listOf(AppEntry("Gmail", "com.google.android.gm"), AppEntry("Maps", "com.google.android.apps.maps"))
  }

  @Before fun setUp() = Dispatchers.setMain(StandardTestDispatcher())

  @After fun tearDown() = Dispatchers.resetMain()

  @Test
  fun showsTheAppsByDefault() = runTest {
    val state = HomeViewModel(apps, ownScope = backgroundScope).uiState.first { it is HomeUiState.Ready } as HomeUiState.Ready
    assertEquals(2, state.apps.size)
    assertEquals(listOf("com.google.android.gm", "com.google.android.apps.maps"), state.home.layout.dock)
  }

  @Test
  fun leavesTheAppsOutWhenTheSettingSaysSo() = runTest {
    val state = HomeViewModel(apps, HomeSettings(showApps = false), ownScope = backgroundScope).uiState.first { it is HomeUiState.Ready } as HomeUiState.Ready
    assertEquals(emptyList<AppEntry>(), state.apps)
  }

  @Test
  fun greetsByTheHour() {
    assertEquals(R.string.good_morning, greetingFor(9))
    assertEquals(R.string.good_afternoon, greetingFor(15))
    assertEquals(R.string.good_evening, greetingFor(22))
    assertEquals(R.string.good_evening, greetingFor(3))
  }

  private class Fake(var list: List<AppEntry>) : AppsRepository {
    override suspend fun launchable() = list
  }

  private class Memory(var layout: HomeLayout? = null) : HomeStore {
    override fun load() = layout
    override fun save(layout: HomeLayout) { this.layout = layout }
  }

  @OptIn(ExperimentalCoroutinesApi::class)
  @Test
  fun keepsWhatThePersonDidAndFollowsWhatIsInstalled() = runTest {
    val repo = Fake((1..6).map { AppEntry("App $it", "p$it") })
    val store = Memory()
    val settings = HomeSettings(appColumns = 2, pageRows = 2, dockSize = 1)
    val vm = HomeViewModel(repo, settings, store, io = kotlinx.coroutines.Dispatchers.Main, ownScope = backgroundScope)
    fun ready() = vm.uiState.value as HomeUiState.Ready
    vm.uiState.first { it is HomeUiState.Ready }
    assertEquals(listOf("p1"), ready().home.layout.dock)
    vm.move("p2", 1, 0)
    testScheduler.runCurrent()
    assertEquals(store.layout, ready().home.layout)
    assertEquals(listOf("p2", "p6"), ready().home.layout.pages[1].map { it.id })
    vm.removeFromHome("p5")
    repo.list = repo.list.filter { it.packageName != "p3" } + AppEntry("Zed", "p9")
    vm.refresh()
    testScheduler.runCurrent()
    val ids = ready().home.layout.pages.flatten().map { it.id }
    assertTrue("p3" !in ids && "p5" !in ids)
    assertTrue("p9" in ids)
    // A new run of the home reads what was kept.
    val again = HomeViewModel(repo, settings, store, io = kotlinx.coroutines.Dispatchers.Main, ownScope = backgroundScope)
    again.uiState.first { it is HomeUiState.Ready }
    assertEquals(store.layout, (again.uiState.value as HomeUiState.Ready).home.layout)
  }
}
