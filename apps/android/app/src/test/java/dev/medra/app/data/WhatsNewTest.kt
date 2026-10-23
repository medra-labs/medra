package dev.medra.app.data

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.medra.app.R
import dev.medra.app.ui.connection.LineAction
import dev.medra.app.ui.connection.WhatsNewScreen
import dev.medra.app.ui.connection.updateNotice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * What a new version brings: read from `GET /app/latest`, offered from the line at the top before the update, and shown
 * once on the first open after it.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h740dp-xxhdpi")
class WhatsNewTest {
  @get:Rule val rule = createComposeRule()
  private val sha = "a".repeat(64)

  private val notes = WhatsNew("Cards for what agents do", listOf(WhatsNewItem("notebook-pen", "A note an agent writes shows in the chat."), WhatsNewItem("bell", "A question while you are away is a notification.")), listOf("/app/notes/cards.png"))

  @Test
  fun theNotesAreReadAndWhatCannotBeShownIsLeftOut() {
    val text = """{"version_code": 9, "version_name": "v9", "size": 1, "sha256": "$sha", "notes": "Cards",
      "whats_new": {"title": "Cards for what agents do", "items": [{"icon": "notebook-pen", "text": "A note an agent writes shows in the chat."}, {"icon": "bell", "text": "A question while you are away is a notification."}, {"icon": "x", "text": ""}],
      "images": ["/app/notes/cards.png", "https://elsewhere.example/x.png", "/app/notes/../medra.json"]}}"""
    assertEquals(notes, parseRelease(text)?.whatsNew)
    assertNull(parseRelease("""{"version_code": 9, "sha256": "$sha", "whats_new": {"title": "", "items": []}}""")?.whatsNew)
    assertNull(parseRelease("""{"version_code": 9, "sha256": "$sha"}""")?.whatsNew)
  }

  @Test
  fun theLineOffersTheNotesWhenThereAreSomeAndTheUpdateWhenNot() {
    val with = updateNotice(Reach.Reachable, UpdateState.Available(Release(9, "v9", 1, sha, whatsNew = notes)))
    assertEquals(LineAction.WhatsNew, with?.action)
    assertEquals(R.string.update_whats_new, with?.actionLabel)
    assertEquals(R.string.update_ready, with?.text)
    assertEquals(LineAction.Update, updateNotice(Reach.Reachable, UpdateState.Available(Release(9, "v9", 1, sha)))?.action)
  }

  @Test
  fun theNotesKeptAtTheUpdateShowOnceOnTheFirstOpenAfterIt() {
    val prefs = ApplicationProvider.getApplicationContext<android.content.Context>().getSharedPreferences("test-notes", 0)
    val kept = PrefsNotesKeeper(prefs)
    kept.keep(9, notes)
    // Still on the old version: not yet.
    assertNull(kept.due(8))
    assertEquals(notes, kept.due(9))
    // Once.
    assertNull(kept.due(9))
    // And still there to read again from About, on that version or a newer one with no notes of its own.
    assertEquals(notes, kept.last(9))
    assertEquals(notes, kept.last(10))
    assertNull(kept.last(8))
  }

  @Test
  fun thePageAfterTheUpdateShowsItsTitleAndItems() {
    rule.setContent { MaterialTheme { WhatsNewScreen(installed = notes, onBack = {}) } }
    rule.onNodeWithText("Cards for what agents do").assertExists()
    rule.onNodeWithText("Installed. This is what it brings").assertExists()
    rule.onNodeWithText("A question while you are away is a notification.").assertExists()
    rule.onNodeWithText("Done").assertExists()
  }
}
