package dev.medra.app.ui.chat

import dev.medra.app.data.AskCard
import dev.medra.app.data.AskReply
import dev.medra.app.data.AssistantClient
import dev.medra.app.data.AssistantEvent
import dev.medra.app.data.CardAnswer
import dev.medra.app.data.askReplies
import dev.medra.app.data.keptWords
import dev.medra.app.phone.PhoneAction
import dev.medra.app.phone.PhoneResult
import java.time.OffsetDateTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The phone side of the 2026-10-23 answers in a conversation: which answers a question offers and what each sends, where a
 * phone action stands after its turn, and the calls an agent makes before its first words.
 */
class PhoneSideTest {
  private fun event(type: String, text: String) = AssistantClient.event("data: " + JsonObject(mapOf("type" to JsonPrimitive(type), "text" to JsonPrimitive(text))))

  @Test
  fun everyKindOfQuestionOffersItsAnswersAndEachSendsWhatItMeans() {
    data class Row(val ask: AssistantEvent.Ask, val replies: List<AskReply>)
    val table = listOf(
      Row(AssistantEvent.Ask("a", "Buscar en internet", ""), listOf(AskReply.Once, AskReply.No)),
      Row(AssistantEvent.Ask("a", "Apuntar en Agua", "", always = "Siempre en Agua"), listOf(AskReply.Once, AskReply.Always, AskReply.No)),
      Row(AssistantEvent.Ask("a", "Poner una alarma", "", always = "Siempre", never = "Nunca"), listOf(AskReply.Always, AskReply.Once, AskReply.Never)),
      Row(AssistantEvent.Ask("a", "Llamar", "", never = "Nunca"), listOf(AskReply.Once, AskReply.Never)),
    )
    for (row in table) assertEquals(row.ask.toString(), row.replies, askReplies(row.ask))
    val bodies = mapOf(
      AskReply.Once to """{"id":"a","allow":true}""",
      AskReply.Always to """{"id":"a","allow":true,"always":true}""",
      AskReply.Never to """{"id":"a","allow":false,"never":true}""",
      AskReply.No to """{"id":"a","allow":false}""",
    )
    assertEquals(AskReply.entries.toSet(), bodies.keys)
    for ((reply, body) in bodies) assertEquals(reply.name, body, AssistantClient.approveBody("a", reply))
    // What stays on the quiet line once answered: only a kept answer has words of its own.
    val first = table[2].ask
    assertEquals("Siempre", keptWords(first, AskReply.Always))
    assertEquals("Nunca", keptWords(first, AskReply.Never))
    assertEquals(null, keptWords(first, AskReply.Once))
  }

  @Test
  fun theServersAnswerSaysWhichAnswerWasGiven() {
    val ask = event("ask", """{"id":"a","title":"Poner una alarma","detail":"","always":"Siempre","never":"Nunca","runs":"phone","tool":"phone_alarm"}""") as AssistantEvent.Ask
    assertEquals("Nunca", ask.never)
    val table = mapOf(
      """{"id":"a","allow":true}""" to AskReply.Once,
      """{"id":"a","allow":true,"always":true}""" to AskReply.Always,
      """{"id":"a","allow":false,"never":true}""" to AskReply.Never,
      """{"id":"a","allow":false}""" to AskReply.No,
    )
    for ((json, reply) in table) {
      val answered = event("answered", json) as AssistantEvent.Answered
      assertEquals(json, reply, replyOf(answered))
      val turn = ChatTurn("x", asking = ask).answeredWith(replyOf(answered))
      assertEquals(json, keptWords(ask, reply), turn.answered?.kept)
    }
    val late = event("answered", """{"id":"q","kind":"phone","allow":true,"answer":{"done":true},"late":true}""") as AssistantEvent.Answered
    assertTrue(late.late && !late.expired)
    val expired = event("answered", """{"id":"q","kind":"phone","allow":false,"answer":null,"late":true,"expired":"expired"}""") as AssistantEvent.Answered
    assertTrue(expired.late && expired.expired)
  }

  private val now = OffsetDateTime.parse("2026-10-23T21:00:00+02:00")
  private val params: JsonObject = Json.parseToJsonElement("""{"hour":7,"minute":0}""").jsonObject
  private fun card(until: String?) = AskCard.Phone(PhoneAction("alarm", params, "Poner una alarma a las 7:00", until = until))

  @Test
  fun everyWayAPhoneActionCanEndShowsWhereItStands() {
    val done = PhoneResult(true, app = "Reloj")
    val failed = PhoneResult(false, PhoneResult.NO_APP)
    val later = "2026-10-23T22:00:00+02:00"
    val table = listOf(
      Exchange("q", card(later)) to PhoneStage.Working,
      Exchange("q", card(later), CardAnswer.Phone(done)) to PhoneStage.Ended(done, late = false),
      Exchange("q", card(later), CardAnswer.Phone(failed)) to PhoneStage.Ended(failed, late = false),
      Exchange("q", card(later), CardAnswer.Phone(done), late = true) to PhoneStage.Ended(done, late = true),
      Exchange("q", card(later), unanswered = true) to PhoneStage.Waiting(OffsetDateTime.parse(later)),
      Exchange("q", card("2026-10-23T20:00:00+02:00"), unanswered = true) to PhoneStage.Expired,
      Exchange("q", card(later), unanswered = true, expired = true) to PhoneStage.Expired,
      Exchange("q", card(null), unanswered = true) to PhoneStage.NotDone,
    )
    for ((exchange, stage) in table) assertEquals(exchange.toString(), stage, phoneStage(exchange, now))
  }

  @Test
  fun aLateAnswerFindsItsCardInAnEarlierTurn() {
    var log = ChatLog()
    var n = 0L
    fun add(e: AssistantEvent) { log = log.after(++n, e) }
    add(AssistantEvent.Message("pon una alarma"))
    add(event("ask", """{"id":"q","kind":"phone","action":"alarm","params":{"hour":7,"minute":0},"title":"Poner una alarma a las 7:00","detail":"","until":"2026-10-23T22:00:00+02:00"}""")!!)
    add(AssistantEvent.Done("Te la pongo cuando vuelvas."))
    add(AssistantEvent.Message("gracias"))
    add(AssistantEvent.Done("De nada."))
    // The phone did it later from the queue: its answer comes after another turn, and goes to the card it belongs to.
    add(event("answered", """{"id":"q","kind":"phone","allow":true,"answer":{"done":true,"app":"Reloj"},"late":true}""")!!)
    val first = log.turns.first().exchanges.single()
    assertEquals(PhoneStage.Ended(PhoneResult(true, app = "Reloj"), late = true), phoneStage(first, now))
    assertEquals("De nada.", log.turns.last().text)
    // Dropped by the server: the card says its time passed.
    var dropped = ChatLog()
    n = 0
    listOf(
      AssistantEvent.Message("pon una alarma"),
      event("ask", """{"id":"q","kind":"phone","action":"alarm","params":{"hour":7,"minute":0},"title":"Alarma","detail":"","until":"2026-10-23T22:00:00+02:00"}""")!!,
      AssistantEvent.Done("Cuando vuelvas."),
      event("answered", """{"id":"q","kind":"phone","allow":false,"answer":null,"late":true,"expired":"expired"}""")!!,
    ).forEach { dropped = dropped.after(++n, it) }
    assertEquals(PhoneStage.Expired, phoneStage(dropped.turns.single().exchanges.single(), now))
  }

  @Test
  fun theCallsBeforeTheFirstWordsShowUntilTheWordsCome() {
    var turn = ChatTurn("¿qué tengo en la compra?")
    turn = turnAfter(turn, AssistantEvent.Status("Pensando"))
    for (i in 1..4) turn = turnAfter(turn, event("step", """{"id":"c$i","tool":"notes_read","title":"Mirando tus notas","line":"Leer tu nota $i"}""")!!)
    // A model may give every call the same id: each is its own call. A sub-agent's calls stay in its own block.
    turn = turnAfter(turn, event("step", """{"id":"c1","tool":"notes_read","title":"Leyendo una nota","line":"Leer tu nota 5"}""")!!)
    val nested = AssistantClient.event("data: " + """{"type":"step","parent":"r1","run":"r2","text":"{\"id\":\"n1\",\"tool\":\"app_read\",\"title\":\"t\",\"line\":\"Leer la app\"}"}""")
    turn = turnAfter(turn, nested!!)
    assertEquals(listOf("Leer tu nota 3", "Leer tu nota 4", "Leer tu nota 5"), callsShown(turn, 3).map { it.line })
    // The words start: the calls give way.
    assertEquals(emptyList<ToolCall>(), callsShown(turnAfter(turn, AssistantEvent.Delta("Tienes")), 3))
    // A question to answer takes their place too, and so does the end of the turn.
    assertEquals(emptyList<ToolCall>(), callsShown(turnAfter(turn, AssistantEvent.Ask("a", "Escribir", "")), 3))
    assertEquals(emptyList<ToolCall>(), callsShown(turn.settled(), 3))
  }
}
