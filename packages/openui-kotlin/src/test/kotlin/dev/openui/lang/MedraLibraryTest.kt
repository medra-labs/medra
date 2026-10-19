package dev.openui.lang

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The library generated from Medra's contract reads and validates a screen the way a model would write it. */
class MedraLibraryTest {
  private val library = Library.parse(File("../library/generated/library.json").readText())

  private fun tree(text: String) = OpenUiParser.parse(text, library).let { p -> p.summary(final = true).tree(p.render(final = true).root).toString() }

  @Test
  fun everyPieceIsAComponent() {
    assertTrue("Timeline" in library.components && "Card" in library.components && "Detail" in library.components)
    // Maps are left out of the library on purpose: the model is not given the names.
    assertFalse("Map" in library.components)
    assertEquals(41, library.components.size)
  }

  @Test
  fun aScreenWithAnActionParses() {
    val program = OpenUiParser.parse(
      """
      root = Card([head, row, go], "Today")
      head = Heading("Good morning", 1)
      row = Row("Databases", null, "Room 4", "11:30")
      go = Button("Book it", @ToAssistant("book the room"))
      """.trimIndent(),
      library,
    )
    val rendered = program.render(final = true)
    assertEquals(emptyList(), rendered.errors.map { it.code })
    assertTrue(program.summary(final = true).tree(rendered.root).toString().contains("Databases"))
  }

  @Test
  fun aMissingRequiredPropIsReportedAndThePieceDropped() {
    val program = OpenUiParser.parse("root = Card([Stat(\"Average\")])", library)
    assertEquals(listOf("missing-required"), program.render(final = true).errors.map { it.code })
  }
}
