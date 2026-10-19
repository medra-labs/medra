package dev.medra.app.ui.home

import dev.medra.app.R
import dev.medra.app.data.AppEntry
import dev.medra.app.data.shownTitle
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
    val settings = HomeSettings(appColumns = 2, pageRows = 2, dockSize = 1, firstPage = emptyList())
    val vm = HomeViewModel(repo, settings, store, io = kotlinx.coroutines.Dispatchers.Main, ownScope = backgroundScope, newKey = { "k" })
    fun ready() = vm.uiState.value as HomeUiState.Ready
    vm.uiState.first { it is HomeUiState.Ready }
    assertEquals(listOf("p1"), ready().home.layout.dock)
    vm.moveTo("p2", 1, 0, 1)
    testScheduler.runCurrent()
    assertEquals(store.layout, ready().home.layout)
    assertEquals(listOf("p6", "p2"), ready().home.layout.pages[1].items.map { it.id })
    // A folder and a new look are kept like any other change.
    vm.merge("p4", "p3")
    vm.setLook(HomeLook(iconStyle = IconStyle.Clear, labels = false))
    testScheduler.runCurrent()
    assertEquals(listOf("p3", "p4"), (store.layout!!.find("folder:k")!!.item as HomeItem.Folder).apps.map { it.id })
    assertEquals(IconStyle.Clear, store.layout!!.look.iconStyle)
    vm.removeFromHome("p5")
    repo.list = repo.list.filter { it.packageName != "p3" } + AppEntry("Zed", "p9")
    vm.refresh()
    testScheduler.runCurrent()
    val ids = ready().home.layout.allItems().map { it.id }
    assertTrue("p3" !in ids && "p5" !in ids)
    assertTrue("p9" in ids)
    // A new run of the home reads what was kept.
    val again = HomeViewModel(repo, settings, store, io = kotlinx.coroutines.Dispatchers.Main, ownScope = backgroundScope)
    again.uiState.first { it is HomeUiState.Ready }
    assertEquals(store.layout, (again.uiState.value as HomeUiState.Ready).home.layout)
  }

  @Test
  fun aLookThatOnlyShowsIsWrittenWhenItIsLetGo() = runTest {
    val store = Memory()
    val vm = HomeViewModel(Fake(listOf(AppEntry("App", "p1"))), HomeSettings(firstPage = emptyList()), store, io = kotlinx.coroutines.Dispatchers.Main, ownScope = backgroundScope)
    vm.uiState.first { it is HomeUiState.Ready }
    testScheduler.runCurrent()
    val drawn = HomeLook(wallpaper = Wallpaper.Drawn, preset = "ocean", veil = 0.3f)
    vm.setLook(drawn, save = false)
    testScheduler.runCurrent()
    assertEquals(drawn, (vm.uiState.value as HomeUiState.Ready).home.layout.look)
    assertEquals(HomeLook(), store.layout?.look)
    // Let go on the same value the slider showed last: it is written now.
    vm.setLook(drawn)
    testScheduler.runCurrent()
    assertEquals(drawn, store.layout?.look)
  }

  @Test
  fun theBlocksGetTheAgentsAndTheLatestConversations() = runTest {
    val agent = dev.medra.app.data.Agent("coach", "Coach", "dumbbell", "Trains with you", working = true)
    val talks = (1..5).map { dev.medra.app.data.Conversation("c$it", "Talk $it", it.toLong(), "Coach", "dumbbell", listOf(dev.medra.app.data.StoredTurn("hello number $it how are you", "hi"))) }
    val vm = HomeViewModel(apps, io = kotlinx.coroutines.Dispatchers.Main, ownScope = backgroundScope, agents = { listOf(agent) }, conversations = { talks })
    testScheduler.runCurrent()
    assertEquals(listOf(agent), vm.feed.value.agents)
    assertEquals(listOf("c1", "c2", "c3"), vm.feed.value.recent.map { it.id })
    assertEquals("hello number 1 how are…", talks[0].shownTitle(5))
    // Once the server names a conversation, its title shows instead of the first words.
    assertEquals("Saludos", talks[0].copy(title = "Saludos", titleBy = "model").shownTitle(5))
  }

  @Test
  fun aBlockTakenOffComesBackAtItsSize() = runTest {
    val vm = HomeViewModel(apps, ownScope = backgroundScope, io = kotlinx.coroutines.Dispatchers.Main)
    vm.uiState.first { it is HomeUiState.Ready }
    fun layout() = (vm.uiState.value as HomeUiState.Ready).home.layout
    vm.removeFromHome(blockHomeId(BlockKind.DayCard))
    assertTrue(BlockKind.DayCard !in layout().blocks())
    vm.addBlock(BlockKind.DayCard)
    val back = layout().find(blockHomeId(BlockKind.DayCard))!!
    val span = HomeSettings().blockSize.getValue(BlockKind.DayCard)
    assertEquals(span.columns to span.rows, back.width to back.height)
  }
}
