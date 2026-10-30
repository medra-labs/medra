package dev.medra.app.ui.home

import dev.medra.app.data.Agent
import dev.medra.app.data.AppEntry
import dev.medra.app.data.Conversation
import dev.medra.app.data.MiniFace
import dev.medra.app.settings.OpenAppsSettings
import org.junit.Assert.assertEquals
import org.junit.Test

/** Open apps (docs/DECISIONS.md): the phone's recent apps and what is open inside Medra, each as its own card, in one order. */
class OpenAppsTest {
  private val now = 1_800_000_000_000L
  private val settings = OpenAppsSettings()
  private fun app(n: Int) = AppEntry("App $n", "pkg.$n")
  private fun chat(id: String, minutesAgo: Long, agent: String = "general") = Conversation(id, "Chat $id", now - minutesAgo * 60_000, "Medra", "message-circle", emptyList(), agentId = agent)
  private val planner = Agent("planner", "Planner", "calendar-clock", "Organiza tu semana")
  private val drawer = listOf(AppEntry("Agua", "medra.agua", MiniFace("agua", "droplet")))

  @Test
  fun medra_things_come_first_then_the_phone_apps_latest_first() {
    val cards = openCards(
      phone = listOf(app(1) to now - 5000, app(2) to now - 1000),
      medraApps = listOf("agua"),
      drawer = drawer,
      conversations = listOf(chat("old", 600), chat("a", 10), chat("p", 30, agent = "planner")),
      agents = listOf(planner.copy(working = true), planner.copy(id = "idle")),
      opened = listOf("old"),
      dismissed = emptyMap(),
      now = now,
      settings = settings,
    )
    assertEquals(
      listOf("agent:planner", "chat:old", "chat:a", "chat:p", "app:agua", "phone:pkg.2", "phone:pkg.1"),
      cards.map { it.key },
    )
    // The agent at work opens its latest conversation, and a Medra app is drawn as the home draws it.
    assertEquals("p", (cards[0] as OpenCard.AgentAtWork).conversation)
    assertEquals("Agua", (cards[4] as OpenCard.MedraApp).entry?.label)
  }

  /**
   * Polish 2026-10-29: Medra waited in "Hazme una app", but its card pictured "Qué tiempo hace", its newest conversation.
   * The card is the conversation the server says the agent is in, waiting or working; the newest only when it does not say.
   */
  @Test
  fun an_agent_card_is_the_conversation_it_waits_or_works_in_not_its_newest() {
    val medra = Agent("general", "Medra", "sparkles", "")
    val conversations = listOf(chat("hazme-una-app", 20), chat("que-tiempo", 1))
    fun cardOf(agent: Agent) = openCards(emptyList(), emptyList(), emptyList(), conversations, listOf(agent), emptyList(), emptyMap(), now, settings)
      .filterIsInstance<OpenCard.AgentAtWork>().single()
    val waiting = cardOf(medra.copy(waiting = true, at = "hazme-una-app"))
    assertEquals("hazme-una-app", waiting.conversation)
    assertEquals("chat:hazme-una-app", pictureKey(waiting))
    assertEquals("que-tiempo", cardOf(medra.copy(working = true, at = "que-tiempo")).conversation)
    assertEquals("que-tiempo", cardOf(medra.copy(working = true)).conversation)
  }

  @Test
  fun what_was_swiped_away_stays_away_until_it_is_used_again_and_each_kind_keeps_its_cap() {
    val dismissed = mapOf("phone:pkg.1" to now - 3000, "phone:pkg.2" to now - 3000, "chat:a" to now)
    val cards = openCards(
      phone = listOf(app(1) to now - 5000, app(2) to now - 1000) + (3..20).map { app(it) to now - 10_000L - it },
      medraApps = emptyList(), drawer = emptyList(),
      conversations = (1..6).map { chat("c$it", it.toLong()) } + chat("a", 1),
      agents = null, opened = emptyList(), dismissed = dismissed, now = now, settings = settings,
    )
    val keys = cards.map { it.key }
    assertEquals(false, "phone:pkg.1" in keys) // swiped away after it was last used
    assertEquals(true, "phone:pkg.2" in keys) // used again after it was swiped away
    assertEquals(false, "chat:a" in keys)
    assertEquals(settings.maxConversations, cards.count { it is OpenCard.Chat })
    assertEquals(settings.maxPhoneApps, cards.count { it is OpenCard.Phone })
  }

  @Test
  fun medra_things_can_be_left_out_and_times_in_seconds_count_too() {
    val cards = openCards(listOf(app(1) to now), listOf("agua"), drawer, listOf(chat("a", 1)), listOf(planner.copy(waiting = true)), emptyList(), emptyMap(), now, settings.copy(showMedra = false))
    assertEquals(listOf("phone:pkg.1"), cards.map { it.key })
    assertEquals(now, millisOf(now / 1000 * 1000))
    assertEquals(1_800_000_000_000L, millisOf(1_800_000_000L))
  }
}
