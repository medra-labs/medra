package dev.medra.app.ui.feedback

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A line that does not fit ends in a fading edge, never an ellipsis (elastic-ui, USAGE section 6): keep it that way. */
class NoEllipsisTest {
  private fun sources(): List<File> {
    // Gradle runs the tests from the module's folder.
    val root = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
    return root.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
  }

  @Test fun noTextEndsInDots() {
    val files = sources()
    assertTrue("sources not found", files.isNotEmpty())
    val offenders = files.flatMap { file ->
      file.readLines().withIndex()
        // Comments may talk about the ellipsis; code may not use it.
        .filter { (_, line) -> "TextOverflow.Ellipsis" in line && !line.trimStart().startsWith("*") && !line.trimStart().startsWith("//") }
        .map { (i, _) -> "${file.name}:${i + 1}" }
    }
    assertEquals("Use FadingText instead of an ellipsis: $offenders", emptyList<String>(), offenders)
  }
}
