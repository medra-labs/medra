package dev.medra.app.phone

import dev.medra.app.data.AssistantClient
import java.time.OffsetDateTime
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The one way a phone action is done (services/README.md, "Away, an action waits"), over every case of the queue: still
 * waiting, no longer waiting, the server out of reach, past its time, already taken on here, and no time said.
 */
class PhoneQueueTest {
  private val now = OffsetDateTime.parse("2026-10-23T21:00:00+02:00")
  private fun params(json: String): JsonObject = Json.parseToJsonElement(json).jsonObject

  private class FakeApi(var waits: Map<String, Boolean?>, val queue: List<QueuedAction> = emptyList()) : PhoneActionsApi {
    val answered = ArrayList<Pair<String, PhoneResult>>()
    val asked = ArrayList<String>()
    override suspend fun pending() = queue
    override suspend fun waiting(id: String): Boolean? { asked += id; return waits[id] }
    override suspend fun answer(id: String, result: PhoneResult): Boolean { answered += id to result; return true }
  }

  private fun alarm(until: String?) = PhoneAction("alarm", params("""{"hour":7,"minute":0}"""), "Poner una alarma a las 7:00", until = until)

  @Test
  fun everyCaseOfTheQueueGoesTheWayItSays() {
    data class Row(val name: String, val waits: Boolean?, val until: String?, val claimedBefore: Boolean, val expect: Attempt, val performed: Boolean)
    val done = PhoneResult(true, app = "Reloj")
    val table = listOf(
      Row("waiting, in time", true, "2026-10-23T22:00:00+02:00", false, Attempt.Done(done), true),
      Row("waiting, no time said", true, null, false, Attempt.Done(done), true),
      Row("no longer waiting", false, "2026-10-23T22:00:00+02:00", false, Attempt.Skipped, false),
      Row("server out of reach", null, "2026-10-23T22:00:00+02:00", false, Attempt.NotNow, false),
      Row("past its time", true, "2026-10-23T20:59:00+02:00", false, Attempt.Skipped, false),
      Row("past its time, in another zone", true, "2026-10-23T18:30:00Z", false, Attempt.Skipped, false),
      Row("already taken on here", true, "2026-10-23T22:00:00+02:00", true, Attempt.Skipped, false),
    )
    for (row in table) {
      val claims = PhoneClaims()
      if (row.claimedBefore) claims.claim("q")
      val api = FakeApi(mapOf("q" to row.waits))
      var performed = 0
      val doer = PhoneDoer(api, PhoneActor { performed++; done }, claims) { now }
      val got = runBlocking { doer.attempt("q", alarm(row.until)) }
      assertEquals(row.name, row.expect, got)
      assertEquals(row.name, if (row.performed) 1 else 0, performed)
      assertEquals(row.name, if (row.performed) listOf("q" to done) else emptyList<Pair<String, PhoneResult>>(), api.answered)
      // Out of reach it is given back, to be tried again; in every other case it stays taken on, so it is never done twice.
      assertEquals(row.name, row.waits != null || row.claimedBefore || row.until?.let { passed(it, now) } == true, claims.claimed("q"))
    }
  }

  @Test
  fun anActionIsDoneOnceWhicheverWayItCame() = runBlocking {
    val claims = PhoneClaims()
    val api = FakeApi(mapOf("q" to true), listOf(QueuedAction("q", "c1", alarm("2026-10-23T22:00:00+02:00"))))
    var performed = 0
    val doer = PhoneDoer(api, PhoneActor { performed++; PhoneResult(true) }, claims) { now }
    assertEquals(1, doer.drain())
    // The conversation reads the same action from its log: it is not done again.
    assertEquals(Attempt.Skipped, doer.attempt("q", alarm("2026-10-23T22:00:00+02:00")))
    assertEquals(0, doer.drain())
    assertEquals(1, performed)
  }

  @Test
  fun theQueueReadsAsTheServerWritesIt() {
    val body = """{"actions":[
      {"id":"q1","conversation":"c1","run":"r","agent":"general","action":"open_app","params":{"name":"Agua"},"title":"Abrir Agua","target":{"kind":"medra","id":"agua","name":"Agua"},"until":"2026-10-23T22:00:00+02:00","at":"2026-10-23T20:00:00+02:00","language":"es"},
      {"id":"q2","conversation":"c1","action":"alarm","params":{"hour":7,"minute":0},"title":"Alarma","target":null,"until":"2026-10-24T00:00:00+02:00"},
      {"conversation":"c1","action":"alarm","params":{}},
      {"id":"q4","action":"alarm"}
    ]}"""
    val rows = AssistantClient.queuedActions(body)
    assertEquals(listOf("q1", "q2"), rows.map { it.id })
    assertEquals(PhoneTarget.Medra("agua", "Agua"), rows[0].action.target)
    assertEquals(PhoneTarget.Installed, rows[1].action.target)
    assertEquals("2026-10-24T00:00:00+02:00", rows[1].action.until)
    assertTrue(passed("2026-10-23T20:00:00+02:00", now))
    assertTrue(!passed(null, now) && !passed("mañana", now))
  }
}
