package dev.medra.app.ui.profile

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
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
 {"id": "style", "kind": "choice", "value": null, "source": "default", "confidence": null, "changed": null, "default": null, "choices": ["warm", "professional", "direct", "explanatory", "playful"], "max_chars": null, "multiline": false},
 {"id": "length", "kind": "choice", "value": null, "source": "default", "confidence": null, "changed": null, "default": null, "choices": ["short", "medium", "long"], "max_chars": null, "multiline": false},
 {"id": "visual", "kind": "choice", "value": null, "source": "default", "confidence": null, "changed": null, "default": null, "choices": ["words", "mixed", "visual"], "max_chars": null, "multiline": false},
 {"id": "about", "kind": "text", "value": null, "source": "default", "confidence": null, "changed": null, "default": null, "choices": [], "max_chars": 1500, "multiline": true},
 {"id": "answers", "kind": "text", "value": null, "source": "default", "confidence": null, "changed": null, "default": null, "choices": [], "max_chars": 1500, "multiline": true},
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
    // Every shipped preference has its place, and one the app does not know yet goes in the last section.
    val sections = sectionsOf(listing.preferences)
    assertEquals(listOf("style", "you", "answers"), sections.map { it.first })
    assertEquals(listOf("name", "address", "language", "about"), sections[1].second.map(Preference::id))
    assertEquals(listOf("answers", "length", "visual", "something_new"), sections[2].second.map(Preference::id))
    for (choice in listOf<String?>(null) + listing.preferences.first { it.id == "style" }.choices) assertNotNull("style hint $choice", styleHintOf(choice))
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
    rule.onNodeWithText("How to address you").performScrollTo().performClick()
    // The actions are icons with their names for TalkBack, not words.
    rule.onNodeWithContentDescription("Cancel").assertExists()
    rule.onNodeWithTag("field:address").performTextReplacement("Jose,   de tú")
    rule.onNodeWithTag("save:address").performScrollTo().performClick()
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
    // The base style folds like the rest: closed it says "Default", open it shows every style.
    rule.onNodeWithTag("value:style", useUnmergedTree = true).assertTextEquals("Default")
    rule.onNodeWithTag("none:style").assertDoesNotExist()
    rule.onNodeWithTag("value:style", useUnmergedTree = true).performScrollTo().performClick()
    rule.onNodeWithTag("none:style").assertIsSelected()
    rule.onNodeWithTag("option:style:warm").performScrollTo().performClick()
    rule.waitForIdle()
    assertEquals(listOf("style" to "warm"), api.sent)
    rule.onNodeWithTag("option:style:warm").assertIsSelected()
    rule.onNodeWithTag("none:style").assertIsNotSelected()

    api.refuse = true
    rule.onNodeWithTag("option:style:professional").performScrollTo().performClick()
    rule.waitForIdle()
    rule.onNodeWithText("It could not be saved. Try again.").performScrollTo().assertExists()
    rule.onNodeWithTag("option:style:warm").assertIsSelected()
    // A preference the app does not know yet is shown by its id, and a learned value says so.
    rule.onNodeWithTag("value:something_new", useUnmergedTree = true).performScrollTo().assertTextEquals("Learned · a")
  }

  @Test
  fun the_language_is_picked_from_languages_named_in_their_own_language() {
    // A language written before the list existed is found in it; one that is not there is offered first, chosen.
    assertEquals("Español", languageChoices("español").first())
    assertEquals(listOf("Klingon", "Español"), languageChoices("Klingon").take(2))
    // Every way of writing a language is that language: its own name, a code, a tag, its name in English.
    val list = languageList(null)
    for (written in listOf("Español", "español", "es", "ES", "es-ES", "es_ES", "Spanish", "spanish")) {
      assertEquals(written, "Español", languageShown(written, list))
      assertEquals(written, "Español", languageChoices(written).first())
    }
    assertEquals("Klingon", languageShown("Klingon", list))
    assertEquals("e", languageShown("e", list))
    val api = FakeApi(listing.copy(preferences = listing.preferences.map { if (it.id == "language") it.copy(value = "español", source = "person") else it }))
    val model = ProfileViewModel(api)
    rule.setContent {
      val state by model.state.collectAsStateWithLifecycle()
      MaterialTheme { ProfileContent(state, {}, model::toggle, model::choose, model::save) }
    }
    rule.onNodeWithText("Language").performScrollTo().performClick()
    // The picker shows what is chosen, and opens into a search over every language.
    rule.onNodeWithTag("languages-trigger").performScrollTo().assertTextContains("Español").performClick()
    rule.onNodeWithTag("languages-item-language:Español").assertIsSelected()
    rule.onNodeWithTag("languages-item-language:English").assertIsNotSelected()
    // Typed in Spanish, in English or in its own words, the search finds it.
    rule.onNodeWithTag("languages-search").performTextReplacement("catalan")
    rule.onNodeWithTag("languages-item-language:Català").assertExists()
    rule.onNodeWithTag("languages-item-language:Español").assertDoesNotExist()
    rule.onNodeWithTag("languages-item-language:Català").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
    rule.waitForIdle()
    assertEquals(listOf("language" to "Català"), api.sent)
    rule.onNodeWithTag("languages-trigger").performScrollTo().assertTextContains("Català")
    rule.onNodeWithTag("none:language").performScrollTo().performClick()
    rule.waitForIdle()
    rule.onNodeWithTag("value:language", useUnmergedTree = true).assertTextEquals("Automatic")
  }

  @Test
  fun every_language_is_offered_in_its_own_name_and_found_by_its_name_in_spanish_and_english() {
    val all = languageList(null)
    assertEquals(listOf("Español", "English", "Català", "Galego", "Euskara", "Português", "Français", "Deutsch", "Italiano"), all.take(9).map { it.name })
    assert(all.size > 60) { "only ${all.size} languages" }
    assertEquals(all.size, all.map { it.name.lowercase() }.distinct().size)
    val items = all.map { dev.medra.app.ui.components.PickerItem(it.name, it.name, null, it.otherNames) }
    fun found(query: String) = dev.medra.app.ui.components.PickerSearch.filter(query, items).map { it.key }
    assertEquals("Deutsch", found("alemán").first())
    assertEquals("Deutsch", found("german").first())
    assertEquals("Deutsch", found("deu").first())
    assertEquals("Euskara", found("euskera").first())
    assert("日本語" in found("japones")) { found("japones").toString() }
    assertEquals(emptyList<String>(), found("klingon"))
  }

  @Test
  fun what_medra_knows_is_one_tap_away() {
    var opened = 0
    rule.setContent { MaterialTheme { ProfileContent(ProfileState(listing, loading = false), {}, {}, { _, _ -> }, { _, _ -> true }, onKnown = { opened++ }) } }
    rule.onNodeWithTag("profile-known").performScrollTo().performClick()
    assertEquals(1, opened)
  }
}
