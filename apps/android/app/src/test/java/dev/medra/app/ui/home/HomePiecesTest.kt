package dev.medra.app.ui.home

import dev.medra.app.data.MedraWidget
import dev.medra.app.data.WidgetTap
import dev.medra.app.data.WidgetsClient
import dev.medra.app.data.WidgetsList
import dev.medra.app.settings.HomeSettings
import java.io.File
import java.nio.file.Files
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Every piece of the home is one of Medra's widgets (docs/DECISIONS.md, "Nothing on the home is fixed: every piece is a
 * widget"): the one move from blocks to widgets, what a system widget becomes, what a tap does and what `medra.open` asks,
 * each walked over its whole table.
 */
class HomePiecesTest {
  private val defaults = listOf(
    HomeDefault("greeting", "saludo", "main", 4, 1),
    HomeDefault("ask", "pregunta", "main", 4, 1),
    HomeDefault("day", "tu-dia", "main", 4, 2),
    HomeDefault("agents", "tus-agentes", "main", 4, 2),
    HomeDefault("recent", "recientes", "main", 4, 2),
  )

  private fun layoutOf(vararg placed: Placed) = HomeLayout(version = BLOCKS_VERSION, pages = listOf(HomePage(placed.toList())))

  /** Each block kind and what it becomes with the server's defaults: its widget in place, or itself when it has none yet. */
  private val blockTable: Map<BlockKind, HomeItem> = mapOf(
    BlockKind.Greeting to HomeItem.Piece("saludo"),
    BlockKind.Ask to HomeItem.Piece("pregunta"),
    BlockKind.DayCard to HomeItem.Piece("tu-dia"),
    BlockKind.Agents to HomeItem.Piece("tus-agentes"),
    BlockKind.Recent to HomeItem.Piece("recientes"),
    BlockKind.MedraApps to HomeItem.Block(BlockKind.MedraApps),
    BlockKind.Away to HomeItem.Block(BlockKind.Away),
  )

  @Test
  fun `every block kind becomes its widget in the same cell and at the same size, or stays a block`() {
    assertEquals(BlockKind.entries.toSet(), blockTable.keys)
    for ((kind, expected) in blockTable) {
      val moved = layoutOf(Placed(HomeItem.Block(kind), 2, 1, 3, 2)).movedToWidgets(defaults)
      assertEquals(kind.name, Placed(expected, 2, 1, 3, 2), moved.pages.single().items.single())
      assertEquals(LAYOUT_VERSION, moved.version)
      assertEquals(kind.name, kind in BLOCK_WIDGET_KEYS, !kind.drawnByHome)
    }
  }

  @Test
  fun `a block whose widget the person took away goes, and a moved home is not moved again`() {
    val l = layoutOf(Placed(HomeItem.Block(BlockKind.DayCard), 1, 0, 4, 1), Placed(HomeItem.App("pkg.a"), 3, 0))
    val moved = l.movedToWidgets(defaults.filter { it.key != "day" }, removed = setOf("day"))
    assertEquals(listOf("pkg.a"), moved.pages.single().items.map { it.id })
    // Moved once: the defaults changing later never moves anything again.
    assertEquals(moved, moved.movedToWidgets(emptyList()))
    assertEquals(l.copy(version = LAYOUT_VERSION), l.copy(version = LAYOUT_VERSION).movedToWidgets(emptyList()))
  }

  @Test
  fun `a new home becomes the server's widgets in the cells the settings give`() {
    val l = firstRun(emptyList(), HomeSettings()).movedToWidgets(defaults)
    val items = l.pages.first().items.sortedBy { it.row }
    assertEquals(
      listOf(HomeItem.Piece("saludo"), HomeItem.Piece("tu-dia"), HomeItem.Piece("tus-agentes"), HomeItem.Block(BlockKind.Away), HomeItem.Piece("recientes")),
      items.map { it.item },
    )
    assertEquals(Placed(HomeItem.Piece("tu-dia"), 1, 0, 4, 2), items[1])
  }

  private val appProvider = "dev.medra.app/dev.medra.app.widgets.MedraAppWidgetReceiver"
  private val askProvider = "dev.medra.app/dev.medra.app.widgets.AskWidgetReceiver"
  private val dayProvider = "dev.medra.app/dev.medra.app.widgets.DayWidgetReceiver"
  private val list = WidgetsList(
    listOf(
      MedraWidget("main", "naruto/main", "naruto", written = true),
      MedraWidget("main", "agua/main", "agua", written = false),
    ),
    defaults,
  )

  @Test
  fun `every kind of system widget on the home becomes the widget Medra draws, or stays as it is`() {
    val table = listOf(
      HomeItem.Widget(1, askProvider) to HomeItem.Piece("pregunta"),
      HomeItem.Widget(2, dayProvider) to HomeItem.Piece("tu-dia"),
      HomeItem.Widget(3, appProvider, app = "naruto") to HomeItem.Piece("naruto"),
      // A template's own widget keeps the system's snapshot; one with no app known stays too.
      HomeItem.Widget(4, appProvider, app = "agua") to null,
      HomeItem.Widget(5, appProvider) to null,
      HomeItem.Widget(6, "com.example.clock/.Clock") to null,
    )
    for ((widget, expected) in table) assertEquals(widget.provider, expected, systemWidgetPiece(widget, list, appProvider, askProvider, dayProvider))
    val l = layoutOf(Placed(HomeItem.Widget(3, appProvider, app = "naruto"), 0, 0, 2, 2), Placed(HomeItem.Widget(7, appProvider, app = "naruto"), 2, 0, 2, 2))
    val moved = l.movedToWidgets(defaults) { systemWidgetPiece(it, list, appProvider, askProvider, dayProvider) }
    // The same widget twice: the first becomes it, the other stays the system's, so no id is on the home twice.
    assertEquals(listOf(HomeItem.Piece("naruto"), HomeItem.Widget(7, appProvider, app = "naruto")), moved.pages.single().items.map { it.item })
    assertEquals(listOf(3), l.widgetsGoneIn(moved).map { it.widgetId })
  }

  @Test
  fun `a widget leaves the home only when it is known to be gone, for every case of what the server says`() {
    fun w(app: String, id: String = "main") = dev.medra.app.data.MedraWidget(id, "$app/$id", app)
    val home = listOf(HomeItem.Piece("naruto"), HomeItem.Piece("gone", "quote"), HomeItem.Piece("late"), HomeItem.Piece("dead"))
    val l = HomeLayout(pages = listOf(HomePage(home.mapIndexed { i, p -> Placed(p, i, 0, 1, 1) }), HomePage(listOf(Placed(HomeItem.Piece("dead", "second"), 0, 0, 1, 1)))))
    fun left(x: HomeLayout) = x.pieces().map { it.key }
    val all = listOf("naruto/main", "gone/quote", "late/main", "dead/main", "dead/second")
    // The server lists everything: nothing goes.
    val full = dev.medra.app.data.WidgetsList(listOf(w("naruto"), w("gone", "quote"), w("late"), w("dead"), w("dead", "second")))
    assertEquals(all, left(l.retirePieces(full)))
    // An empty list, or one that has none of an app: those apps were not read, so their widgets wait.
    assertEquals(l, l.retirePieces(dev.medra.app.data.WidgetsList()))
    assertEquals(l, l.retirePieces(dev.medra.app.data.WidgetsList(listOf(w("naruto")))))
    // The app was read and has other widgets but not this one: that widget was taken away, and an emptied page goes.
    val taken = l.retirePieces(dev.medra.app.data.WidgetsList(listOf(w("naruto"), w("gone", "other"), w("late"), w("dead"))))
    assertEquals(listOf("naruto/main", "late/main", "dead/main"), left(taken))
    assertEquals(1, taken.pages.size)
    // A deleted app's widgets go once the list no longer has them, and stay while it still does.
    assertEquals(l, l.retirePieces(full, deleted = setOf("dead")))
    assertEquals(listOf("naruto/main", "gone/quote", "late/main"), left(l.retirePieces(dev.medra.app.data.WidgetsList(listOf(w("naruto"), w("gone", "quote"), w("late"))), deleted = setOf("dead"))))
    // The dock, the apps and an empty page the person left are never touched.
    val withApp = l.copy(pages = l.pages + HomePage(), dock = listOf("a.b"))
    assertEquals(withApp, withApp.retirePieces(dev.medra.app.data.WidgetsList()))
  }

  @Test
  fun `one rule says what a tap on any widget does`() {
    val table = listOf(
      Triple(WidgetTap("app"), false, OpenRequest.App("a")),
      Triple(WidgetTap("app"), true, null),
      Triple(WidgetTap("nothing"), false, null),
      Triple(WidgetTap("chat"), true, OpenRequest.Chat(app = "a")),
      Triple(WidgetTap("said", "Dime qué toca hoy"), true, OpenRequest.Chat("Dime qué toca hoy", "a")),
      Triple(WidgetTap("said", "  "), false, OpenRequest.Chat("", "a")),
      Triple(WidgetTap("later"), false, OpenRequest.App("a")),
      Triple(null, false, OpenRequest.App("a")),
      Triple(null, true, null),
    )
    for ((tap, standalone, expected) in table) assertEquals("$tap $standalone", expected, pieceTap(tap, "a", standalone))
  }

  @Test
  fun `medra open reads every kind, and refuses what it cannot open`() {
    fun ask(vararg pairs: Pair<String, String>) = JsonObject(pairs.associate { it.first to JsonPrimitive(it.second) })
    val table = listOf(
      ask("kind" to "chat", "text" to " hola ") to OpenRequest.Chat("hola", "tu-dia"),
      ask("kind" to "chat") to OpenRequest.Chat("", "tu-dia"),
      ask("kind" to "conversation", "id" to "c-12") to OpenRequest.Conversation("c-12"),
      ask("kind" to "agent", "id" to "general") to OpenRequest.Agent("general"),
      ask("kind" to "app", "id" to "agua") to OpenRequest.App("agua"),
      ask("kind" to "app") to null,
      ask("kind" to "app", "id" to "../x") to null,
      ask("kind" to "web", "id" to "x") to null,
    )
    for ((what, expected) in table) assertEquals(what.toString(), expected, openRequestOf(what, "tu-dia"))
    assertNull(openRequestOf(null, null))
  }

  @Test
  fun `holding one of Medra's widgets offers to change it by talking and to take it off`() {
    val hold = holdOf(holdKindOf(HomeItem.Piece("a")), HoldFacts())
    assertEquals(listOf(HoldAction.ChangeByTalking), hold.rows)
    assertEquals(listOf(HoldAction.Remove), hold.buttons)
    assertTrue(hold.handles && hold.drags)
    // A Medra app with widgets off the home leads with them; one without has nothing above its buttons.
    assertTrue(holdOf(HoldKind.MedraApp, HoldFacts(widgets = true)).shortcuts)
    assertFalse(holdOf(HoldKind.MedraApp, HoldFacts(widgets = false)).shortcuts)
    assertTrue(holdOf(HoldKind.App, HoldFacts()).shortcuts)
  }

  @Test
  fun `the server's list is read with each default's widget`() {
    val text = """{"widgets":[{"id":"main","key":"saludo/main","app":"saludo","app_name":"Saludo","standalone":true,"name":"Saludo","written":true,"columns":4,"rows":1,"background":false,"tap":{"kind":"chat"},"future":1}],
      "home":[{"key":"greeting","widget":"saludo/main","app":"saludo","columns":4,"rows":1},{"key":"extra","widget":"x/frase","app":"x"}]}"""
    val read = WidgetsClient.list(text)!!
    assertEquals(false, read.of("saludo/main")!!.background)
    assertEquals(WidgetTap("chat"), read.of("saludo/main")!!.tap)
    assertEquals(listOf(HomeDefault("greeting", "saludo", "main", 4, 1), HomeDefault("extra", "x", "frase", 4, 1)), read.home)
    assertNull(WidgetsClient.list("not json"))
  }

  @Test
  fun `a home kept before the move is kept beside it once, as it was`() {
    val dir = Files.createTempDirectory("home").toFile()
    val file = File(dir, "layout.json")
    val before = layoutOf(Placed(HomeItem.Block(BlockKind.Greeting), 0, 0, 4, 1))
    JsonHomeStore(file).save(before)
    val text = file.readText()
    assertEquals(before, JsonHomeStore(file).load())
    assertEquals(text, File(dir, "layout.v2.json").readText())
    JsonHomeStore(file).save(before.movedToWidgets(defaults))
    assertEquals(LAYOUT_VERSION, JsonHomeStore(file).load()!!.version)
    assertEquals(text, File(dir, "layout.v2.json").readText())
  }
}
