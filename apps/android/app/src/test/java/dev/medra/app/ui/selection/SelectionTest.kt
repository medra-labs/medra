package dev.medra.app.ui.selection

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.medra.app.settings.MoreAction
import dev.medra.app.settings.SelectionSettings
import dev.medra.app.ui.motion.WordsIn
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Selecting text in Medra (docs/DECISIONS.md, "Selecting text keeps the system's menu and adds Curio's two actions"): which
 * word a tap means, what the bar and More hold, where the glance goes, and that Explain reads the selection without
 * touching the person's clipboard.
 */
@RunWith(AndroidJUnit4::class)
class SelectionTest {
  @get:Rule val compose = createComposeRule()

  @Test
  fun a_tap_means_the_word_under_it_in_any_script() {
    val text = "Copérnico propuso un modelo heliocéntrico, l'aigua y co-op."
    val cases = listOf(
      0 to "Copérnico", 4 to "Copérnico", 9 to "Copérnico", // just past the end still means it
      30 to "heliocéntrico", 41 to "heliocéntrico",
      text.indexOf("aigua") to "l'aigua", text.indexOf("-op") + 1 to "co-op",
      text.indexOf(' ') + 1 to "propuso",
    )
    cases.forEach { (at, word) -> assertEquals("at $at", word, wordAt(text, at)?.let { text.substring(it) }) }
    assertNull(wordAt(text, text.length + 3))
    assertNull(wordAt("  , ", 1))
    assertNull(wordAt("", 0))
  }

  @Test
  fun the_bar_is_copy_select_all_explain_ask_and_more_all_equal() {
    assertEquals(listOf(BarAction.Copy, BarAction.SelectAll, BarAction.Explain, BarAction.Ask, BarAction.More), barActions(true, true, true, 5))
    // Where Medra cannot explain (no selection to read, or no place for it) the bar is the system's.
    assertEquals(listOf(BarAction.Copy, BarAction.SelectAll), barActions(true, true, false, 0))
    assertEquals(listOf(BarAction.SelectAll, BarAction.More), barActions(false, true, true, 1))
  }

  @Test
  fun more_holds_the_settings_actions_in_order_then_the_systems_own() {
    val translate = MoreItem.System("Traducir") {}
    val items = moreItems(listOf(MoreAction.Listen, MoreAction.Share, MoreAction.Listen), listOf(translate))
    assertEquals(listOf(MoreItem.Medra(MoreAction.Listen), MoreItem.Medra(MoreAction.Share), translate), items)
    assertEquals(listOf(MoreAction.Share, MoreAction.Search, MoreAction.Listen, MoreAction.Remind, MoreAction.Save), SelectionSettings().more)
    // Every action has an icon of Medra's set.
    MoreAction.entries.forEach { assertTrue(moreIcon(it).isNotBlank()) }
  }

  @Test
  fun the_glance_opens_under_the_text_or_above_it_when_there_is_no_room() {
    val screen = 2000
    assertEquals(512, glanceTop(Rect(0f, 400f, 100f, 500f), 300, screen, 12, 40))
    // Near the bottom it goes above the text.
    assertEquals(1500 - 12 - 300, glanceTop(Rect(0f, 1500f, 100f, 1800f), 300, screen, 12, 40))
    // Taller than either side, it stays inside the screen.
    assertEquals(40, glanceTop(Rect(0f, 100f, 100f, 1950f), 1950, screen, 12, 40))
  }

  @Test
  fun explain_reads_the_selection_and_the_clipboard_is_left_alone() = runTest {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val written = ArrayList<String?>()
    val real = object : Clipboard {
      override suspend fun getClipEntry(): ClipEntry? = null
      override suspend fun setClipEntry(clipEntry: ClipEntry?) { written += clipEntry?.text() }
      override val nativeClipboard: ClipboardManager = context.getSystemService(ClipboardManager::class.java)
    }
    val capturing = CapturingClipboard(real)
    val taken = capturing.take(1000) { kotlinx.coroutines.runBlocking { capturing.setClipEntry(clipOf("heliocéntrico")) } }
    assertEquals("heliocéntrico", taken)
    assertTrue(written.isEmpty())
    // A copy the person makes still reaches the phone's clipboard.
    capturing.setClipEntry(clipOf("Copérnico"))
    assertEquals(listOf("Copérnico"), written)
  }

  @Test
  fun a_tap_on_a_word_explains_it_in_its_text() {
    val text = "Copérnico propuso un modelo heliocéntrico."
    val asked = ArrayList<Pair<String, String?>>()
    compose.setContent {
      MaterialTheme {
        CompositionLocalProvider(LocalSelectionActions provides SelectionActions(explain = { word, around, _ -> asked += word to around }, ask = {}, say = {})) {
          MedraSelectable(text) { WordsIn(text, MaterialTheme.typography.bodyLarge, animate = false) }
        }
      }
    }
    compose.onNodeWithText(text).performTouchInput { down(centerLeft.copy(x = centerLeft.x + 8f)); up() }
    compose.waitForIdle()
    assertEquals(listOf("Copérnico" to text), asked)
  }
}
