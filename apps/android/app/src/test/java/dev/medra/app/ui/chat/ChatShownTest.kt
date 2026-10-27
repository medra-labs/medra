package dev.medra.app.ui.chat

import dev.medra.app.data.AssistantClient
import dev.medra.app.data.AssistantEvent
import dev.medra.app.data.ReplySplit
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What a conversation shows of each turn's work (progressOf, the one place that decides it), over every kind of event the
 * log has and over Jose's own conversations replayed from the server's log (test resources `chat/`, deltas joined, nothing
 * else changed): the Naruto widget (an app made and changed twice, with questions and plans), the meals app whose builder
 * ran out of steps, a search for boxing gloves (three web searches) and an alarm (permissions and phone actions).
 *
 * The rules, after every event: a line that only says the agent is between steps ("Pensando") is never a step once
 * over; no list shows the same step twice in a row; the call that runs is said by the status line, not also under it;
 * while a question or a plan waits, the card is the only thing saying what runs; one action has one card; the turn's web
 * searches are one card.
 */
class ChatShownTest {
  private val settings = ChatSettings()
  private val passing = settings.passingLines

  private fun line(json: String): AssistantEvent = AssistantClient.event("data: $json") ?: error("not read: $json")

  private fun recorded(name: String): List<Pair<Long, AssistantEvent>> =
    File("src/test/resources/chat/$name").readLines().filter { it.isNotBlank() }.mapNotNull { AssistantClient.logged("data: $it")?.let { l -> l.seq to l.event } }

  /** The turns as the view model keeps them: the log folded, and each turn's words split out of its text. */
  private fun split(log: ChatLog): List<ChatTurn> = log.turns.map { t -> ReplySplit.of(t.text).let { t.copy(before = it.before, after = it.after) } }

  private fun every(steps: List<ChatStep>): List<List<ChatStep>> = listOf(steps) + steps.flatMap { every(it.children) }

  /** Checks every rule on one turn as it is shown, saying [where] it broke. */
  private fun assertShownWell(turn: ChatTurn, where: String) {
    val p = progressOf(turn, settings)
    val lists = (every(p.steps) + every(p.helpers) + listOfNotNull(p.build).flatMap { every(it) })
    for (list in lists) {
      list.forEachIndexed { i, step ->
        val runningLast = step.state == StepState.Working && i == list.lastIndex
        assertFalse("$where: a passing line kept as a step in ${list.map { it.label }}", step.label in passing && !runningLast && step.children.isEmpty() && step.helper == null)
        if (i > 0) {
          val before = list[i - 1]
          val plain = { s: ChatStep -> s.children.isEmpty() && s.helper == null && s.roles.isEmpty() }
          assertFalse("$where: the same step twice in a row in ${list.map { it.label }}", plain(step) && plain(before) && step.label == before.label)
        }
      }
    }
    // The call running is the status line: it is not listed under it as well.
    if (p.line != null) assertTrue("$where: '${p.line}' also under it", p.calls.none { it.title == p.line && it == turn.calls.lastOrNull() })
    // A card that waits is what runs: no line, no build, no calls beside it.
    if (turn.exchanges.any { it.pending }) {
      assertNull("$where: a line beside a waiting card", p.line)
      assertNull("$where: the build beside a waiting card", p.build)
      assertFalse("$where: making the answer beside a waiting card", p.makingAnswer)
    }
    // While an app is made its steps say what runs, so the status line does not.
    if (p.build != null) assertNull("$where: the status line beside the build", p.line)
    // At most one thing shimmers.
    assertTrue("$where: two lines shimmer", listOf(p.line != null || p.makingAnswer, p.proposalRunning, p.build?.lastOrNull()?.state == StepState.Working).count { it } <= 1)
    assertTrue("$where: more than one card of searches", p.cards.count { it is ShownCard.Searches } <= 1)
    if (p.cards.any { it is ShownCard.Searches }) assertTrue("$where: a search outside its card", p.cards.none { it is ShownCard.One && it.card is dev.medra.app.data.ChatCard.Search })
  }

  private fun replay(name: String): List<ChatLog> {
    var log = ChatLog()
    return recorded(name).map { (seq, event) -> log = log.after(seq, event); log }
  }

  @Test
  fun everyRecordedConversationIsShownWellAfterEveryEvent() {
    for (name in listOf("naruto.jsonl", "meals.jsonl", "gloves.jsonl", "alarm.jsonl")) {
      replay(name).forEachIndexed { k, log -> split(log).forEachIndexed { t, turn -> assertShownWell(turn, "$name event ${k + 1} turn $t") } }
    }
  }

  @Test
  fun narutoShowsTheCallInItsOwnWordsAndNoThinkingAmongItsSteps() {
    val turns = split(replay("naruto.jsonl").last())
    assertEquals(3, turns.size)
    // Before: "2 pasos dados", Pensando and Haciendo una app, and under it dozens of lines with Pensando between them.
    assertEquals(listOf("Hacer una app"), progressOf(turns[0], settings).steps.map { it.label })
    assertEquals(listOf("Mirar Naruto", "Cambiar Naruto"), progressOf(turns[1], settings).steps.map { it.label })
    val inside = progressOf(turns[0], settings).steps.single().children.map { it.label }
    assertTrue(inside.none { it in passing })
    assertTrue("$inside", inside.size < 40)
  }

  @Test
  fun narutoWhileItsPlanWaitsShowsOnlyThePlan() {
    val logs = replay("naruto.jsonl")
    val waiting = logs.map { split(it).first() }.first { t -> t.exchanges.any { it.pending && it.card is dev.medra.app.data.AskCard.Plan } }
    val p = progressOf(waiting, settings)
    assertNull(p.build)
    assertNull(p.line)
    // Once approved, the builder's steps say what runs, the latest last.
    val building = logs.map { split(it).first() }.first { t -> t.exchanges.size == 2 && t.exchanges.none { it.pending } && progressOf(t, settings).build != null }
    assertNull(progressOf(building, settings).line)
  }

  @Test
  fun theMealsBuilderThatRanOutOfStepsShowsTheCallFailed() {
    val turn = split(replay("meals.jsonl").last()).first()
    val call = progressOf(turn, settings).steps.single { it.roles.isNotEmpty() }
    assertEquals(StepState.Error, call.state)
    assertEquals("steps", call.why)
  }

  @Test
  fun theGlovesSearchesAreOneCard() {
    val turn = split(replay("gloves.jsonl").last()).single()
    val cards = progressOf(turn, settings).cards
    assertEquals(1, cards.size)
    assertEquals(3, (cards.single() as ShownCard.Searches).searches.size)
  }

  @Test
  fun anAlarmAllowedAndSetIsOneCard() {
    val turns = split(replay("alarm.jsonl").last())
    val timer = turns.single { it.said == "en 1 min" }
    assertFalse(progressOf(timer, settings).proposal)
    assertEquals(1, timer.exchanges.size)
    // A permission that no phone card says stays as its line.
    val web = ChatTurn("hora").let { turnAfter(it, line("""{"type":"ask","text":"{\"id\":\"a\",\"title\":\"Medra quiere abrir timeapi.io\",\"detail\":\"\"}"}""")) }
    assertTrue(progressOf(web.answeredWith(dev.medra.app.data.AskReply.Once), settings).proposal)
  }

  /** The start every kind of event in the table follows: a turn that thought, searched twice and is thinking again. */
  private val start = listOf(
    """{"type":"status","text":"Pensando","run":"r1"}""",
    """{"type":"status","text":"Buscando en tus notas","run":"r1"}""",
    """{"type":"step","text":"{\"id\":\"c1\",\"tool\":\"notes_search\",\"title\":\"Buscando en tus notas\",\"line\":\"Buscar «agua» en tus notas\"}","run":"r1"}""",
    """{"type":"step","text":"{\"id\":\"c2\",\"tool\":\"notes_search\",\"title\":\"Buscando en tus notas\",\"line\":\"Buscar «vasos» en tus notas\"}","run":"r1"}""",
    """{"type":"status","text":"Pensando","run":"r1"}""",
  )

  /** Every kind of event a turn's log carries, each as the server writes it. */
  private val kinds: Map<String, List<String>> = mapOf(
    "status" to listOf("""{"type":"status","text":"Leyendo una nota","run":"r1"}"""),
    "status, passing" to listOf("""{"type":"status","text":"Pensando","run":"r1"}""", """{"type":"status","text":"El modelo no respondió, lo intento otra vez","run":"r1"}"""),
    "status, the same again" to listOf("""{"type":"status","text":"Leyendo una nota","run":"r1"}""", """{"type":"status","text":"Pensando","run":"r1"}""", """{"type":"status","text":"Leyendo una nota","run":"r1"}"""),
    "step" to listOf("""{"type":"status","text":"Leyendo una nota","run":"r1"}""", """{"type":"step","text":"{\"id\":\"c3\",\"tool\":\"notes_read\",\"title\":\"Leyendo una nota\",\"line\":\"Leer tu nota Agua\"}","run":"r1"}"""),
    "role of the app maker" to listOf(
      """{"type":"status","text":"Haciendo una app","run":"r1"}""",
      """{"type":"work_start","text":"{\"role\":\"builder\",\"title\":\"Haciendo una app\"}","run":"r2","parent":"r1"}""",
      """{"type":"status","text":"Pensando","run":"r2","parent":"r1"}""",
      """{"type":"status","text":"Leyendo una guía","run":"r2","parent":"r1"}""",
      """{"type":"status","text":"Pensando","run":"r2","parent":"r1"}""",
      """{"type":"status","text":"Leyendo una guía","run":"r2","parent":"r1"}""",
      """{"type":"status","text":"Pensando","run":"r2","parent":"r1"}""",
    ),
    "nested step" to listOf("""{"type":"step","text":"{\"id\":\"n1\",\"tool\":\"app_read\",\"title\":\"t\",\"line\":\"Leer la app\"}","run":"r2","parent":"r1"}"""),
    "another agent" to listOf(
      """{"type":"status","text":"Pidiendo ayuda a otro agente","run":"r1"}""",
      """{"type":"work_start","text":"{\"agent\":\"planner\",\"name\":\"Planner\",\"task\":\"Un plan\"}","run":"r3","parent":"r1"}""",
      """{"type":"status","text":"Pensando","run":"r3","parent":"r1"}""",
      """{"type":"status","text":"Mirando tus notas","run":"r3","parent":"r1"}""",
      """{"type":"status","text":"Pensando","run":"r3","parent":"r1"}""",
    ),
    "work end" to listOf(
      """{"type":"work_start","text":"{\"agent\":\"planner\",\"name\":\"Planner\",\"task\":\"Un plan\"}","run":"r3","parent":"r1"}""",
      """{"type":"status","text":"Mirando tus notas","run":"r3","parent":"r1"}""",
      """{"type":"work_end","text":"{\"ok\":true,\"said\":\"Hecho\"}","run":"r3","parent":"r1"}""",
    ),
    "permission asked" to listOf("""{"type":"ask","text":"{\"id\":\"p1\",\"title\":\"Medra quiere abrir timeapi.io\",\"detail\":\"\"}","run":"r1"}"""),
    "permission answered" to listOf(
      """{"type":"ask","text":"{\"id\":\"p1\",\"title\":\"Medra quiere abrir timeapi.io\",\"detail\":\"\"}","run":"r1"}""",
      """{"type":"answered","text":"{\"id\":\"p1\",\"allow\":true}","run":"r1"}""",
      """{"type":"status","text":"Medra quiere abrir timeapi.io","run":"r1"}""",
    ),
    "question card" to listOf(
      """{"type":"status","text":"Haciendo una app","run":"r1"}""",
      """{"type":"work_start","text":"{\"role\":\"planner\",\"title\":\"Haciendo una app\"}","run":"r2","parent":"r1"}""",
      """{"type":"status","text":"Preguntándote","run":"r2","parent":"r1"}""",
      """{"type":"ask","text":"{\"id\":\"q1\",\"kind\":\"questions\",\"title\":\"¿Cómo?\",\"detail\":\"\",\"questions\":[{\"header\":\"Estilo\",\"question\":\"¿Cómo?\",\"options\":[{\"label\":\"A\"},{\"label\":\"B\"}]}]}","run":"r2","parent":"r1"}""",
    ),
    "plan" to listOf(
      """{"type":"status","text":"Haciendo una app","run":"r1"}""",
      """{"type":"work_start","text":"{\"role\":\"planner\",\"title\":\"Haciendo una app\"}","run":"r2","parent":"r1"}""",
      """{"type":"status","text":"Escribiendo el plan","run":"r2","parent":"r1"}""",
      """{"type":"ask","text":"{\"id\":\"q2\",\"kind\":\"plan\",\"title\":\"Agua\",\"detail\":\"Un vaso\",\"plan\":\"Un vaso cada hora\"}","run":"r2","parent":"r1"}""",
    ),
    "phone action" to listOf(
      """{"type":"ask","text":"{\"id\":\"p2\",\"title\":\"Medra quiere poner una alarma a las 20:21\",\"detail\":\"\"}","run":"r1"}""",
      """{"type":"answered","text":"{\"id\":\"p2\",\"allow\":true}","run":"r1"}""",
      """{"type":"status","text":"Medra quiere poner una alarma a las 20:21","run":"r1"}""",
      """{"type":"ask","text":"{\"id\":\"p3\",\"kind\":\"phone\",\"action\":\"alarm\",\"params\":{\"hour\":20,\"minute\":21},\"title\":\"Poner una alarma a las 20:21\",\"detail\":\"\"}","run":"r1"}""",
      """{"type":"answered","text":"{\"id\":\"p3\",\"kind\":\"phone\",\"allow\":true,\"answer\":{\"done\":true,\"app\":\"Reloj\"}}","run":"r1"}""",
    ),
    "cards" to listOf(
      """{"type":"card","text":"{\"kind\":\"search\",\"query\":\"guantes\",\"sources\":[{\"title\":\"A\",\"url\":\"https://a.es\"}]}","run":"r1"}""",
      """{"type":"card","text":"{\"kind\":\"search\",\"query\":\"guantes 12 oz\",\"sources\":[{\"title\":\"B\",\"url\":\"https://b.es\"}]}","run":"r1"}""",
    ),
    "delta" to listOf("""{"type":"delta","text":"Tienes dos notas.","run":"r1"}"""),
    "retry" to listOf("""{"type":"delta","text":"Tienes","run":"r1"}""", """{"type":"retry","text":"{\"cause\":\"tool\"}","run":"r1"}""", """{"type":"status","text":"Pensando","run":"r1"}"""),
    "done" to listOf("""{"type":"done","text":"Tienes dos notas.","run":"r1"}"""),
    "stopped" to listOf("""{"type":"stopped","text":"","run":"r1"}"""),
    "failed" to listOf("""{"type":"error","text":"boom","run":"r1"}"""),
  )

  @Test
  fun everyKindOfEventIsShownWellWhileItWorksAndOnceDone() {
    for ((kind, lines) in kinds) {
      var turn = ChatTurn("¿cuánta agua?")
      (start + lines).forEachIndexed { i, json ->
        turn = turnAfter(turn, line(json))
        assertShownWell(turn, "$kind, event ${i + 1}")
      }
      val done = turnAfter(turn, line("""{"type":"done","text":"Listo.","run":"r1"}"""))
      assertShownWell(done, "$kind, done")
      // The two searches of the start are two steps in their own words, and no Pensando is left.
      val steps = progressOf(done, settings).steps.map { it.label }
      assertEquals("$kind: $steps", listOf("Buscar «agua» en tus notas", "Buscar «vasos» en tus notas"), steps.take(2))
    }
  }

  @Test
  fun theCallRunningIsTheStatusLineAndJoinsTheListOnceOver() {
    var turn = ChatTurn("¿cuánta agua?")
    start.take(4).forEach { turn = turnAfter(turn, line(it)) }
    val running = progressOf(turn, settings)
    assertEquals("Buscando en tus notas", running.line)
    assertEquals(listOf("Buscar «agua» en tus notas"), running.calls.map { it.line })
    turn = turnAfter(turn, line(start[4]))
    assertEquals(listOf("Buscar «agua» en tus notas", "Buscar «vasos» en tus notas"), progressOf(turn, settings).calls.map { it.line })
  }
}
