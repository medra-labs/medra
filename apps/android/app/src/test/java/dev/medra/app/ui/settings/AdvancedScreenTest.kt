package dev.medra.app.ui.settings

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.medra.app.data.ServerSetting
import dev.medra.app.data.SettingChange
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Avanzado: a change shows what the server read back, a refused one says why, and what stays on the server says so. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h740dp-xxhdpi")
class AdvancedScreenTest {
  @get:Rule val rule = createComposeRule()

  @Before fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())

  @After fun reset() = Dispatchers.resetMain()

  /** Stands in for the server: it keeps a number at least 0 and says no otherwise, as overrides.py does. */
  private class FakeApi : ServerSettingsApi {
    var settings =
      listOf(
        ServerSetting("web_enabled", "Whether agents may search the web.", "switch", editable = true, value = JsonPrimitive(true), base = JsonPrimitive(true)),
        ServerSetting("max_tool_rounds", "How many times in one turn the model may ask for tools.", "number", editable = true, value = JsonPrimitive(4), base = JsonPrimitive(4), ge = 0.0),
        ServerSetting("auth_required", "Every request needs a device token.", "switch", editable = false, reason = "security", value = JsonPrimitive(true)),
      )
    val sent = ArrayList<Pair<String, JsonElement>>()

    override suspend fun list() = settings

    override suspend fun change(name: String, value: JsonElement): SettingChange {
      sent += name to value
      if ((value as? JsonPrimitive)?.longOrNull?.let { it < 0 } == true) return SettingChange.Refused("max_tool_rounds: Input should be greater than or equal to 0")
      val row = settings.first { it.name == name }
      val kept = row.copy(value = if (value == JsonNull) row.base else value, changed = value != JsonNull)
      settings = settings.map { if (it.name == name) kept else it }
      return SettingChange.Kept(kept)
    }
  }

  @Test
  fun a_switch_a_number_and_a_setting_kept_on_the_server() {
    val api = FakeApi()
    val model = AdvancedViewModel(api)
    rule.setContent {
      val state by model.state.collectAsStateWithLifecycle()
      MaterialTheme { AdvancedContent(state, {}, model::toggle, model::pick, model::change) }
    }
    rule.onNodeWithTag("switch:web_enabled", useUnmergedTree = true).assertIsOn().performClick()
    rule.waitForIdle()
    assertEquals(listOf("web_enabled" to JsonPrimitive(false)), api.sent)
    rule.onNodeWithTag("switch:web_enabled", useUnmergedTree = true).assertIsOff()

    rule.onNodeWithText("max tool rounds").performClick()
    rule.onNodeWithTag("field:max_tool_rounds").performTextReplacement("-1")
    rule.onNodeWithTag("save:max_tool_rounds").performClick()
    rule.waitForIdle()
    rule.onNodeWithText("max_tool_rounds: Input should be greater than or equal to 0").assertExists()
    rule.mainClock.advanceTimeBy(5_000) // the button tells how it went, then is itself again
    rule.onNodeWithTag("field:max_tool_rounds").performTextReplacement("6")
    rule.onNodeWithTag("save:max_tool_rounds").performClick()
    rule.waitForIdle()
    rule.onNodeWithTag("value:max_tool_rounds", useUnmergedTree = true).assertTextEquals("6")
    rule.onAllNodesWithText("Changed from the phone").assertCountEquals(2) // the switch and the number
    rule.onNodeWithContentDescription("Cancel").assertDoesNotExist() // the editor folded back once it was kept

    rule.onNodeWithTag("advanced-list").performScrollToNode(hasTestTag("setting:auth_required"))
    rule.onNodeWithText("auth required").performClick()
    rule.onNodeWithTag("why:auth_required", useUnmergedTree = true).assertTextEquals("It affects security, so it is changed on the server.")
  }
}
