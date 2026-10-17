package dev.medra.app.data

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

  @Test
  fun halfAValueDropsOnlyThatPieceAndDoesNotCrash() {
    val session = Session(library).also { it.push("root = Reply([Heading(\"Hi\"), Hero(\"sun\", \"Clear\", \"All day\", \"r") }
    val screen = OpenUiMapper.screen(session)
    assertEquals(listOf("Heading"), (screen.piece as Piece.Group).children.map { it::class.simpleName })
    assertTrue(screen.errors.any { it.code == "invalid-piece" })
  }
}
