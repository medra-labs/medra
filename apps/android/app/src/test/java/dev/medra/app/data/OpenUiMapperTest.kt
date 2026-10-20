package dev.medra.app.data

import dev.medra.app.contract.Better
import dev.medra.app.contract.ColumnKind
import dev.medra.app.contract.CompareRow
import dev.medra.app.contract.Piece
import dev.openui.lang.Library
import dev.openui.lang.Session
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A screen written the way a model would write it becomes the same pieces the scenarios use. */
class OpenUiMapperTest {
  private val library = Library.parse(File("../../../packages/library/generated/library.json").readText())

  private fun session(text: String) = Session(library).also { it.push(text); it.end() }

  @Test
  fun aReplyOfPiecesBecomesAGroupOfPieces() {
    val screen = OpenUiMapper.screen(
      session(
        """
        root = Reply([head, row])
        head = Heading("Good morning", 1)
        row = Row("Databases", null, "Room 4", "11:30")
        """.trimIndent(),
      ),
    )
    assertEquals(emptyList<String>(), screen.errors.map { it.code })
    val reply = screen.piece as Piece.Group
    assertEquals(listOf("Heading", "Row"), reply.children.map { it::class.simpleName })
    assertEquals("Databases", (reply.children[1] as Piece.Row).title)
  }

  @Test
  fun aPressedButtonKeepsItsStatementAndTheTapReachesTheHost() {
    val events = ArrayList<String>()
    val session = Session(library, onEvent = { events += it.humanFriendlyMessage }).also {
      it.push("root = Reply([go])\ngo = Button(\"Book it\", @ToAssistant(\"book the room\"))")
      it.end()
    }
    val button = (OpenUiMapper.screen(session).piece as Piece.Group).children.single() as Piece.Button
    assertNotNull(button.id)
    session.click(button.id!!)
    assertTrue(events.toString(), events.any { "book the room" in it })
  }

  @Test
  fun aPieceWithoutItsRequiredFieldsIsLeftOut() {
    val screen = OpenUiMapper.screen(session("root = Reply([Stat(\"Average\")])"))
    assertEquals(emptyList<Piece>(), (screen.piece as Piece.Group).children)
    assertEquals(listOf("missing-required"), screen.errors.map { it.code })
  }

  @Test
  fun everySampleReadsWithoutErrors() {
    val samples = File("../../../packages/library/samples").listFiles { f -> f.extension == "openui" }.orEmpty()
    assertTrue(samples.isNotEmpty())
    samples.forEach { f ->
      val screen = OpenUiMapper.screen(session(f.readText()))
      assertEquals(f.name, emptyList<String>(), screen.errors.map { it.code })
      assertNotNull(f.name, screen.piece)
    }
  }

  private fun only(text: String): Piece {
    val screen = OpenUiMapper.screen(session(text))
    assertEquals(emptyList<String>(), screen.errors.map { it.code })
    return (screen.piece as Piece.Group).children.single()
  }

  @Test
  fun anOldTableReadsAsBeforeWithNoOptions() {
    val t = only("root = Reply([t])\nt = Table([\"Planeta\", \"Diámetro\"], [[\"Tierra\", \"12.742 km\"]], \"Planetas\")") as Piece.Table
    assertEquals(Piece.Table(columns = listOf("Planeta", "Diámetro"), rows = listOf(listOf("Tierra", "12.742 km")), caption = "Planetas"), t)
  }

  @Test
  fun everyOptionOfATableReadsInItsPlace() {
    val t = only(
      "root = Reply([t])\nt = Table([\"Planeta\", \"Diámetro\", \"Luz\", \"Lunas\", \"Nota\"], [[\"Tierra\", \"12.742 km\", \"8 min\", \"1\", \"la nuestra\"]], null, [\"text\", \"bar\", \"less\", \"more\", \"number\"], 0, true, 4)",
    ) as Piece.Table
    assertEquals(listOf(ColumnKind.Text, ColumnKind.Bar, ColumnKind.Less, ColumnKind.More, ColumnKind.Number), t.kinds)
    assertEquals(0, t.highlight)
    assertEquals(true, t.cards)
    assertEquals(4, t.fold)
    assertEquals(null, t.caption)
  }

  @Test
  fun aKindTheTableDoesNotKnowIsReportedAndTheTableStays() {
    val screen = OpenUiMapper.screen(session("root = Reply([t])\nt = Table([\"A\", \"B\"], [[\"x\", \"1\"]], null, [\"text\", \"rainbow\"])"))
    val t = (screen.piece as Piece.Group).children.single() as Piece.Table
    assertEquals(listOf(ColumnKind.Text), t.kinds)
    assertTrue(screen.errors.any { it.code == "type-mismatch" })
  }

  @Test
  fun anOldCompareReadsAsBeforeWithNoOptions() {
    val c = only("root = Reply([c])\nc = Compare([\"iPhone 15\", \"Pixel 8\"], [{label: \"Pantalla\", values: [\"60 Hz\", \"120 Hz\"], best: 1}])") as Piece.Compare
    assertEquals(Piece.Compare(columns = listOf("iPhone 15", "Pixel 8"), rows = listOf(CompareRow("Pantalla", listOf("60 Hz", "120 Hz"), best = 1))), c)
  }

  @Test
  fun everyOptionOfACompareReadsInItsPlace() {
    val c = only(
      """
      root = Reply([c])
      c = Compare(["iPhone 15", "Pixel 8"], [{label: "Batería", values: ["3.349 mAh", "4.575 mAh"], better: "more"}, {label: "Precio", values: ["800 €", "600 €"], better: "less"}, {label: "Vídeo", values: ["El mejor", "Correcto"], best: 0}], ["si grabas mucho vídeo", "si quieres batería"], 2)
      """.trimIndent(),
    ) as Piece.Compare
    assertEquals(listOf(Better.More, Better.Less, null), c.rows.map { it.better })
    assertEquals(listOf("si grabas mucho vídeo", "si quieres batería"), c.verdict)
    assertEquals(2, c.fold)
  }

  @Test
  fun halfAValueDropsOnlyThatPieceAndDoesNotCrash() {
    val session = Session(library).also { it.push("root = Reply([Heading(\"Hi\"), Hero(\"sun\", \"Clear\", \"All day\", \"r") }
    val screen = OpenUiMapper.screen(session)
    assertEquals(listOf("Heading"), (screen.piece as Piece.Group).children.map { it::class.simpleName })
    assertTrue(screen.errors.any { it.code == "invalid-piece" })
  }
}
