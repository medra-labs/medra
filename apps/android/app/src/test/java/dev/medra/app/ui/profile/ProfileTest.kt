package dev.medra.app.ui.profile

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.medra.app.data.Preference
import dev.medra.app.data.PreferenceSaved
import dev.medra.app.data.ProfileClient
import dev.medra.app.data.ProfileListing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The server's GET /profile for an empty profile, as services/src/medra/profile.py writes it with the shipped settings. */
private const val EMPTY = """
{"preferences": [{"id": "name", "kind": "text", "value": null, "source": "default", "confidence": null, "changed": null, "default": null, "choices": [], "max_chars": 60, "multiline": false},
 {"id": "address", "kind": "text", "value": null, "source": "default", "confidence": null, "changed": null, "default": null, "choices": [], "max_chars": 80, "multiline": false},
 {"id": "language", "kind": "text", "value": null, "source": "default", "confidence": null, "changed": null, "default": null, "choices": [], "max_chars": 40, "multiline": false},
 {"id": "tone", "kind": "choice", "value": null, "source": "default", "confidence": null, "changed": null, "default": null, "choices": ["warm", "calm", "playful", "formal"], "max_chars": null, "multiline": false},
 {"id": "length", "kind": "choice", "value": null, "source": "default", "confidence": null, "changed": null, "default": null, "choices": ["short", "medium", "long"], "max_chars": null, "multiline": false},
 {"id": "visual", "kind": "choice", "value": null, "source": "default", "confidence": null, "changed": null, "default": null, "choices": ["words", "mixed", "visual"], "max_chars": null, "multiline": false},
 {"id": "directness", "kind": "choice", "value": null, "source": "default", "confidence": null, "changed": null, "default": null, "choices": ["direct", "balanced", "gentle"], "max_chars": null, "multiline": false},
 {"id": "more", "kind": "text", "value": null, "source": "default", "confidence": null, "changed": null, "default": null, "choices": [], "max_chars": 500, "multiline": true},
 {"id": "something_new", "kind": "choice", "value": "a", "source": "learned", "confidence": 0.6, "choices": ["a", "b"]}],
 "proposals": [], "prompt": ""}
"""

/** The profile screen as the server's answer reads, and a change shown as the server stored it, never as it was typed. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h740dp-xxhdpi")
class ProfileTest {
  @get:Rule val rule = createComposeRule()

  @Before fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())

  @After fun reset() = Dispatchers.resetMain()

  private val listing = ProfileClient.listing(EMPTY)

  /** Stands in for the server: it tidies a text as the server does (spaces collapsed) and says what the agents read. */
  private class FakeApi(var listing: ProfileListing) : ProfileApi {
    val sent = ArrayList<Pair<String, String?>>()
    var refuse = false

    override suspend fun read() = listing

    override suspend fun set(id: String, value: String?): PreferenceSaved? {
      sent += id to value
      if (refuse) return null
      val stored = value?.split(Regex("\\s+"))?.joinToString(" ")
      val pref = listing.preferences.first { it.id == id }.copy(value = stored, source = if (stored == null) "default" else "person")
      listing = listing.copy(preferences = listing.preferences.map { if (it.id == id) pref else it })
      return PreferenceSaved(pref, "From the profile the person keeps for you: ${listing.preferences.filter { it.value != null }.joinToString(" ") { "${it.id}=${it.value}" }}")
    }
  }

  @Test
  fun every_shipped_preference_and_choice_has_its_words_and_an_unknown_one_still_shows() {
    for (pref in listing.preferences.filter { it.id != "something_new" }) {
      assertNotNull(pref.id, titleOf(pref.id))
      for (choice in pref.choices) assertNotNull("${pref.id}.$choice", choiceOf(pref.id, choice))
    }
    assertEquals(listOf(ProfileGroup.You, ProfileGroup.Answers), grouped(listing.preferences).map { it.first })
    assertEquals(listOf("name", "address", "language", "more"), grouped(listing.preferences).first().second.map(Preference::id))
  }

  @Test
  fun a_text_is_saved_and_the_row_shows_what_the_server_stored() {
    val api = FakeApi(listing)
    val model = ProfileViewModel(api)
    rule.setContent {
      val state by model.state.collectAsStateWithLifecycle()
      MaterialTheme { ProfileContent(state, {}, model::toggle, model::choose, model::save) }
    }
    rule.onNodeWithTag("value:name", useUnmergedTree = true).assertTextEquals("Not set")
    rule.onNodeWithTag("profile-told", useUnmergedTree = true).assertTextEquals("You have not told them anything yet, so they answer as they usually do.")
    rule.onNodeWithText("How to address you").performClick()
    rule.onNodeWithTag("field:address").performTextReplacement("Jose,   de tú")
    rule.onNodeWithTag("save:address").performClick()
    rule.waitForIdle()
    assertEquals(listOf("address" to "Jose,   de tú"), api.sent)
    // What the server kept, not what was typed; the editor folded back.
    rule.onNodeWithTag("value:address", useUnmergedTree = true).assertTextEquals("Jose, de tú")
    rule.onNodeWithTag("field:address").assertDoesNotExist()
    rule.onNodeWithTag("profile-told", useUnmergedTree = true).performScrollTo().assertTextEquals("From the profile the person keeps for you: address=Jose, de tú something_new=a")
  }

  @Test
  fun a_choice_is_kept_on_tap_and_a_refused_one_says_so_and_stays_as_it_was() {
    val api = FakeApi(listing)
    val model = ProfileViewModel(api)
    rule.setContent {
      val state by model.state.collectAsStateWithLifecycle()
      MaterialTheme { ProfileContent(state, {}, model::toggle, model::choose, model::save) }
    }
    rule.onNodeWithText("Tone").performScrollTo().performClick()
    rule.onNodeWithTag("none:tone").assertIsSelected()
    rule.onNodeWithTag("option:tone:warm").performScrollTo().performClick()
    rule.waitForIdle()
    assertEquals(listOf("tone" to "warm"), api.sent)
    rule.onNodeWithTag("option:tone:warm").assertIsSelected()
    rule.onNodeWithTag("none:tone").assertIsNotSelected()
    rule.onNodeWithTag("value:tone", useUnmergedTree = true).assertTextEquals("Warm")

    api.refuse = true
    rule.onNodeWithTag("option:tone:formal").performScrollTo().performClick()
    rule.waitForIdle()
    rule.onNodeWithText("It could not be saved. Try again.").performScrollTo().assertExists()
    rule.onNodeWithTag("option:tone:warm").assertIsSelected()
    // A preference the app does not know yet is shown by its id, and a learned value says so.
    rule.onNodeWithTag("value:something_new", useUnmergedTree = true).performScrollTo().assertTextEquals("Learned · a")
  }
}
