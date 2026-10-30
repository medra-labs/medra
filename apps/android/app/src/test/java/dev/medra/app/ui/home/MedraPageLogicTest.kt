package dev.medra.app.ui.home

import dev.medra.app.Agents
import dev.medra.app.Chat
import dev.medra.app.Conversations
import dev.medra.app.MedraList
import dev.medra.app.Routines
import dev.medra.app.data.Agent
import dev.medra.app.data.Conversation
import dev.medra.app.data.MedraApp
import dev.medra.app.data.Routine
import dev.medra.app.data.StoredTurn
import dev.medra.app.settings.MedraPageSettings
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Medra page (docs/DECISIONS.md, "The Medra page is minimal and horizontal, with a gear and no dock"): what it
 * shows of every kind, the search over every kind, the drawer's finds, where each tap and each "Ver todo" goes, and the way
 * in from a widget, over the whole table of kinds.
 */
class MedraPageLogicTest {
  private val settings = MedraPageSettings(rows = MedraPageSettings().rows + (PageKind.Conversations to 3))

  private fun talk(id: String, at: Long, title: String = "Charla $id", said: String = "hola") =
    Conversation(id, title, at, "Medra", "sparkles", listOf(StoredTurn(said, "Respuesta de $id")), agentId = "general", titleBy = "server")

  private fun agent(id: String, name: String, hired: Boolean = true) = Agent(id, name, "sparkles", "Ayuda con $name", hired = hired)

  private fun routine(id: String, agent: String, name: String, next: String?) = Routine(id, agent, name, next = next, paused = next == null, conversation = "c-$id")

  private fun app(id: String, name: String) = MedraApp(id, name, "sun", id, name)

  private val data = MedraPageData(
    conversations = (1..6).map { talk("c$it", it * 1000L) } + talk("pesto", 500L, title = "Receta de pesto"),
    agents = listOf(agent("general", "Medra"), agent("coach", "Entreno"), agent("chef", "Cocina", hired = false)),
    routines = listOf(routine("r1", "general", "Tu día", "2026-10-29T07:30:00"), routine("r2", "coach", "Antes de entrenar", "2026-10-28T18:30:00"), routine("r3", "general", "Semana", null)),
    apps = listOf(app("day", "Tu día"), app("rounds", "Rondas")),
  )

  @Test
  fun every_kind_has_its_section_in_order_with_its_first_few() {
    val sections = medraPageSections(data, "", settings)
    assertEquals(settings.order, sections.map { it.kind })
    val byKind = sections.associateBy { it.kind }
    // Conversations: newest first, three of seven.
    assertEquals(listOf("c6", "c5", "c4"), byKind.getValue(PageKind.Conversations).items.map { it.id })
    assertEquals(7, byKind.getValue(PageKind.Conversations).total)
    // Agents: only the person's own.
    assertEquals(listOf("general", "coach"), byKind.getValue(PageKind.Agents).items.map { it.id })
    // Routines: the soonest first, a paused one last.
    assertEquals(listOf("coach/r2", "general/r1", "general/r3"), byKind.getValue(PageKind.Routines).items.map { it.id })
    assertEquals(listOf("day", "rounds"), byKind.getValue(PageKind.Apps).items.map { it.id })
  }

  @Test
  fun a_kind_not_read_yet_or_empty_has_no_section() {
    val table = mapOf(
      PageKind.Conversations to data.copy(conversations = null),
      PageKind.Agents to data.copy(agents = emptyList()),
      PageKind.Routines to data.copy(routines = null),
      PageKind.Apps to data.copy(apps = emptyList()),
    )
    for ((kind, missing) in table) {
      val kinds = medraPageSections(missing, "", settings).map { it.kind }
      assertFalse("$kind should have no section", kind in kinds)
      assertEquals(settings.order - kind, kinds)
    }
  }

  @Test
  fun conversations_keep_their_row_empty_for_nueva_but_not_in_a_search() {
    val none = data.copy(conversations = emptyList())
    val row = medraPageSections(none, "", settings).first()
    assertEquals(PageKind.Conversations, row.kind)
    assertTrue(row.items.isEmpty())
    assertTrue(endsInNew(PageKind.Conversations, searching = false))
    assertFalse(endsInNew(PageKind.Conversations, searching = true))
    for (kind in PageKind.entries - PageKind.Conversations) assertFalse(endsInNew(kind, searching = false))
    assertFalse(PageKind.Conversations in medraPageSections(none, "medra", settings).map { it.kind })
    // A kind the settings do not keep goes when it has nothing.
    assertFalse(PageKind.Conversations in medraPageSections(none, "", settings.copy(keepEmpty = emptyList())).map { it.kind })
  }

  @Test
  fun ver_mas_is_in_every_header_and_in_a_search_only_when_more_match() {
    for (section in medraPageSections(data, "", settings)) assertTrue("${section.kind}", seesMore(section, searching = false))
    assertTrue(seesMore(medraPageSections(data, "charla", settings.copy(searchRows = 2)).single(), searching = true))
    assertFalse(seesMore(medraPageSections(data, "rondas", settings).single(), searching = true))
  }

  @Test
  fun the_dock_fades_as_the_page_comes_in() {
    val table = listOf(0f to 1f, 0.25f to 0.75f, 1f to 0f, 1.5f to 0f)
    for ((shown, dock) in table) assertEquals("page $shown", dock, dockShownBeside(shown, settings), 0.0001f)
    // With the setting off it stays whole.
    assertEquals(1f, dockShownBeside(1f, settings.copy(hideDock = false)), 0f)
  }

  @Test
  fun the_search_finds_every_kind_by_its_name() {
    val table = mapOf(
      "pesto" to (PageKind.Conversations to "pesto"),
      "ayuda con medra" to (PageKind.Agents to "general"),
      "antes de entrenar" to (PageKind.Routines to "coach/r2"),
      "rondas" to (PageKind.Apps to "rounds"),
    )
    for ((query, expected) in table) {
      val found = medraPageSections(data, query, settings)
      assertEquals("$query finds one kind", listOf(expected.first), found.map { it.kind })
      assertEquals(listOf(expected.second), found.single().items.map { it.id })
    }
    // Accents and case do not matter, and a routine's agent finds it too.
    assertEquals(listOf("coach/r2"), medraPageSections(data, "ENTRENO", settings).first { it.kind == PageKind.Routines }.items.map { it.id })
    // "Tu día" is a routine and an app: both sections show it.
    assertEquals(listOf(PageKind.Routines, PageKind.Apps), medraPageSections(data, "tu dia", settings).map { it.kind })
    assertTrue(medraPageSections(data, "nada de esto", settings).isEmpty())
  }

  @Test
  fun a_search_shows_up_to_its_own_number_of_each() {
    val found = medraPageSections(data, "charla", settings.copy(searchRows = 2)).single()
    assertEquals(2, found.items.size)
    assertEquals(6, found.total)
  }

  @Test
  fun the_drawer_finds_conversations_and_agents_only_while_searching() {
    assertTrue(drawerFinds(data, "", settings).isEmpty())
    assertEquals(listOf(PageKind.Agents), drawerFinds(data, "entreno", settings).map { it.kind })
    assertEquals(settings.drawerRows, drawerFinds(data, "charla", settings).single().items.size)
    // Routines and apps are the page's: the drawer already lists Medra's apps among the apps.
    assertTrue(drawerFinds(data, "rondas", settings).isEmpty())
  }

  @Test
  fun a_tap_goes_where_its_kind_goes() {
    val items = medraPageSections(data, "", settings).associate { it.kind to it.items.first() }
    val talk = targetOf(items.getValue(PageKind.Conversations)) as PageTarget.Go
    assertEquals("c6" to "general", (talk.key as Chat).let { it.id to it.agent })
    val helper = targetOf(items.getValue(PageKind.Agents)) as PageTarget.Go
    assertEquals(null to "general", (helper.key as Chat).let { it.id to it.agent })
    assertEquals(PageTarget.Go(Routines("coach", focus = "r2")), targetOf(items.getValue(PageKind.Routines)))
    assertEquals(PageTarget.App("day"), targetOf(items.getValue(PageKind.Apps)))
  }

  @Test
  fun see_all_opens_the_full_screen_of_every_kind() {
    assertEquals(Conversations, seeAllOf(PageKind.Conversations))
    assertEquals(Agents, seeAllOf(PageKind.Agents))
    assertEquals(Agents, seeAllOf(PageKind.Apps))
    // Polish 2026-10-29: "Ver más" of Rutinas opened Agents & apps, which lists no routine. It opens the list of every one.
    assertEquals(MedraList("routines"), seeAllOf(PageKind.Routines))
  }

  @Test
  fun the_list_of_every_routine_has_all_of_them_by_agent_and_each_opens_among_its_agent_s() {
    val groups = medraListGroups(PageKind.Routines, data)!!
    assertEquals(listOf("Entreno", "Medra"), groups.map { it.first })
    assertEquals(listOf(listOf("coach/r2"), listOf("general/r1", "general/r3")), groups.map { g -> g.second.map { it.id } })
    assertEquals(data.routines!!.size, groups.sumOf { it.second.size })
    assertEquals(PageTarget.Go(Routines("coach", focus = "r2")), targetOf(groups[0].second[0]))
    // One agent's routines need no names over them; not read yet is null, none read is one empty group.
    val one = data.copy(routines = data.routines!!.filter { it.agent == "general" })
    assertEquals(listOf<String?>(null), medraListGroups(PageKind.Routines, one)!!.map { it.first })
    assertNull(medraListGroups(PageKind.Routines, data.copy(routines = null)))
    assertEquals(listOf(null to emptyList<PageItem>()), medraListGroups(PageKind.Routines, data.copy(routines = emptyList())))
  }

  @Test
  fun a_widget_s_see_all_opens_the_page_or_the_full_screen_when_it_is_off() {
    for (kind in PageKind.entries) {
      assertNull(medraPageOpen(kind, pageOn = true))
      assertEquals(seeAllOf(kind), medraPageOpen(kind, pageOn = false))
    }
    assertEquals(Conversations, medraPageOpen(null, pageOn = false))
  }

  @Test
  fun medra_open_reads_the_page_and_its_section() {
    fun ask(vararg pairs: Pair<String, String>) = openRequestOf(JsonObject(pairs.associate { it.first to JsonPrimitive(it.second) }), null)
    assertEquals(OpenRequest.MedraPage(null), ask("kind" to "medra"))
    for (kind in PageKind.entries) assertEquals(OpenRequest.MedraPage(kind), ask("kind" to "medra", "section" to kind.key))
    assertEquals(OpenRequest.MedraPage(null), ask("kind" to "medra", "section" to "nope"))
  }

  @Test
  fun the_page_is_there_by_the_setting_until_the_person_chooses() {
    assertTrue(medraPageOn(HomeLook(), settings))
    assertFalse(medraPageOn(HomeLook(), settings.copy(on = false)))
    assertFalse(medraPageOn(HomeLook(medraPage = false), settings))
    assertTrue(medraPageOn(HomeLook(medraPage = true), settings.copy(on = false)))
  }

  @Test
  fun let_go_it_settles_by_speed_then_by_share() {
    assertEquals(1f, settleTarget(0.1f, 900f, settings))
    assertEquals(0f, settleTarget(0.9f, -900f, settings))
    assertEquals(1f, settleTarget(0.5f, 0f, settings))
    assertEquals(0f, settleTarget(0.2f, 0f, settings))
  }

  @Test
  fun theMedraPagesDotIsNotAmongTheZoomedOutCards() {
    assertTrue(medraDotShown(pageOn = true, editing = false))
    assertFalse(medraDotShown(pageOn = true, editing = true))
    assertFalse(medraDotShown(pageOn = false, editing = false))
  }
}
