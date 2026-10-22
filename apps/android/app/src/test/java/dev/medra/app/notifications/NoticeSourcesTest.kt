package dev.medra.app.notifications

import dev.medra.app.R
import dev.medra.app.data.NoticeSource
import dev.medra.app.data.NotificationsClient
import dev.medra.app.data.SourceAnswer
import dev.medra.app.data.SourceOwner
import dev.medra.app.reminders.KeptReminder
import dev.medra.app.ui.notifications.NotificationsViewModel
import dev.medra.app.ui.notifications.SourcesApi
import dev.medra.app.ui.notifications.groupTitle
import dev.medra.app.ui.notifications.grouped
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private val reminderJson = """{"on": false, "times": ["09:00", "11:00"], "days": [1,2,3,4,5,6,7], "title": "Hora de beber agua", "text": "Toca", "every": 2, "start": "09:00", "end": "11:00"}"""
private val listed = """[
  {"id": "app:agua", "kind": "app", "name": "Agua", "icon": "droplet", "owner": {"kind": "app", "id": "agua", "name": "Agua"}, "when": "Cada 2 h, de 09:00 a 11:00", "schedule": {}, "why": "El recordatorio de tu app Agua", "on": false, "note": null, "reminder": $reminderJson},
  {"id": "routine:general:ab12", "kind": "routine", "name": "Resumen", "icon": "sparkles", "owner": {"kind": "agent", "id": "general", "name": "Medra"}, "when": "Cada día a las 08:00", "schedule": {}, "why": null, "on": true, "note": null, "agent_on": true},
  {"id": "agent:general", "kind": "agent", "name": "Medra", "icon": "sparkles", "owner": {"kind": "agent", "id": "general", "name": "Medra"}, "when": "Cuando tiene algo que contarte", "schedule": {"cap": 10}, "why": "Tu asistente", "on": true}
]"""

private fun source(id: String, on: Boolean = false) = NoticeSource(id, kindOf(id), id, owner = SourceOwner(if (kindOf(id) == "app") "app" else "agent", keyOf(id)), on = on)

class NoticeSourcesTest {
  @Test
  fun `the server's list is read with each app reminder the phone follows`() {
    val sources = NotificationsClient.sources(listed)
    assertEquals(listOf("app", "routine", "agent"), sources.map { it.kind })
    val water = sources.first().appReminder()!!
    assertEquals("agua", water.app)
    assertFalse(water.on)
    assertEquals(listOf("09:00", "11:00"), water.times)
    assertNull(sources[1].appReminder())
    assertEquals("Cada 2 h, de 09:00 a 11:00", sources.first().whenWords)
  }

  // Every kind of source, and what the phone does after each answer the server can give. A kind missing here fails the first assertion.
  private val table: Map<String, List<Pair<SourceAnswer, (LocalStep) -> Boolean>>> = mapOf(
    "app" to listOf(
      SourceAnswer.Done(NotificationsClient.sources(listed).first()) to { s -> s is LocalStep.Follow && s.app == "agua" && s.reminder?.on == false },
      SourceAnswer.Gone to { s -> s == LocalStep.Cancel("agua") },
      SourceAnswer.Failed to { s -> s == LocalStep.Nothing },
    ),
    "routine" to listOf(SourceAnswer.Done(source("routine:general:ab12")) to { s -> s == LocalStep.Nothing }, SourceAnswer.Failed to { s -> s == LocalStep.Nothing }),
    "agent" to listOf(SourceAnswer.Done(source("agent:general")) to { s -> s == LocalStep.Nothing }, SourceAnswer.Gone to { s -> s == LocalStep.Nothing }),
    PHONE_KIND to listOf(SourceAnswer.Gone to { s -> s == LocalStep.Cancel("agua") }),
    // The morning summary is made on the server: nothing to schedule here.
    "morning" to listOf(SourceAnswer.Done(source("morning")) to { s -> s == LocalStep.Nothing }, SourceAnswer.Failed to { s -> s == LocalStep.Nothing }),
  )

  @Test
  fun `one rule says what the phone does after a switch, for every kind`() {
    assertEquals(SOURCE_KINDS.toSet(), table.keys)
    val ids = mapOf("app" to "app:agua", "routine" to "routine:general:ab12", "agent" to "agent:general", PHONE_KIND to "phone:agua", "morning" to "morning")
    table.forEach { (kind, cases) -> cases.forEach { (answer, ok) -> assertTrue("$kind $answer", ok(localStep(ids.getValue(kind), answer))) } }
  }

  @Test
  fun `every kind has a group with a title, in a fixed order`() {
    val all = SOURCE_KINDS.map { source("$it:x") }
    assertEquals(SOURCE_KINDS, grouped(all.reversed()).map { it.first })
    assertEquals(SOURCE_KINDS.size, SOURCE_KINDS.map(::groupTitle).toSet().size)
    assertEquals(R.string.sources_group_phone, groupTitle(PHONE_KIND))
  }

  @Test
  fun `a reminder kept for an app the server no longer has is a source of its own`() {
    val kept = listOf(KeptReminder("agua", listOf("09:00"), (1..7).toList(), "Hora de beber agua", "t"), KeptReminder("agua-2", listOf("10:00", "12:00"), (1..7).toList(), "Hora de beber agua", "t"))
    val found = orphans(kept, NotificationsClient.sources(listed))
    assertEquals(listOf("phone:agua-2"), found.map { it.id })
    assertEquals("10:00 · 12:00", found.single().whenWords)
    assertTrue(found.single().on)
  }

  @Test
  fun `a switch's reply is read as done, gone or failed`() {
    assertEquals(SourceAnswer.Gone, NotificationsClient.sourceAnswer(404, "{}"))
    assertEquals(SourceAnswer.Failed, NotificationsClient.sourceAnswer(null, null))
    assertEquals(SourceAnswer.Failed, NotificationsClient.sourceAnswer(200, "not json"))
    val done = NotificationsClient.sourceAnswer(200, """{"id": "agent:general", "kind": "agent", "name": "Medra", "on": false}""")
    assertFalse((done as SourceAnswer.Done).source.on)
  }

  @Test
  fun `silencing confirms only what the server reads back as off`() {
    assertEquals(Silenced.Done("Medra"), silencedOf(SourceAnswer.Done(source("agent:general").copy(name = "Medra")), "x"))
    assertEquals(Silenced.Failed, silencedOf(SourceAnswer.Done(source("agent:general", on = true)), "x"))
    assertEquals(Silenced.Done("Hora de beber agua"), silencedOf(SourceAnswer.Gone, "Hora de beber agua"))
    assertEquals(Silenced.Failed, silencedOf(SourceAnswer.Failed, "x"))
  }
}

private class FakeSources(var sources: List<NoticeSource>, private val kept: List<KeptReminder> = emptyList()) : SourcesApi {
  var refuse = false
  val followed = mutableListOf<List<NoticeSource>>()
  override suspend fun list() = sources
  override suspend fun switch(id: String, on: Boolean): SourceAnswer {
    if (refuse) return SourceAnswer.Failed
    if (kindOf(id) == PHONE_KIND || sources.none { it.id == id }) return SourceAnswer.Gone
    sources = sources.map { if (it.id == id) it.copy(on = on) else it }
    return SourceAnswer.Done(sources.first { it.id == id })
  }
  override fun kept() = kept
  override fun follow(sources: List<NoticeSource>) { followed += sources }
}

@OptIn(ExperimentalCoroutinesApi::class)
class NotificationsViewModelTest {
  @org.junit.Before fun setUp() = Dispatchers.setMain(StandardTestDispatcher())

  @org.junit.After fun tearDown() = Dispatchers.resetMain()

  @Test
  fun `the screen shows what the server answered, follows its reminders, and lists the phone's leftovers`() = runTest {
    val server = FakeSources(NotificationsClient.sources(listed), listOf(KeptReminder("viejo", listOf("09:00"), listOf(1), "Viejo", "t")))
    val vm = NotificationsViewModel(server)
    advanceUntilIdle()
    assertEquals(listOf("app:agua", "routine:general:ab12", "agent:general", "phone:viejo"), vm.state.value.sources!!.map { it.id })
    assertEquals(1, server.followed.size)

    assertTrue(vm.switch("agent:general", false).await())
    assertFalse(vm.state.value.sources!!.first { it.id == "agent:general" }.on)

    assertTrue(vm.switch("phone:viejo", false).await())
    assertTrue(vm.state.value.sources!!.none { it.id == "phone:viejo" })
    assertFalse(vm.state.value.gone)

    server.refuse = true
    assertFalse(vm.switch("routine:general:ab12", false).await())
    assertTrue(vm.state.value.sources!!.first { it.id == "routine:general:ab12" }.on)
    assertTrue(vm.state.value.failed)
  }
}
