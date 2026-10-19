package dev.medra.app.ui.home

import dev.medra.app.data.AppEntry
import dev.medra.app.data.AssistantEvent
import dev.medra.app.data.MedraApp
import dev.medra.app.data.MedraAppDetail
import dev.medra.app.data.MiniFace
import dev.medra.app.settings.HomeSettings
import dev.medra.app.ui.apps.AppChange
import dev.medra.app.ui.apps.AppChangeKind
import dev.medra.app.ui.chat.appChangeOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** An app an agent makes reaches the home, Add and the drawer at once, by every way it can be made, changed or deleted. */
@OptIn(ExperimentalCoroutinesApi::class)
class NewMedraAppsTest {
  private fun mini(id: String, name: String = id.replaceFirstChar { it.uppercase() }, paused: Boolean = false) =
    MedraApp(id, name, "droplet", "tracker", "Tracker", paused = paused)

  private fun pkg(n: Int) = HomeItem.App("pkg.$n")

  /** What is installed: the apps on [twoPages]. */
  private val pkgs = (1..7).map { AppEntry("App $it", "pkg.$it") }

  /** A 2 by 2 grid: page 0 full, page 1 with one free cell at the end. */
  private val twoPages = HomeLayout(
    columns = 2, rows = 2, knownMinis = emptySet(), known = (1..7).mapTo(LinkedHashSet()) { "pkg.$it" },
    pages = listOf(
      HomePage(listOf(Placed(pkg(1), 0, 0), Placed(pkg(2), 0, 1), Placed(pkg(3), 1, 0), Placed(pkg(4), 1, 1))),
      HomePage(listOf(Placed(pkg(5), 0, 0), Placed(pkg(6), 1, 0), Placed(pkg(7), 1, 1))),
    ),
  )

  // ---- Placement --------------------------------------------------------------------------------------------------------

  @Test
  fun `a new app goes to the first free cell of the last page`() {
    // Page 0 has a hole too; a new app still goes to the last page, as a new install does on a phone's launcher.
    val holed = twoPages.remove("pkg.2")
    val l = holed.placeAtEnd(HomeItem.MiniApp("filo", "Filo"))
    assertEquals(Placed(HomeItem.MiniApp("filo", "Filo"), 0, 1), l.pages[1].items.last())
    assertTrue(l.pages[0].items.none { it.id == miniHomeId("filo") })
  }

  @Test
  fun `a new app opens a new page when the last one is full`() {
    val full = twoPages.place(pkg(8), from = 1)
    val l = full.placeAtEnd(HomeItem.MiniApp("filo", "Filo"))
    assertEquals(3, l.pages.size)
    assertEquals(listOf(Placed(HomeItem.MiniApp("filo", "Filo"), 0, 0)), l.pages[2].items)
  }

  @Test
  fun `an empty home gets its first page`() {
    val l = HomeLayout(knownMinis = emptySet()).placeAtEnd(HomeItem.MiniApp("filo", "Filo"))
    assertEquals(listOf(listOf(miniHomeId("filo"))), l.pages.map { p -> p.items.map { it.id } })
  }

  @Test
  fun `the first time the list is read every app there counts as seen and nothing moves`() {
    val before = twoPages.copy(knownMinis = null)
    val l = reconcile(before, pkgs, listOf(mini("agua"), mini("filo")))
    assertEquals(before.pages, l.pages)
    assertEquals(setOf("agua", "filo"), l.knownMinis)
  }

  @Test
  fun `an app made later is placed at the end and named as the server says`() {
    val seen = twoPages.copy(knownMinis = setOf("agua"))
    val l = reconcile(seen, pkgs, listOf(mini("agua"), mini("filo", "Filo")))
    assertEquals(Placed(HomeItem.MiniApp("filo", "Filo", "droplet"), 0, 1), l.pages[1].items.single { it.id == miniHomeId("filo") })
    assertEquals(setOf("agua", "filo"), l.knownMinis)
    // Read again, it is not placed twice.
    assertEquals(l, reconcile(l, pkgs, listOf(mini("agua"), mini("filo", "Filo"))))
  }

  @Test
  fun `an app the person took off the home never comes back by itself`() {
    val placed = reconcile(twoPages, pkgs, listOf(mini("filo")))
    assertTrue(miniHomeId("filo") in placed.placed())
    val taken = placed.remove(miniHomeId("filo"))
    val again = reconcile(taken, pkgs, listOf(mini("filo")))
    assertFalse(miniHomeId("filo") in again.placed())
    assertEquals(setOf("filo"), again.knownMinis)
  }

  @Test
  fun `an app the person put on the home by hand counts as seen`() {
    val l = twoPages.addMiniApp(mini("filo"))
    assertEquals(setOf("filo"), l.knownMinis)
    assertEquals(l, reconcile(l, pkgs, listOf(mini("filo"))))
  }

  @Test
  fun `a deleted app is forgotten, so one made again under its id is new`() {
    val placed = reconcile(twoPages, pkgs, listOf(mini("filo")))
    val gone = reconcile(placed, pkgs, emptyList())
    assertFalse(miniHomeId("filo") in gone.placed())
    assertEquals(emptySet<String>(), gone.knownMinis)
    assertTrue(miniHomeId("filo") in reconcile(gone, pkgs, listOf(mini("filo"))).placed())
  }

  @Test
  fun `with the setting off a new app is seen but waits in Add and the drawer`() {
    val l = reconcile(twoPages, pkgs, listOf(mini("filo")), placeNewMinis = false)
    assertFalse(miniHomeId("filo") in l.placed())
    assertEquals(setOf("filo"), l.knownMinis)
    // Turned on later, it does not fill the home with what was made meanwhile.
    assertEquals(l, reconcile(l, pkgs, listOf(mini("filo")), placeNewMinis = true))
  }

  @Test
  fun `the record of seen apps survives the file`() {
    val l = reconcile(twoPages, pkgs, listOf(mini("filo")))
    val dir = java.nio.file.Files.createTempDirectory("home").toFile()
    val store = JsonHomeStore(java.io.File(dir, "layout.json"))
    store.save(l)
    assertEquals(l, store.load())
  }

  // ---- The drawer -------------------------------------------------------------------------------------------------------

  private val installed = listOf(AppEntry("Gmail", "com.google.android.gm"), AppEntry("Maps", "com.google.android.apps.maps"))

  @Test
  fun `the drawer lists the apps agents made among the installed ones, alphabetically`() {
    val list = drawerApps(installed, listOf(mini("filo", "Filo"), mini("agua", "Agua", paused = true)))
    assertEquals(listOf("Agua", "Filo", "Gmail", "Maps"), list.map { it.label })
    assertEquals(AppEntry("Filo", miniHomeId("filo"), MiniFace("filo", "droplet")), list[1])
    assertEquals(MiniFace("agua", "droplet", paused = true), list[0].mini)
    // Before the server answers, the installed apps.
    assertEquals(installed, drawerApps(installed, null))
  }

  @Test
  fun `the drawer's search finds an app an agent made`() {
    val list = drawerApps(installed, listOf(mini("filo", "Filó")))
    assertEquals(listOf(miniHomeId("filo")), filterApps(list, "filo").map { it.packageName })
  }

  // ---- Every way an app is made, changed or deleted ---------------------------------------------------------------------

  @Test
  fun `a conversation's log says which events made or changed an app`() {
    val filo = mini("filo")
    val table: List<Pair<AssistantEvent, AppChange?>> = listOf(
      AssistantEvent.App(filo) to AppChange(null, "filo", AppChangeKind.Made),
      AssistantEvent.App(filo, changed = true) to AppChange(null, "filo", AppChangeKind.Changed),
      AssistantEvent.OfferMade("o1", filo) to AppChange(null, "filo", AppChangeKind.Made),
      AssistantEvent.OfferMade("o1", null) to null,
      AssistantEvent.OfferDeclined("o1") to null,
      AssistantEvent.Done("hi") to null,
      AssistantEvent.Status("working") to null,
      AssistantEvent.Message("make me an app") to null,
    )
    for ((event, change) in table) assertEquals(event.toString(), change, appChangeOf(event))
  }

  @Before fun setUp() = Dispatchers.setMain(StandardTestDispatcher())

  @After fun tearDown() = Dispatchers.resetMain()

  /** A home with one app already made, whose server list the test changes, counting how often it is read. */
  private inner class Rig(scope: TestScope, settings: HomeSettings = HomeSettings(firstPage = emptyList(), dockSize = 0)) {
    var list = listOf(mini("agua"))
    var reads = 0
    val changes = MutableSharedFlow<AppChange>(extraBufferCapacity = 16)
    val recovered = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    val vm = HomeViewModel(
      object : dev.medra.app.data.AppsRepository { override suspend fun launchable() = installed },
      settings, io = Dispatchers.Main, ownScope = scope.backgroundScope,
      minis = { reads++; list }, recovered = recovered, appChanges = changes,
    )

    fun ready() = vm.uiState.value as HomeUiState.Ready
  }

  /**
   * One way an app comes, changes or goes: what the server lists after it, what the phone does, and what the home then shows.
   * [app] is the app it is about; [onHome] whether it is on the home after (null: as before); [renamed] whether the drawer
   * shows Agua's new name.
   */
  private data class Way(val name: String, val serverAfter: (List<MedraApp>) -> List<MedraApp>, val act: Rig.() -> Unit, val app: String, val onHome: Boolean, val renamed: Boolean = false)

  @Test
  fun `every way an app appears, changes or goes reaches the home, Add and the drawer without a restart`() = runTest {
    val filo = mini("filo", "Filo")
    val detail = MedraAppDetail(mini("agua", "Agua renamed"), program = "")
    val ways = listOf(
      Way("made in a conversation", { it + filo }, { changes.tryEmit(appChangeOf(AssistantEvent.App(filo))!!) }, "filo", onHome = true),
      Way("an offer made in a conversation", { it + filo }, { changes.tryEmit(appChangeOf(AssistantEvent.OfferMade("o", filo))!!) }, "filo", onHome = true),
      Way("made on the server, the home comes to the front", { it + filo }, { vm.refresh() }, "filo", onHome = true),
      Way("made on the server, the server is back", { it + filo }, { recovered.tryEmit(Unit) }, "filo", onHome = true),
      Way("changed by an agent in a conversation", { listOf(detail.app) }, { changes.tryEmit(appChangeOf(AssistantEvent.App(detail.app, changed = true))!!) }, "agua", onHome = true, renamed = true),
      Way("changed in its page or by a widget", { listOf(detail.app) }, { changes.tryEmit(AppChange.changed("agua", detail)) }, "agua", onHome = true, renamed = true),
      Way("deleted here or elsewhere", { emptyList() }, { changes.tryEmit(AppChange.deleted("agua")) }, "agua", onHome = false),
      Way("deleted, told before the server's list says so", { it }, { changes.tryEmit(AppChange.deleted("agua")) }, "agua", onHome = false),
    )
    for (way in ways) {
      val rig = Rig(this)
      rig.vm.uiState.first { it is HomeUiState.Ready }
      testScheduler.runCurrent()
      // Agua was made before: the person put it on the home by hand.
      rig.vm.addToHome(miniHomeId("agua"))
      val before = rig.reads
      rig.list = way.serverAfter(rig.list)
      way.act(rig)
      testScheduler.runCurrent()
      val r = rig.ready()
      assertTrue(way.name, rig.reads > before)
      assertEquals(way.name, rig.list, r.minis)
      assertEquals(way.name, drawerApps(installed, rig.list), r.drawer)
      assertEquals(way.name, way.onHome, miniHomeId(way.app) in r.home.layout.placed())
      if (way.renamed) {
        assertEquals(way.name, "Agua renamed", r.drawer.single { it.mini != null }.label)
        assertEquals(way.name, "Agua renamed", r.home.entries.getValue(miniHomeId("agua")).label)
      }
    }
  }

  @Test
  fun `the drawer's Add to home puts an app an agent made on the home as one`() = runTest {
    val rig = Rig(this)
    rig.vm.uiState.first { it is HomeUiState.Ready }
    testScheduler.runCurrent()
    rig.vm.addToHome(miniHomeId("agua"))
    val placed = rig.ready().home.layout.allItems().single { it.id == miniHomeId("agua") }
    assertEquals(HomeItem.MiniApp("agua", "Agua", "droplet"), placed)
  }
}
