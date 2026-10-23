package dev.medra.app.ui.agents

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.medra.app.data.AgentsClient
import dev.medra.app.data.TOOL_PERMISSIONS
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * An agent's phone actions with Siempre, Preguntar or Nunca (`GET` and `POST /agents/{id}/tools`): how they are read and
 * sent for every answer, and the list that changes them, which shows what the server read back.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "es-w360dp-h740dp-xxhdpi")
class ToolListTest {
  @get:Rule val rule = createComposeRule()

  private val reply = """{"id":"general","tools":[
    {"tool":"phone_open_app","title":"Open an app","titles":{"en":"Open an app","es":"Abrir una app"},"permission":"allow","chosen":false},
    {"tool":"phone_alarm","title":"Set an alarm","titles":{"en":"Set an alarm","es":"Poner una alarma"},"permission":"ask","chosen":false},
    {"tool":"phone_dial","title":"Dial","titles":{"en":"Dial"},"permission":"deny","chosen":true},
    {"tool":"phone_sms","title":"SMS","permission":"maybe"},
    {"title":"no tool"}
  ]}"""

  @Test
  fun everyAnswerIsReadAndSentInOneShape() {
    val tools = AgentsClient.toolsOf(reply, "es")
    assertEquals(listOf("Abrir una app", "Poner una alarma", "Dial", "SMS"), tools.map { it.title })
    // A permission this phone does not know reads as Preguntar, which asks.
    assertEquals(listOf("allow", "ask", "deny", "ask"), tools.map { it.permission })
    assertEquals(listOf(false, false, true, false), tools.map { it.chosen })
    for (p in TOOL_PERMISSIONS) assertEquals("""{"tool":"phone_alarm","permission":"$p"}""", AgentsClient.toolBody("phone_alarm", p))
    assertEquals("""{"tool":"phone_alarm","permission":null}""", AgentsClient.toolBody("phone_alarm", null))
    assertEquals(listOf("allow" to 1, "ask" to 2, "deny" to 1), toolCounts(tools))
    assertEquals(listOf("ask" to 1), toolCounts(tools.filter { it.tool == "phone_alarm" }))
  }

  @Test
  fun aChoiceShowsWhatTheServerReadBack() {
    var tools by mutableStateOf(AgentsClient.toolsOf(reply, "es").take(3))
    val sent = ArrayList<Pair<String, String?>>()
    rule.setContent {
      MaterialTheme {
        ToolList(tools, onSet = { tool, permission ->
          sent += tool to permission
          tools = tools.map { if (it.tool == tool) it.copy(permission = permission ?: "ask", chosen = permission != null) else it }
          true
        })
      }
    }
    rule.onNodeWithText("Acciones en el teléfono").assertIsDisplayed()
    rule.onNodeWithText("Siempre 1 · Preguntar 1 · Nunca 1").assertIsDisplayed()
    rule.onNodeWithTag("use-tools-summary").performClick()
    rule.onNodeWithTag("use-tools-phone_alarm-pill").performClick()
    rule.onNodeWithTag("use-tools-phone_alarm-pill-option-allow").performClick()
    rule.waitForIdle()
    assertEquals(listOf<Pair<String, String?>>("phone_alarm" to "allow"), sent)
    rule.onNodeWithText("Siempre 2 · Nunca 1").assertIsDisplayed()
    // One the person chose can be given back to what the agent's autonomy says.
    rule.onNodeWithTag("use-tools-phone_dial-pill").performClick()
    rule.onNodeWithTag("use-tools-phone_dial-pill-follow").performClick()
    rule.waitForIdle()
    assertEquals("phone_dial" to null, sent.last())
  }

}
