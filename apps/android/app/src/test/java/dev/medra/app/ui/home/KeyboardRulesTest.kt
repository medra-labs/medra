package dev.medra.app.ui.home

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyboardRulesTest {
  /** Files that may still read the keyboard themselves. Empty: everything goes through `KeyboardModifier.kt`. */
  private val notMovedYet = emptySet<String>()

  @Test
  fun nothingReadsTheKeyboardOutsideTheOneModifierOnceMoved() {
    val root = generateSequence(File("").absoluteFile) { it.parentFile }
      .map { File(it, "app/src/main/java/dev/medra/app") }.first { it.isDirectory }
    val offenders = root.walkTopDown().filter { it.extension == "kt" && it.name != "KeyboardModifier.kt" && it.name != "DockState.kt" }
      .filter { f -> f.readText().let { "imePadding()" in it.replace("import androidx.compose.foundation.layout.imePadding", "") || "WindowInsets.ime" in it } }
      .map { it.name }.toSet()
    assertTrue("These read the keyboard without keyboardRoom(): ${offenders - notMovedYet}", (offenders - notMovedYet).isEmpty())
    assertTrue("Moved already, take them off the list: ${notMovedYet - offenders}", (notMovedYet - offenders).isEmpty())
  }
}
