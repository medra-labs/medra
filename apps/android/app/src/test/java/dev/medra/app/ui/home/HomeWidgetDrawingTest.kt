package dev.medra.app.ui.home

import dev.medra.app.contract.Piece
import dev.medra.app.data.MedraApp
import dev.medra.app.data.MedraAppDetail
import dev.medra.app.data.OpenUiMapper
import dev.medra.app.data.OpenUiSessions
import dev.medra.app.settings.WidgetSettings
import dev.medra.app.ui.apps.AppSurface
import dev.medra.app.ui.apps.programOf
import dev.medra.app.ui.render.sandbox.SandboxDocument
import dev.medra.app.ui.render.sandbox.wholeScreenPart
import dev.openui.lang.Library
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** How each kind of widget on Medra's home is drawn, and what an app's widget draws live. */
class HomeWidgetDrawingTest {
  private val appProvider = "dev.medra.app/dev.medra.app.widgets.MedraAppWidgetReceiver"
  private val on = WidgetSettings()
  private val off = WidgetSettings(liveOnHome = false)

  // (what it is, provider, app it was placed with, app the configuration screen mapped, settings, how it is drawn)
  private val kinds = listOf(
    Triple("an app's widget placed with its app", Triple(appProvider, "naruto", null as String?), on) to WidgetDrawing.Live("naruto"),
    Triple("an app's widget configured on the launcher", Triple(appProvider, null as String?, "agua"), on) to WidgetDrawing.Live("agua"),
    Triple("an app's widget with no app yet", Triple(appProvider, null as String?, null as String?), on) to WidgetDrawing.Hosted,
    Triple("an app's widget with a blank app", Triple(appProvider, "  ", null as String?), on) to WidgetDrawing.Hosted,
    Triple("an app's widget with live drawing off", Triple(appProvider, "naruto", null as String?), off) to WidgetDrawing.Hosted,
    Triple("the Ask widget", Triple("dev.medra.app/dev.medra.app.widgets.AskWidgetReceiver", null as String?, null as String?), on) to WidgetDrawing.Hosted,
    Triple("the day card widget", Triple("dev.medra.app/dev.medra.app.widgets.DayWidgetReceiver", null as String?, null as String?), on) to WidgetDrawing.Hosted,
    Triple("another app's widget", Triple("com.example.clock/.ClockWidget", "naruto", null as String?), on) to WidgetDrawing.Hosted,
  )

  @Test
  fun everyKindOfWidgetGoesThroughOneRule() {
    for ((case, expected) in kinds) {
      val (name, place, settings) = case
      val (provider, app, mapped) = place
      assertEquals(name, expected, widgetDrawing(provider, app, mapped, appProvider, settings))
    }
  }

  private fun detail(widget: String?, written: Boolean) =
    MedraAppDetail(MedraApp("naruto", "Naruto", "sparkles", "tracker", "Tracker", widget = widget != null), program = "root = Reply([t])\nt = Text(\"page\")", widgetProgram = widget, widgetWritten = written)

  @Test
  fun aWidgetDrawsItsOwnWrittenProgramAndThePageItsScreen() {
    val written = detail("root = Reply([t])\nt = Text(\"widget\")", written = true)
    assertEquals("root = Reply([t])\nt = Text(\"widget\")", programOf(written, AppSurface.Widget))
    assertEquals(written.program, programOf(written, AppSurface.Page))
    // A template's own widget keeps its sector's snapshot; an app with its widget off has nothing to draw.
    assertNull(programOf(detail("root = Reply([t])\nt = Text(\"template\")", written = false), AppSurface.Widget))
    assertNull(programOf(detail(null, written = true), AppSurface.Widget))
  }

  @Test
  fun theNarutoPosterReadsAsOneFullPartWithItsPicture() {
    val library = Library.parse(File("../../../packages/library/generated/library.json").readText())
    val program = File("../../../packages/contract/fixtures/widget-poster.openui").readText()
    val session = OpenUiSessions.open(library, null) { }
    session.push(program)
    session.end()
    val piece = OpenUiMapper.screen(session).piece
    assertNotNull(piece)
    val part = wholeScreenPart(piece)
    assertNotNull("the poster fills the widget edge to edge", part)
    part as Piece.Sandbox
    assertTrue(part.html.contains("data-find") && part.html.contains("camino ninja"))
  }

  @Test
  fun aTapOnAPartAsksWhetherAnythingThereReacts() {
    val script = SandboxDocument.reactsAt(12.5f, 40f)
    assertTrue(script.contains("elementFromPoint(12.5,40.0)"))
    assertTrue(script.contains("button") && script.contains("[onclick]"))
  }
}
