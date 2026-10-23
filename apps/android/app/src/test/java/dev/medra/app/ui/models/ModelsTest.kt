package dev.medra.app.ui.models

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.medra.app.data.ChatCard
import dev.medra.app.data.ChatCards
import dev.medra.app.data.ModelCost
import dev.medra.app.data.ModelRole
import dev.medra.app.data.ModelsClient
import dev.medra.app.data.ModelsListing
import dev.medra.app.data.ServerModel
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

private const val LISTING = """
{"models":[{"name":"default","label":"default","provider":"deepseek","model":"deepseek-flash","vision":false,"cost":{"input":0.28,"output":0.42,"currency":"USD"}},
           {"name":"strong","label":"Pro","provider":"deepseek","model":"deepseek-v4-pro","vision":true,"cost":null}],
 "roles":[{"id":"agent:general","kind":"agent","agent":"general","name":"Medra","model":"default","default":"default","chosen":null,"fallbacks":[]},
          {"id":"routines","kind":"routines","agent":null,"name":null,"model":null,"default":null,"chosen":null,"fallbacks":[]},
          {"id":"day_card","kind":"day_card","model":"default","default":"default","chosen":null,"fallbacks":["strong"]},
          {"id":"app_planner","kind":"app_planner","model":"default","default":"default","chosen":null},
          {"id":"app_builder","kind":"app_builder","model":"default","default":"default","chosen":null},
          {"id":"app_live","kind":"app_live","model":"default","default":"default","chosen":null},
          {"id":"titler","kind":"titler","model":"default","default":"default","chosen":null},
          {"id":"in_app","kind":"something_new","model":"default","default":"default","chosen":null}]}
"""

/** The Models screen as the server's listing reads, each kind of role in its group, and a choice shown as the server kept it. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h740dp-xxhdpi")
class ModelsTest {
  @get:Rule val rule = createComposeRule()

  @Before fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())

  @After fun reset() = Dispatchers.resetMain()

  private val listing = ModelsClient.listing(LISTING)

  @Test
  fun every_kind_of_role_has_a_group_and_an_unknown_one_goes_to_the_background() {
    val groups = listing.roles.associate { it.kind to groupOf(it) }
    assertEquals(
      mapOf(
        "agent" to RoleGroup.Talk, "routines" to RoleGroup.Background, "day_card" to RoleGroup.Background, "titler" to RoleGroup.Background,
        "something_new" to RoleGroup.Background, "app_planner" to RoleGroup.Apps, "app_builder" to RoleGroup.Apps, "app_live" to RoleGroup.Apps,
      ),
      groups,
    )
    assertEquals(listOf(RoleGroup.Talk, RoleGroup.Background, RoleGroup.Apps), grouped(listing.roles).map { it.first })
  }

  @Test
  fun a_model_is_shown_by_its_label_and_its_rough_cost() {
    assertEquals("Pro", labelOf("strong", listing.models))
    assertEquals("gone", labelOf("gone", listing.models))
    // Each kind of name a model can have in the settings: what it is called on the screen, and the alias under it.
    val table = listOf(
      ServerModel("default", "default", "deepseek", "deepseek-chat") to ("deepseek-chat" to "default"),
      ServerModel("strong", "Pro", "deepseek", "deepseek-v4-pro") to ("Pro" to "strong"),
      ServerModel("deepseek-chat", "deepseek-chat", "deepseek", "deepseek-chat") to ("deepseek-chat" to null),
      ServerModel("local", "", "ollama", "") to ("local" to null),
    )
    for ((model, shown) in table) assertEquals(model.name, shown, shownName(model) to aliasOf(model))
    assertEquals("deepseek-flash", labelOf("default", listing.models))
    assertEquals("0.28 / 0.42 USD", costText(ModelCost(0.28, 0.42), Locale.US))
    assertEquals("1 / 2.5 EUR", costText(ModelCost(1.0, 2.5, "EUR"), Locale.US))
  }

  @Test
  fun a_fallback_reads_as_a_model_card() {
    val card = ChatCards.of(Json.parseToJsonElement("""{"type":"card","kind":"model","from":"strong","to":"default","reason":"timeout"}""").jsonObject)
    assertEquals(ChatCard.ModelSwitch("strong", "default", "timeout"), card)
  }

  private class FakeApi(var listing: ModelsListing) : ModelsApi {
    val chosen = ArrayList<Pair<String, String?>>()
    var refuse = false

    override suspend fun list() = listing

    override suspend fun choose(role: String, model: String?): ModelRole? {
      chosen += role to model
      if (refuse) return null
      return listing.roles.first { it.id == role }.copy(chosen = model, model = model ?: "default")
    }
  }

  @Test
  fun choosing_a_model_opens_in_place_and_shows_what_the_server_kept() {
    val api = FakeApi(listing)
    val model = ModelsViewModel(api)
    rule.setContent {
      val state by model.state.collectAsStateWithLifecycle()
      MaterialTheme { ModelsContent(state, {}, model::toggle, model::choose) }
    }
    val role = "role:agent:general"
    rule.onNodeWithText("Medra").assertExists()
    rule.onNodeWithText("Conversation titles").performScrollTo().assertExists()
    rule.onNodeWithTag("$role-trigger").performScrollTo().performClick()
    rule.onNodeWithTag("$role-item-default").assertIsSelected()
    rule.onNodeWithText("deepseek · deepseek-v4-pro · set up as strong · sees images").assertExists()
    rule.onNodeWithText("deepseek · set up as default · ≈ 0.28 / 0.42 USD per million tokens").assertExists()
    // The default says which model it is, not the name it has in the settings.
    rule.onNodeWithText("deepseek-flash, as set on the server").assertExists()
    // The search finds a model by its model's name too, as every searchable list does.
    rule.onNodeWithTag("$role-search").performTextInput("v4")
    rule.onNodeWithTag("$role-item-default").assertDoesNotExist()
    rule.onNodeWithTag("$role-item-model:strong").performClick()
    rule.waitForIdle()
    assertEquals(listOf("agent:general" to "strong"), api.chosen)
    // Picked, it folds and says what the server kept.
    rule.onNodeWithTag("$role-trigger").assertTextContains("Pro")
    rule.onNodeWithTag("$role-trigger").performClick()
    rule.onNodeWithTag("$role-item-model:strong").assertIsSelected()
    rule.onNodeWithTag("$role-item-default").assertIsNotSelected()

    api.refuse = true
    rule.onNodeWithTag("$role-item-default").performClick()
    rule.waitForIdle()
    rule.onNodeWithText("It could not be saved. Try again.").assertExists()
    rule.onNodeWithTag("$role-trigger").assertTextContains("Pro")
  }
}
