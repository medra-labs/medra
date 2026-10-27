package dev.medra.app.ui.home

import dev.medra.app.data.Agent
import dev.medra.app.data.AppEntry
import dev.medra.app.data.Conversation
import dev.medra.app.data.MiniFace
import dev.medra.app.settings.OpenAppsSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Taking cards away in Open apps, as a Samsung S21's recents do (docs/DECISIONS.md, Open): one table over every kind of
 * card, swiped one by one and closed all at once, and the list read again after it, so nothing comes back by itself.
 */
class OpenAppsDismissTest {
  private val now = 1_800_000_000_000L
  private val settings = OpenAppsSettings()
  private val agua = AppEntry("Agua", "medra.agua", MiniFace("agua", "droplet"))
  private val maps = AppEntry("Maps", "com.google.android.apps.maps")
  private val planner = Agent("planner", "Planner", "calendar-clock", "Organiza tu semana", working = true)
  private val chat = Conversation("c1", "Chat", now - 60_000, "Medra", "message-circle", emptyList(), agentId = "general")
  private val phone = listOf(maps to now - 5_000)

  private fun cards(state: OpenState, agents: List<Agent> = listOf(planner), phoneApps: List<Pair<AppEntry, Long>> = phone) =
    openCards(phoneApps, state.medraApps, listOf(agua), listOf(chat), agents, state.opened, state.dismissed, now, settings)

  private val start = OpenState(medraApps = listOf("agua"), opened = listOf("c1"))

  /** Every kind of card, with and without Shizuku, and what taking it away must do outside Medra's list. */
  private val table: List<Triple<String, Boolean, Removal>> = listOf(
    Triple("app:agua", false, Removal.MedraTask("agua")),
    Triple("chat:c1", false, Removal.Conversation("c1")),
    Triple("agent:planner", false, Removal.AgentCard("planner")),
    Triple("phone:com.google.android.apps.maps", true, Removal.PhoneTask("com.google.android.apps.maps")),
    Triple("phone:com.google.android.apps.maps", false, Removal.PhoneCard("com.google.android.apps.maps")),
  )

  @Test
  fun every_kind_of_card_goes_for_good_when_it_is_swiped_away() {
    val all = cards(start)
    // The table covers every kind there is.
    assertEquals(setOf(OpenCard.MedraApp::class, OpenCard.Chat::class, OpenCard.AgentAtWork::class, OpenCard.Phone::class), all.map { it::class }.toSet())
    for ((key, shizuku, removal) in table) {
      val card = all.single { it.key == key }
      assertEquals(key, removal, removalOf(card, shizuku))
      val (after, removals) = start.dismiss(listOf(card), now, shizuku)
      assertEquals(key, listOf(removal), removals)
      // Read again, as when Open apps opens or the feed refreshes, it stays away; the others stay.
      val again = cards(after).map { it.key }
      assertFalse(key, key in again)
      assertEquals(key, all.map { it.key } - key, again)
    }
  }

  @Test
  fun close_all_leaves_nothing_whatever_is_read_again() {
    for (shizuku in listOf(true, false)) {
      val all = cards(start)
      val (after, removals) = start.dismiss(all, now, shizuku)
      assertEquals(all.map { removalOf(it, shizuku) }, removals)
      assertEquals(emptyList<OpenCard>(), cards(after))
      // The Medra app's task closed and the conversation left the opened ones.
      assertEquals(emptyList<String>(), after.medraApps)
      assertEquals(emptyList<String>(), after.opened)
      // Reading the open Medra tasks again while the closed one still lingers does not bring it back.
      assertEquals(emptyList<OpenCard>(), cards(after.following(listOf(planner), openMedraApps = listOf("agua"))))
    }
  }

  @Test
  fun each_kind_comes_back_only_when_it_is_used_again() {
    val (gone, _) = start.dismiss(cards(start), now, removeTasks = false)
    // A phone app used after it was swiped away.
    assertTrue("phone:${maps.packageName}" in cards(gone, phoneApps = listOf(maps to now + 1_000)).map { it.key })
    // A phone clock behind the usage time cannot bring it back: the mark is the later of the two.
    val (late, _) = start.dismiss(cards(start, phoneApps = listOf(maps to now + 9_000)), now, removeTasks = false)
    assertFalse("phone:${maps.packageName}" in cards(late, phoneApps = listOf(maps to now + 9_000)).map { it.key })
    // A conversation opened again.
    assertTrue("chat:c1" in cards(gone.openedChats(listOf("c1"))).map { it.key })
    // An agent whose state changed, and not one that stayed at work.
    val waiting = listOf(planner.copy(working = false, waiting = true))
    assertTrue("agent:planner" in cards(gone.following(waiting), agents = waiting).map { it.key })
    assertFalse("agent:planner" in cards(gone.following(listOf(planner))).map { it.key })
    // A Medra app whose task really went, opened again later.
    val reopened = gone.following(listOf(planner), openMedraApps = emptyList()).following(listOf(planner), openMedraApps = listOf("agua"))
    assertTrue("app:agua" in cards(reopened).map { it.key })
  }

  @Test
  fun a_card_leaves_past_the_distance_or_the_fling_and_goes_back_short_of_both() {
    assertTrue(cardLeaves(offset = -200f, velocity = 0f, distance = 160f, flingVelocity = 1800f))
    assertTrue(cardLeaves(offset = -30f, velocity = -2500f, distance = 160f, flingVelocity = 1800f))
    assertFalse(cardLeaves(offset = -100f, velocity = -500f, distance = 160f, flingVelocity = 1800f))
    // Flung down, or not moved up at all, it never leaves.
    assertFalse(cardLeaves(offset = 0f, velocity = -2500f, distance = 160f, flingVelocity = 1800f))
    assertFalse(cardLeaves(offset = -100f, velocity = 2500f, distance = 160f, flingVelocity = 1800f))
  }

  @Test
  fun old_marks_are_dropped() {
    val marks = mapOf("phone:a" to now - 25 * 3_600_000L, "phone:b" to now - 3_600_000L)
    assertEquals(setOf("phone:b"), marks.recentMarks(now, settings.lookBackHours).keys)
  }
}
