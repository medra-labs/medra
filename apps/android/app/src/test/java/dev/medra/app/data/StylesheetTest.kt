package dev.medra.app.data

import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The parts' stylesheet comes from the server, is kept on the phone, and falls back to the copy built into the APK. */
class StylesheetTest {
  private val builtIn = ":where(:root) { --ground: #eceef1; }\n:where(:root[data-theme=\"dark\"]) { --ground: #0b0c0e; }"
  private val served = ":where(:root) { --ground: #ffffff; }\n:where(:root[data-theme=\"dark\"]) { --ground: #000000; }"

  @Test
  fun withNothingKeptTheBuiltInCopyIsUsed() {
    val folder = Files.createTempDirectory("sheet").toFile()
    val sheet = Stylesheet(folder) { builtIn }
    assertEquals(builtIn, sheet.css.value)
    assertNull(sheet.tag())
  }

  @Test
  fun aNewCopyFromTheServerIsUsedAndKeptForTheNextStart() {
    val folder = Files.createTempDirectory("sheet").toFile()
    val sheet = Stylesheet(folder) { builtIn }
    assertTrue(sheet.take(Stylesheet.reply(200, served, "\"abc\"")))
    assertEquals(served, sheet.css.value)
    // The next start reads the kept copy and asks again with its tag.
    val again = Stylesheet(folder) { builtIn }
    assertEquals(served, again.css.value)
    assertEquals("\"abc\"", again.tag())
  }

  @Test
  fun theSameCopyAnErrorOrAnUnusableAnswerChangeNothing() {
    val folder = Files.createTempDirectory("sheet").toFile()
    val sheet = Stylesheet(folder) { builtIn }
    sheet.take(Stylesheet.reply(200, served, "\"abc\""))
    for (reply in listOf(Stylesheet.reply(304, "", null), Stylesheet.reply(500, "oops", null), Stylesheet.reply(200, "<html>a login page</html>", null), Stylesheet.reply(404, "", null))) {
      assertFalse(sheet.take(reply))
      assertEquals(served, sheet.css.value)
    }
    assertEquals(StylesheetReply.Same, Stylesheet.reply(304, "", null))
    assertEquals(StylesheetReply.Failed, Stylesheet.reply(200, "", null))
  }

  @Test
  fun aKeptCopyThatIsNotAStylesheetFallsBackToTheBuiltInOne() {
    val folder = Files.createTempDirectory("sheet").toFile()
    folder.resolve("medra.css").writeText("not css")
    folder.resolve("medra.css.tag").writeText("\"x\"")
    val sheet = Stylesheet(folder) { builtIn }
    assertEquals(builtIn, sheet.css.value)
    assertNull(sheet.tag())
  }
}
