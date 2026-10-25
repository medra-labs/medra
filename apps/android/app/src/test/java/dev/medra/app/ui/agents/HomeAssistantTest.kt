package dev.medra.app.ui.agents

import dev.medra.app.R
import dev.medra.app.data.HomeAssistantAnswer
import dev.medra.app.data.HomeAssistantClient
import dev.medra.app.data.HomeAssistantState
import dev.medra.app.data.Reply
import dev.medra.app.data.RoutinesClient
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Home Assistant screen against `/home-assistant` (services/src/medra/home_assistant.py), with no server. */
class HomeAssistantTest {
  private val connected = """{"connected": true, "name": "home_assistant", "url": "http://192.168.1.20:8123", "private": true, "path_prefixes": ["/api/states"], "token": true, "shared_with": [], "home": {"location_name": "Casa", "version": "2026.10.1"}}"""

  @Test
  fun the_state_reads_what_the_server_holds_and_never_a_token() {
    val state = HomeAssistantClient.parseState(connected)
    assertEquals(HomeAssistantState(true, "http://192.168.1.20:8123", private = true, tokenKept = true, name = "Casa", version = "2026.10.1"), state)
    assertEquals(HomeAssistantState(false), HomeAssistantClient.parseState("""{"connected": false}"""))
  }

  @Test
  fun the_token_goes_in_the_body_only_when_typed() {
    val body = Json.parseToJsonElement(HomeAssistantClient.connectBody(" http://ha.local:8123 ", " abc ")).jsonObject
    assertEquals("http://ha.local:8123", body["url"].toString().trim('"'))
    assertEquals("abc", body["token"].toString().trim('"'))
    // Blank, it is left out: the server uses the one it keeps for that same address.
    assertNull(Json.parseToJsonElement(HomeAssistantClient.connectBody("http://ha.local:8123", "  ")).jsonObject["token"])
  }

  @Test
  fun every_answer_says_what_came_of_it() {
    assertEquals(HomeAssistantAnswer.Unreached, HomeAssistantClient.answer(null))
    assertTrue(HomeAssistantClient.answer(Reply(200, connected)) is HomeAssistantAnswer.Done)
    assertEquals(HomeAssistantAnswer.Refused("refused", "Home Assistant did not take the token."), HomeAssistantClient.answer(Reply(400, """{"detail": {"reason": "refused", "message": "Home Assistant did not take the token."}}""")))
    assertEquals(HomeAssistantAnswer.Refused("failed", "boom"), HomeAssistantClient.answer(Reply(500, """{"detail": "boom"}""")))
    assertEquals(HomeAssistantAnswer.Refused("failed", ""), HomeAssistantClient.answer(Reply(502, "not json")))
  }

  @Test
  fun every_reason_the_server_gives_has_its_own_words() {
    val reasons = mapOf(
      "refused" to R.string.home_assistant_why_refused,
      "unreachable" to R.string.home_assistant_why_unreachable,
      "missing" to R.string.home_assistant_why_missing,
      "invalid" to R.string.home_assistant_why_invalid,
      "public_http" to R.string.home_assistant_why_public_http,
      "not_home_assistant" to R.string.home_assistant_why_not_home_assistant,
      "refused_address" to R.string.home_assistant_why_refused_address,
      "taken" to R.string.home_assistant_why_taken,
      "no_key" to R.string.home_assistant_why_no_key,
      "not_kept" to R.string.home_assistant_why_other,
      null to R.string.home_assistant_why_other,
    )
    for ((reason, words) in reasons) assertEquals("$reason", words, homeAssistantWhy(reason))
  }

  @Test
  fun connect_needs_a_token_unless_the_server_keeps_one_for_that_address() {
    val kept = HomeAssistantClient.parseState(connected)
    assertFalse(canConnect("", "abc", null))
    assertFalse(canConnect("http://ha.local:8123", "", null))
    assertTrue(canConnect("http://ha.local:8123", "abc", null))
    assertTrue(canConnect("http://192.168.1.20:8123/", "", kept))
    // A new address needs the token again.
    assertFalse(canConnect("http://192.168.1.21:8123", "", kept))
    assertTrue(sameAddress("HTTPS://ha.example.com:443", "https://ha.example.com"))
    assertFalse(sameAddress("http://ha.local:8123", null))
  }

  private class Fake(var held: HomeAssistantState, val answer: HomeAssistantAnswer, val gone: Boolean = true) : HomeAssistantApi {
    override suspend fun state() = held
    override suspend fun connect(url: String, token: String?) = answer.also { if (it is HomeAssistantAnswer.Done) held = it.state }
    override suspend fun disconnect() = HomeAssistantAnswer.Done(HomeAssistantState(false)).also { if (gone) held = HomeAssistantState(false) }
  }

  @Test
  fun the_screen_shows_what_the_server_read_back() = runBlocking {
    val refused = HomeAssistantViewModel(Fake(HomeAssistantState(false), HomeAssistantAnswer.Refused("refused", "")))
    assertFalse(refused.connect("http://ha.local:8123", "bad"))
    assertEquals("refused", refused.ui.value.why)
    val ok = HomeAssistantViewModel(Fake(HomeAssistantState(false), HomeAssistantAnswer.Done(HomeAssistantClient.parseState(connected))))
    assertTrue(ok.connect("http://192.168.1.20:8123", "good"))
    assertEquals(true, ok.ui.value.state?.connected)
    assertTrue(ok.disconnect())
    assertEquals(false, ok.ui.value.state?.connected)
    // A disconnect the server did not keep is said, and the screen keeps showing it connected.
    val stuck = HomeAssistantViewModel(Fake(HomeAssistantClient.parseState(connected), HomeAssistantAnswer.Unreached, gone = false))
    assertFalse(stuck.disconnect())
    assertTrue(stuck.ui.value.disconnectFailed)
    assertEquals(true, stuck.ui.value.state?.connected)
  }

  @Test
  fun a_routines_runs_are_read_in_the_phones_language() {
    assertEquals("/routines/general/r1/runs?lang=es", RoutinesClient.runsPath("general", "r1", "es"))
  }
}
