package dev.medra.app.ui.home

import dev.medra.app.data.AppEntry
import dev.medra.app.data.AppsRepository
import dev.medra.app.data.MedraAppsClient
import dev.medra.app.data.MedraWidget
import dev.medra.app.data.WidgetsClient
import dev.medra.app.data.WidgetsList
import dev.medra.app.settings.HomeSettings
import dev.medra.app.ui.apps.AppChange
import dev.medra.app.ui.apps.tracks
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * A home moved to widgets keeps what it had (docs/DECISIONS.md, 2026-10-28): a block waits for a widget the server has not
 * made yet, a read of the widgets never touches the dock or an app, a widget with no app is never taken for deleted by the
 * list of apps, and a home that lost pieces or dock apps in version 1134 gets them back once from the copy kept before.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HomeRepairTest {
  private val defaults = listOf(
    HomeDefault("greeting", "saludo", "main", 4, 1),
    HomeDefault("ask", "pregunta", "main", 4, 1),
    HomeDefault("day", "tu-dia", "main", 4, 2),
    HomeDefault("agents", "tus-agentes", "main", 4, 2),
    HomeDefault("recent", "recientes", "main", 4, 2),
  )

  /** Jose's home in 1107: greeting, Ask and a one-row day card, an app on page 2, and four apps in the dock. */
  private val jose1107 = HomeLayout(
    version = BLOCKS_VERSION,
    pages = listOf(
      HomePage(listOf(
        Placed(HomeItem.Block(BlockKind.Greeting), 0, 0, 4, 1),
        Placed(HomeItem.Block(BlockKind.Ask), 1, 0, 4, 1),
        Placed(HomeItem.Block(BlockKind.DayCard), 2, 0, 4, 1),
      )),
      HomePage(listOf(Placed(HomeItem.App("com.gemini"), 0, 0), Placed(HomeItem.App("com.whatsapp"), 0, 1))),
    ),
    dock = listOf("gal.xunta", "es.aeat", "com.google", "com.bitwarden"),
    known = setOf("gal.xunta", "es.aeat", "com.google", "com.bitwarden", "com.gemini", "com.whatsapp"),
  )
  private val installed = jose1107.known

  @Test
  fun `a block waits for a widget the server has not made yet, and goes only when the person took it away`() {
    // Each old block kind against the three things the server can say about its default: there, not made yet, removed.
    for ((kind, key) in BLOCK_WIDGET_KEYS) {
      val l = HomeLayout(version = BLOCKS_VERSION, pages = listOf(HomePage(listOf(Placed(HomeItem.Block(kind), 1, 0, 4, 1)))))
      val there = l.movedToWidgets(defaults)
      assertEquals(kind.name, LAYOUT_VERSION, there.version)
      assertTrue(kind.name, there.pages.single().items.single().item is HomeItem.Piece)
      val waiting = l.movedToWidgets(defaults.filter { it.key != key })
      assertEquals(kind.name, l, waiting)
      val removed = l.movedToWidgets(defaults.filter { it.key != key }, removed = setOf(key))
      assertEquals(kind.name, LAYOUT_VERSION, removed.version)
      assertTrue(kind.name, removed.pages.isEmpty())
    }
  }

  @Test
  fun `reading the widgets never changes the dock or where an app is, for every kind of item`() {
    val folder = HomeItem.Folder("f", "Juegos", listOf(HomeItem.App("a.one"), HomeItem.App("a.two")))
    val mini = HomeItem.MiniApp("naruto", "Naruto")
    val l = jose1107.copy(
      pages = jose1107.pages + HomePage(listOf(
        Placed(folder, 0, 0), Placed(mini, 0, 1), Placed(HomeItem.Shortcut("com.web", "s1"), 0, 2),
        Placed(HomeItem.Widget(7, "x/y"), 1, 0, 2, 2), Placed(HomeItem.Block(BlockKind.Away), 3, 0, 4, 1),
        Placed(HomeItem.Piece("gone"), 4, 0, 4, 1),
      )),
      dock = jose1107.dock + "medra:naruto2",
      dockHeld = listOf(HomeItem.MiniApp("naruto2")),
    )
    val read = l.movedToWidgets(defaults).keepPieces(defaults.mapTo(HashSet()) { "${it.app}/${it.widget}" })
    assertEquals(l.dock, read.dock)
    assertEquals(l.dockHeld, read.dockHeld)
    assertEquals(l.known, read.known)
    val apps = { x: HomeLayout -> x.allItems().filter { it !is HomeItem.Piece && it !is HomeItem.Block } }
    assertEquals(apps(l), apps(read))
    assertFalse(read.pieces().any { it.app == "gone" })
  }

  @Test
  fun `a home that lost pieces and dock apps gets them back once, and keeps what was placed since`() {
    // What 1134 left on Jose's phone: Tu día alone on page 1, WhatsApp put in the dock since, the four dock apps nowhere.
    val after = HomeLayout(
      pages = listOf(
        HomePage(listOf(Placed(HomeItem.Piece("tu-dia"), 2, 0, 4, 1), Placed(HomeItem.Piece("naruto"), 3, 0, 4, 2))),
        HomePage(listOf(Placed(HomeItem.App("com.gemini"), 0, 0))),
      ),
      dock = listOf("com.whatsapp"),
      known = installed,
    )
    val fixed = after.repairedFrom(jose1107, defaults, installed, dockSize = 4)
    assertEquals(listOf("gal.xunta", "es.aeat", "com.google", "com.bitwarden"), fixed.dock)
    assertTrue("WhatsApp moved to a page, not away", fixed.pageOf("com.whatsapp") >= 0)
    val first = fixed.pages.first().items.associate { it.id to (it.row to it.col) }
    assertEquals(0 to 0, first["piece:saludo/main"])
    assertEquals(1 to 0, first["piece:pregunta/main"])
    assertEquals(2 to 0, first["piece:tu-dia/main"])
    assertEquals(3 to 0, first["piece:naruto/main"])
    assertTrue(fixed.repaired)
    // Once: taking the greeting off afterwards keeps it off.
    val off = fixed.remove("piece:saludo/main")
    assertEquals(off, off.repairedFrom(jose1107, defaults, installed, 4))
    // A home that lost nothing is only marked; one with no backup too; an app no longer installed does not come back.
    val whole = jose1107.movedToWidgets(defaults)
    assertEquals(whole.copy(repaired = true), whole.repairedFrom(jose1107, defaults, installed, 4))
    assertEquals(after.copy(repaired = true), after.repairedFrom(null, defaults, installed, 4))
    assertFalse("com.bitwarden" in after.repairedFrom(jose1107, defaults, installed - "com.bitwarden", 4).dock)
  }

  @Test
  fun `the backup kept before the move is read back`() {
    val dir = Files.createTempDirectory("home").toFile()
    val file = File(dir, "layout.json")
    JsonHomeStore(file).save(jose1107)
    JsonHomeStore(file).load()
    JsonHomeStore(file).save(jose1107.movedToWidgets(defaults))
    assertEquals(jose1107.dock, JsonHomeStore(file).backup()!!.dock)
    assertEquals(null, JsonHomeStore(File(Files.createTempDirectory("none").toFile(), "layout.json")).backup())
  }

  @Test
  fun `the list of apps never decides about a widget with no app`() {
    val json = Json { ignoreUnknownKeys = true }
    fun app(standalone: Boolean) = MedraAppsClient.app(json.parseToJsonElement("""{"id":"saludo","name":"Saludo","standalone":$standalone}""").jsonObject)
    assertFalse(tracks(app(true)))
    assertTrue(tracks(app(false)))
    assertTrue(tracks(app(false).copy(standalone = false)))
    val list = WidgetsClient.list("""{"widgets":[],"home":[],"home_removed":["greeting"]}""")!!
    assertEquals(setOf("greeting"), list.removed)
  }

  @Before fun setUp() = Dispatchers.setMain(StandardTestDispatcher())

  @After fun tearDown() = Dispatchers.resetMain()

  private class Memory(var layout: HomeLayout?, val kept: HomeLayout? = null) : HomeStore {
    override fun load() = layout
    override fun save(layout: HomeLayout) { this.layout = layout }
    override fun backup() = kept
  }

  @Test
  fun `the home moves, repairs itself from the backup, and a deleted app's news leaves its widget to the widget list`() = runTest {
    val apps = object : AppsRepository {
      override suspend fun launchable() = installed.map { AppEntry(it, it) }
    }
    val rows = defaults.map { MedraWidget("main", "${it.app}/main", it.app, standalone = it.key != "day", written = true) }
    val list = WidgetsList(rows, defaults)
    // What 1134 saved: the move done, the greeting and Ask taken off and the dock down to WhatsApp.
    val moved = jose1107.movedToWidgets(defaults).remove("piece:saludo/main").remove("piece:pregunta/main")
    val broken = moved.copy(dock = listOf("com.whatsapp"), pages = moved.pages.map { p -> HomePage(p.items.filter { it.id != "com.whatsapp" }) })
    val store = Memory(broken, kept = jose1107)
    val changes = MutableSharedFlow<AppChange>()
    val source = object : dev.medra.app.data.WidgetsSource {
      override suspend fun list(): WidgetsList = list
    }
    val vm = HomeViewModel(apps, HomeSettings(dockSize = 4), store, io = Dispatchers.Main, ownScope = backgroundScope, pieces = source, appChanges = changes)
    vm.uiState.first { it is HomeUiState.Ready }
    // The view model works in the background scope, which runCurrent drives (advanceUntilIdle leaves it).
    repeat(5) { testScheduler.runCurrent() }
    val fixed = store.layout!!
    assertEquals(listOf("gal.xunta", "es.aeat", "com.google", "com.bitwarden"), fixed.dock)
    assertTrue(fixed.pieces().map { it.app }.containsAll(listOf("saludo", "pregunta", "tu-dia")))
    // The list of apps took the greeting for deleted: its widget stays while GET /widgets still has it.
    changes.emit(AppChange.deleted("saludo"))
    repeat(5) { testScheduler.runCurrent() }
    assertTrue(store.layout!!.pieces().any { it.app == "saludo" })
  }
}
