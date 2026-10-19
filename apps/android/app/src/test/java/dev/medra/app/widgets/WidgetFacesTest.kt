package dev.medra.app.widgets

import dev.medra.app.contract.Piece
import dev.medra.app.data.OpenUiMapper
import dev.medra.app.data.OpenUiSessions
import dev.medra.app.settings.WidgetSettings
import dev.openui.lang.Library
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The widget adapter, the refresh decisions and the links a widget opens. */
class WidgetFacesTest {
  private val library = Library.parse(File("../../../packages/library/generated/library.json").readText())

  private fun read(program: String): Piece? {
    val session = OpenUiSessions.open(library, null) { }
    session.push(program)
    session.end()
    return OpenUiMapper.screen(session).piece
  }

  // The widget programs as the backend fills them (GET /apps/{id}), for a tracker and a habit.
  private val tracker = "root = Reply([ring])\nring = Ring(0.75, \"Agua\", \"1.5 L / 2 L\")"
  private val habit = "root = Reply([ring, streak, log])\nring = Ring(1.0, \"Meditar\", \"1 / 1\")\nstreak = Stat(\"Racha\", \"3 días\")\n" +
    "log = Button(\"+1\", @ToAssistant(\"Meditar\" + \" \" + \"+1\", {\"app\": \"meditar\", \"entry\": {\"value\": 1}}))"

  @Test
  fun `a tracker's ring becomes the widget's ring`() {
    val face = appFace("agua", "Agua", "notebook-text", read(tracker), line = "1.5 L / 2 L")
    assertEquals(Figure.Ring(0.75, "Agua", "1.5 L / 2 L"), face.figure)
    assertNull(face.button)
    assertNull(face.extra)
  }

  @Test
  fun `a habit keeps its ring, its streak as a line and its button`() {
    val face = appFace("meditar", "Meditar", "repeat", read(habit), line = null, program = habit)
    assertTrue(face.figure is Figure.Ring)
    assertEquals("Racha · 3 días", face.extra)
    assertEquals("+1", face.button?.label)
    // The button keeps the statement of the program, so a tap logs exactly what the app page would.
    assertEquals("log", face.button?.statement)
  }

  @Test
  fun `a glass of water leads as the ring with its streak and its quick add`() {
    val water = "root = Reply([glass, streak, add])\nglass = Fill(0.5, \"1000 ml\", null, \"de 2000 ml\", \"glass\")\nstreak = Stat(\"Racha\", \"4 días\")\n" +
      "add = Button(\"+250 ml\", @ToAssistant(\"Agua\", {\"app\": \"agua\", \"entry\": {\"value\": 250}}))"
    val face = appFace("agua", "Agua", "droplet", read(water), line = null, program = water)
    assertEquals(Figure.Ring(0.5, "1000 ml", "de 2000 ml"), face.figure)
    assertEquals("Racha · 4 días", face.extra)
    assertEquals("add", face.button?.statement)
  }

  @Test
  fun `a stat or a progress leads when there is no ring`() {
    val stat = appFace("a", "A", "x", Piece.Group(children = listOf(Piece.Stat(label = "Pasos", value = "8 000"))), null)
    assertEquals(Figure.Stat("Pasos", "8 000"), stat.figure)
    val bar = appFace("a", "A", "x", Piece.Progress(label = "Hecho", value = 1.4), null)
    assertEquals(Figure.Progress("Hecho", 1.0), bar.figure)
  }

  @Test
  fun `a program the widget cannot draw falls back to the summary line`() {
    val face = appFace("a", "A", "x", Piece.Bars(values = listOf(1.0, 2.0), label = "Semana"), line = "12 días")
    assertNull(face.figure)
    assertEquals("12 días", face.line)
    // With no program at all (the app's widget is off), the line is still there.
    assertEquals("3 left", appFace("a", "A", "x", null, "3 left").line)
  }

  @Test
  fun `words lead only when nothing else does`() {
    assertEquals(Figure.Words("Hola"), appFace("a", "A", "x", Piece.Text(text = "Hola"), null).figure)
  }

  @Test
  fun `the ring's words show inside it only when they say something short the header does not`() {
    assertNull(ringLabel(Figure.Ring(0.5, "Agua", "1 L"), "Agua"))
    assertEquals("2 / 5", ringLabel(Figure.Ring(0.4, "2 / 5", null), "Compra"))
    assertNull(ringLabel(Figure.Ring(0.4, "Un texto muy largo", null), "Compra"))
  }

  @Test
  fun `a crowded narrow widget shrinks its ring so the button still fits, and a roomy one keeps its size`() {
    val crowded = appFace("meditar", "Meditar", "repeat", read(habit), line = null, program = habit)
    val plain = appFace("agua", "Agua", "notebook-text", read(tracker), line = null)
    val s = WidgetSettings(ringDp = 72, ringMinDp = 40)
    assertEquals(54, ringSizeDp(176f, crowded, s))
    assertEquals(72, ringSizeDp(176f, plain, s))
    assertEquals(40, ringSizeDp(100f, crowded, s))
    // The quiet updated line takes its room too.
    assertEquals(40, ringSizeDp(176f, crowded, s, updatedLine = true))
    assertEquals(54, ringSizeDp(192f, crowded, s, updatedLine = true))
    assertEquals(72, ringSizeDp(100f, crowded, s, wide = true))
    // A paused app shows no button, so its ring takes that room back.
    assertEquals(72, ringSizeDp(176f, crowded.copy(paused = true), s))
  }

  @Test
  fun `the day card gives its hero's icon, title and first sentence`() {
    val card = "root = Reply([hoy])\nhoy = Hero(\"sun\", \"Domingo, 18 de octubre\", \"Hoy no hay gimnasio. Mañana toca pierna.\")"
    val face = dayFace("2026-10-18", read(card), now = 5)!!
    assertEquals("sun", face.icon)
    assertEquals("Domingo, 18 de octubre", face.title)
    assertEquals("Hoy no hay gimnasio.", face.text)
    assertEquals(5, face.updatedAt)
  }

  @Test
  fun `a card with only text uses its first sentence as the title, and an empty one gives nothing`() {
    val face = dayFace("d", Piece.Text(text = "Nada pendiente hoy. Descansa."))!!
    assertEquals("Nada pendiente hoy.", face.title)
    assertNull(face.text)
    assertNull(dayFace("d", Piece.Group(children = emptyList())))
  }

  @Test
  fun `the updated line shows after a failed try or once the snapshot is old, never for a fresh one`() {
    val s = WidgetSettings(refreshMinutes = 30, staleAfterIntervals = 2)
    val now = 10 * 60 * 60_000L
    assertFalse(showsUpdatedAt(now - 5 * 60_000L, stale = false, now = now, settings = s))
    assertTrue(showsUpdatedAt(now - 5 * 60_000L, stale = true, now = now, settings = s))
    assertTrue(showsUpdatedAt(now - 61 * 60_000L, stale = false, now = now, settings = s))
    assertFalse(showsUpdatedAt(0, stale = true, now = now, settings = s))
  }

  @Test
  fun `the refresh runs only while a day or app widget exists, and never more often than WorkManager allows`() {
    assertEquals(RefreshPlan.None, refreshPlan(0, 0))
    assertEquals(RefreshPlan.Periodic(30), refreshPlan(1, 0))
    assertEquals(RefreshPlan.Periodic(30), refreshPlan(0, 2))
    assertEquals(RefreshPlan.Periodic(MIN_PERIODIC_MINUTES), refreshPlan(0, 1, WidgetSettings(refreshMinutes = 5)))
    assertEquals(RefreshPlan.Periodic(60), refreshPlan(0, 1, WidgetSettings(refreshMinutes = 60)))
  }

  @Test
  fun `an app shown on two widgets is read once, and a removed widget's app not at all`() {
    assertEquals(setOf("agua", "meditar"), appsToRead(mapOf(1 to "agua", 2 to "agua", 3 to "meditar", 4 to "pasos"), setOf(1, 2, 3)))
  }

  @Test
  fun `a widget's link opens a conversation, the Today page or one app, and nothing else`() {
    assertEquals(WidgetLaunch.Chat, parseLaunch("medra://chat"))
    assertEquals(WidgetLaunch.Today, parseLaunch("medra://today"))
    assertEquals(WidgetLaunch.App("agua"), parseLaunch("medra://app/agua"))
    assertNull(parseLaunch("medra://app/..%2Fsecret"))
    assertNull(parseLaunch("https://chat"))
    assertNull(parseLaunch("medra://settings"))
    assertNull(parseLaunch(null))
  }
}
