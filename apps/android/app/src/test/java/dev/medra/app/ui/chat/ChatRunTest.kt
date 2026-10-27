package dev.medra.app.ui.chat

import android.os.Looper
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sun.net.httpserver.HttpServer
import dev.medra.app.data.AgentsClient
import dev.medra.app.data.AssistantClient
import dev.medra.app.data.Connection
import dev.medra.app.data.ConversationStore
import dev.medra.app.data.MedraAppsClient
import dev.medra.app.data.MemoryCredentials
import dev.medra.app.data.NetworkView
import dev.medra.app.data.Probe
import dev.medra.app.data.Server
import dev.medra.app.phone.PhoneAction
import dev.medra.app.phone.PhoneActor
import dev.medra.app.phone.PhoneResult
import dev.medra.app.settings.ConnectionSettings
import java.net.InetSocketAddress
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick

/**
 * Leaving a conversation while its turn runs, and coming back. The turn runs on a stand-in of the server (POST /runs and
 * a log read with GET /conversations/{id}/events?after=N), so it goes on while no screen watches it; the conversation
 * opened again shows the message, what ran and the answer, each once.
 */
@RunWith(AndroidJUnit4::class)
class ChatRunTest {
  @get:org.junit.Rule val rule = androidx.compose.ui.test.junit4.createComposeRule()
  /** The stand-in server's log: each event with its number, as services/src/medra/harness/runs.py keeps it. */
  private val log = ArrayList<String>()
  @Volatile private var running = false
  @Volatile private var closed = false
  private val reads = ArrayList<Long>()
  /** The steers an agent read, which can no longer be taken back. */
  private val readSteers = HashSet<String>()
  private lateinit var http: HttpServer
  private val scope = CoroutineScope(SupervisorJob())
  private lateinit var connection: Connection
  private val dir = Files.createTempDirectory("conversations").toFile()
  /** What the phone last sent to POST /runs. */
  @Volatile private var started: kotlinx.serialization.json.JsonObject? = null
  /** The conversations the phone asked the server to delete (an incognito one, as it closes). */
  private val deleted = java.util.concurrent.CopyOnWriteArrayList<String>()
  /** The questions a turn waits on, as harness/approvals.py keeps them, and the answers the phone sent to POST /approve. */
  private val waitingIds = java.util.Collections.synchronizedSet(HashSet<String>())
  private val approved = java.util.concurrent.CopyOnWriteArrayList<kotlinx.serialization.json.JsonObject>()

  private fun event(type: String, text: String = ""): Unit = synchronized(log) {
    log += buildJsonObject { put("seq", log.size + 1); put("type", type); put("text", text); put("run", "r1") }.toString()
    if (type in setOf("done", "error", "stopped")) running = false
  }

  @Before
  fun serve() {
    http = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    // A log that is being followed holds its request open, so each request gets a thread of its own.
    http.executor = java.util.concurrent.Executors.newCachedThreadPool()
    http.createContext("/runs") { exchange ->
      val body = Json.parseToJsonElement(exchange.requestBody.readBytes().decodeToString()).jsonObject
      started = body
      val after = synchronized(log) { log.size }
      running = true
      event("message", body.getValue("message").jsonPrimitive.content)
      val reply = buildJsonObject { put("conversation", "c1"); put("run", "r1"); put("after", after) }.toString().toByteArray()
      exchange.responseHeaders.add("connection", "close")
      exchange.sendResponseHeaders(200, reply.size.toLong())
      exchange.responseBody.use { it.write(reply) }
    }
    http.createContext("/conversations/c1/events") { exchange ->
      if (exchange.requestMethod == "POST") {
        val body = Json.parseToJsonElement(exchange.requestBody.readBytes().decodeToString()).jsonObject
        event(body.getValue("type").jsonPrimitive.content, body.getValue("data").toString())
        val reply = buildJsonObject { put("seq", synchronized(log) { log.size }) }.toString().toByteArray()
        exchange.responseHeaders.add("connection", "close")
        exchange.sendResponseHeaders(200, reply.size.toLong())
        exchange.responseBody.use { it.write(reply) }
        return@createContext
      }
      var seen = exchange.requestURI.query.substringAfter("after=").substringBefore('&').toLong()
      synchronized(reads) { reads += seen }
      exchange.responseHeaders.add("content-type", "text/event-stream")
      exchange.responseHeaders.add("connection", "close")
      exchange.sendResponseHeaders(200, 0)
      runCatching {
        exchange.responseBody.use { out ->
          while (true) {
            val fresh = synchronized(log) { log.drop(seen.toInt()) }
            for (line in fresh) { out.write("data: $line\n\n".toByteArray()); seen++ }
            out.flush()
            if (closed || !running && synchronized(log) { log.size.toLong() == seen }) break
            Thread.sleep(20)
          }
        }
      }
    }
    // A line written while the turn works waits as a steer with an id; one not read yet can be taken back (harness/steering.py).
    http.createContext("/conversations/c1/steer") { exchange ->
      val id = exchange.requestURI.path.removePrefix("/conversations/c1/steer").trim('/')
      val (code, reply) = synchronized(log) {
        when {
          exchange.requestMethod == "POST" && running -> {
            val text = Json.parseToJsonElement(exchange.requestBody.readBytes().decodeToString()).jsonObject.getValue("text").jsonPrimitive.content
            val steer = "s${log.size + 1}"
            event("steer", buildJsonObject { put("id", steer); put("text", text) }.toString())
            200 to buildJsonObject { put("seq", log.size); put("id", steer) }.toString()
          }
          exchange.requestMethod == "DELETE" && id !in readSteers -> { event("steer_removed", buildJsonObject { put("id", id) }.toString()); 200 to "{}" }
          else -> 409 to "{}"
        }
      }
      val bytes = reply.toByteArray()
      exchange.responseHeaders.add("connection", "close")
      exchange.sendResponseHeaders(code, bytes.size.toLong())
      exchange.responseBody.use { it.write(bytes) }
    }
    http.createContext("/conversations/c1") { exchange ->
      if (exchange.requestMethod == "DELETE") deleted += "c1"
      val reply = """{"ok": true}""".toByteArray()
      exchange.responseHeaders.add("connection", "close")
      exchange.sendResponseHeaders(200, reply.size.toLong())
      exchange.responseBody.use { it.write(reply) }
    }
    http.createContext("/approve") { exchange ->
      val (code, reply) = if (exchange.requestMethod == "GET") {
        200 to buildJsonObject { put("waiting", exchange.requestURI.path.substringAfterLast('/') in waitingIds) }.toString()
      } else {
        val body = Json.parseToJsonElement(exchange.requestBody.readBytes().decodeToString()).jsonObject
        val id = body.getValue("id").jsonPrimitive.content
        val took = waitingIds.remove(id)
        if (took) {
          approved += body
          event("answered", buildJsonObject { put("id", id); put("allow", true); put("answer", body.getValue("answer")) }.toString())
        }
        200 to buildJsonObject { put("accepted", took) }.toString()
      }
      val bytes = reply.toByteArray()
      exchange.responseHeaders.add("connection", "close")
      exchange.sendResponseHeaders(code, bytes.size.toLong())
      exchange.responseBody.use { it.write(bytes) }
    }
    http.createContext("/examples") { exchange ->
      val reply = """{"examples": [{"text": "¿Cómo voy en Agua?", "icon": "droplet", "kind": "app"}, {"text": "", "icon": "x"}, {"text": "¿Qué tiempo hará mañana?", "icon": "cloud-sun", "kind": "general"}]}""".toByteArray()
      exchange.responseHeaders.add("connection", "close")
      exchange.sendResponseHeaders(200, reply.size.toLong())
      exchange.responseBody.use { it.write(reply) }
    }
    http.createContext("/") { exchange ->
      val reply = if (exchange.requestURI.path == "/apps") "[]".toByteArray() else ByteArray(0)
      exchange.responseHeaders.add("connection", "close")
      exchange.sendResponseHeaders(if (reply.isEmpty()) 404 else 200, if (reply.isEmpty()) -1 else reply.size.toLong())
      exchange.responseBody.close()
    }
    http.start()
    connection = Connection(ConnectionSettings(defaultAddress = null), MemoryCredentials(Server("http://127.0.0.1:${http.address.port}", "t")), { NetworkView(true, false) }, scope, probe = { _, _ -> Probe.Answered })
  }

  @After
  fun close() {
    closed = true
    http.stop(0)
    scope.cancel()
  }

  private fun open(id: String?, app: String? = null, appName: String? = null, incognito: Boolean = false, phone: PhoneActor = PhoneActor { error("no phone action expected") }): Pair<ViewModelStore, ChatViewModel> {
    val store = ViewModelStore()
    val factory = object : ViewModelProvider.Factory {
      @Suppress("UNCHECKED_CAST")
      override fun <T : ViewModel> create(modelClass: Class<T>): T = ChatViewModel(
        ApplicationProvider.getApplicationContext(), id, null, ConversationStore(dir), AssistantClient(connection), AgentsClient(connection), MedraAppsClient(connection), connection = connection,
        app = app, appName = appName, incognito = incognito, phone = phone,
      ) as T
    }
    return store to ViewModelProvider(store, factory)[ChatViewModel::class.java]
  }

  /** The view model works on the main thread and the calls on other threads: let both run until [ok], for real time (up to 30 s: the first test of a run also warms Robolectric up). */
  private fun until(what: String, ok: () -> Boolean) {
    repeat(1500) {
      shadowOf(Looper.getMainLooper()).idle()
      if (ok()) return
      Thread.sleep(20)
    }
    throw AssertionError("timed out waiting for $what; log $log; reads $reads; files ${dir.listFiles()?.map { it.name + ':' + it.readText().take(400) }}")
  }

  private fun messages(): List<String> = synchronized(log) {
    log.map { Json.parseToJsonElement(it).jsonObject }.filter { it.getValue("type").jsonPrimitive.content == "message" }.map { it.getValue("text").jsonPrimitive.content }
  }

  @Test
  fun aLineWrittenWhileItWorksWaitsAndGoesAsTheNextMessageWhenNoAgentReadIt() {
    val (_, chat) = open(null)
    chat.send("organiza mi semana")
    until("the message in the log") { synchronized(log) { log.isNotEmpty() } }
    event("status", "Looking at your notes")
    until("the status") { chat.turns.value.lastOrNull()?.status != null }
    assertTrue(chat.say("deja las mañanas libres"))
    until("the line waiting") { chat.queued.value.map { it.text } == listOf("deja las mañanas libres") && chat.queued.value.single().id != null }
    // The turn ends before any agent read it: it goes as the next message, once, and nothing waits any more.
    event("done", "Tu semana.")
    until("the next message") { messages() == listOf("organiza mi semana", "deja las mañanas libres") }
    until("nothing waiting") { chat.queued.value.isEmpty() }
    event("done", "Con las mañanas libres.")
    until("the second answer") { chat.turns.value.size == 2 && chat.turns.value.last().complete }
    assertEquals(listOf("organiza mi semana", "deja las mañanas libres"), messages())
  }

  @Test
  fun aLineReadByTheAgentMovesUnderTheMessageAndOneTakenBackGoesToTheBar() {
    val (_, chat) = open(null)
    chat.send("organiza mi semana")
    until("the message in the log") { synchronized(log) { log.isNotEmpty() } }
    event("status", "Looking at your notes")
    until("the status") { chat.turns.value.lastOrNull()?.status != null }
    chat.say("mañanas libres")
    until("the first line on the server") { chat.queued.value.singleOrNull()?.id != null }
    val read = chat.queued.value.single().id!!
    synchronized(log) { readSteers += read }
    event("steer_read", buildJsonObject { put("ids", kotlinx.serialization.json.JsonArray(listOf(JsonPrimitive(read)))) }.toString())
    until("the read line under the message") { chat.queued.value.isEmpty() && chat.turns.value.last().steers.single().read }
    chat.say("en inglés")
    until("the second line on the server") { chat.queued.value.singleOrNull()?.id != null }
    var back: String? = null
    chat.pullBack(back = { back = it })
    until("the line back in the bar") { back == "en inglés" && chat.queued.value.isEmpty() }
    event("done", "Tu semana.")
    until("the answer") { chat.turns.value.last().complete }
    // Taken back, it is not sent.
    assertEquals(listOf("organiza mi semana"), messages())
  }

  @Test
  fun aConversationOpenedFromAnAppTellsTheServerAndIsKeptMarkedWithIt() {
    val (screen, first) = open(null, app = "agua", appName = "Agua")
    assertTrue(first.send("ponle una gráfica por semanas"))
    until("the message in the log") { synchronized(log) { log.isNotEmpty() } }
    assertEquals("agua", started!!["app"]!!.jsonPrimitive.content)
    event("done", "Hecho.")
    until("the answer") { first.turns.value.lastOrNull()?.complete == true }
    until("kept") { ConversationStore(dir).load("c1")?.app == "agua" }
    assertEquals("Agua", ConversationStore(dir).load("c1")!!.appName)
    screen.clear()
    // Taken up again from Conversaciones, it is still the app's.
    val (_, back) = open("c1")
    until("drawn again") { back.turns.value.lastOrNull()?.complete == true }
    running = true
    assertTrue(back.send("¿y ahora?"))
    until("the second message") { synchronized(log) { log.count { it.contains("\"message\"") } } >= 2 }
    assertEquals("agua", started!!["app"]!!.jsonPrimitive.content)
    event("done", "Ya está.")
    until("the second answer") { back.turns.value.size == 2 && back.turns.value.last().complete }
  }

  @Test
  fun theSheetInAnAppIsMedraWithTheAppAndItsThread() {
    val (_, chat) = open(null, app = "agua", appName = "Agua")
    var closed = false
    rule.mainClock.autoAdvance = false
    rule.setContent { androidx.compose.material3.MaterialTheme { dev.medra.app.ui.apps.AppMedraSheet(chat, "Agua", onNew = {}, onClose = { closed = true }, changed = {}) } }
    rule.mainClock.advanceTimeBy(1_000)
    rule.onNodeWithText("Medra · Agua").assertExists()
    rule.onNodeWithText("Ask about Agua, log something in it or ask for a change.").assertExists()
    chat.send("¿cuánto llevo hoy?")
    until("the message in the log") { synchronized(log) { log.isNotEmpty() } }
    event("done", "Llevas 750 ml.")
    until("the answer") { chat.turns.value.lastOrNull()?.complete == true }
    rule.mainClock.advanceTimeBy(2_000)
    rule.onNodeWithText("¿cuánto llevo hoy?").assertExists()
    rule.onNodeWithContentDescription("Close").performClick()
    assertTrue(closed)
  }

  @Test
  fun theChatOverTheScreenStreamsItsAnswerAndExpandsIntoTheSameConversation() {
    val (_, chat) = open(null)
    var expanded: String? = "none"
    rule.mainClock.autoAdvance = false
    rule.setContent { androidx.compose.material3.MaterialTheme { ChatPanel(chat, "Medra", onClose = {}, onExpand = { expanded = chat.conversation }, quote = "fotosíntesis", quoteFormat = "«%1\$s»\n\n%2\$s") } }
    rule.mainClock.advanceTimeBy(1_000)
    // Before anything is said the quote waits above the field, and expanding opens a new conversation.
    rule.onNodeWithText("fotosíntesis").assertExists()
    rule.onNodeWithContentDescription("Open full screen").assertExists()
    chat.say("«fotosíntesis»\n\n¿qué es?")
    until("the message in the log") { synchronized(log) { log.isNotEmpty() } }
    event("done", "Es cómo las plantas hacen su alimento con la luz.")
    until("the answer") { chat.turns.value.lastOrNull()?.complete == true }
    rule.mainClock.advanceTimeBy(2_000)
    rule.onNodeWithText("Es cómo las plantas hacen su alimento con la luz.", substring = true).assertExists()
    // The quote went with the first message.
    assertTrue(chat.turns.value.first().said.startsWith("«fotosíntesis»"))
    rule.onNodeWithContentDescription("Open full screen").performClick()
    org.junit.Assert.assertNotNull(chat.conversation)
    assertEquals(chat.conversation, expanded)
  }

  @Test
  fun aTurnGoesOnWhileTheConversationIsClosedAndIsThereWhenItOpens() {
    val (screen, first) = open(null)
    assertTrue(first.send("¿qué notas tengo?"))
    until("the message in the log") { synchronized(log) { log.isNotEmpty() } }
    event("status", "Looking at your notes")
    until("the status") { first.turns.value.lastOrNull()?.status == "Looking at your notes" }
    // The person leaves: the screen's view model goes, and the turn goes on on the server.
    screen.clear()
    event("delta", "Tienes ")
    event("delta", "tres notas.")
    event("done", "Tienes tres notas.")
    // They come back to the conversation, from the list.
    val (_, back) = open("c1")
    until("the answer") { back.turns.value.lastOrNull()?.complete == true }
    val turns = back.turns.value
    assertEquals(1, turns.size)
    assertEquals("¿qué notas tengo?", turns[0].said)
    assertEquals("Tienes tres notas.", turns[0].text)
    assertEquals(listOf("Looking at your notes"), progressOf(turns[0]).steps.map { it.label })
  }

  @Test
  fun comingBackWhileItStillRunsShowsWhatRunsOnceAndThenTheAnswer() {
    val (screen, first) = open(null)
    first.send("hola")
    until("the message in the log") { synchronized(log) { log.isNotEmpty() } }
    event("status", "Looking at your notes")
    until("the status") { first.turns.value.lastOrNull()?.status != null }
    screen.clear()
    event("delta", "Ho")
    val (_, back) = open("c1")
    until("the words so far") { back.turns.value.lastOrNull()?.text == "Ho" }
    val now = back.turns.value.single()
    assertTrue(now.working)
    // What runs is one line, once, and the words that came while away are there once.
    assertEquals("Looking at your notes", progressOf(now).line)
    assertEquals(listOf("Looking at your notes"), now.steps.map { it.label })
    event("delta", "la.")
    event("done", "Hola.")
    until("the answer") { back.turns.value.single().complete }
    assertEquals("Hola.", back.turns.value.single().text)
    assertFalse(back.turns.value.single().working)
    // The conversation was drawn again from the whole log, which the server gave from its start.
    assertEquals(0L, synchronized(reads) { reads.last() })
  }

  @Test
  fun everythingATurnShowedIsThereWhenTheConversationOpensAgain() {
    val (screen, first) = open(null)
    first.send("hazme una app para el agua")
    until("the message in the log") { synchronized(log) { log.isNotEmpty() } }
    event("ask", buildJsonObject { put("id", "ask_1"); put("title", "Making an app"); put("detail", "template: tracker") }.toString())
    event("answered", buildJsonObject { put("id", "ask_1"); put("allow", JsonPrimitive(true)) }.toString())
    event("status", "Making an app")
    event("app", buildJsonObject { put("type", "app"); put("action", "made"); put("id", "agua"); put("name", "Agua"); put("icon", "glass-water"); put("template", "tracker"); put("template_name", "Tracker") }.toString())
    event("delta", "Hecha.")
    event("offer", buildJsonObject { put("type", "offer"); put("id", "offer-counter-correr"); put("kind", "app"); put("title", "Habit: Running"); put("name", "Running"); put("template", "counter") }.toString())
    event("done", "Hecha.")
    until("the answer") { first.turns.value.lastOrNull()?.complete == true }
    screen.clear()
    // The person turned the offer down on another visit: that is in the log too.
    event("offer_declined", buildJsonObject { put("id", "offer-counter-correr") }.toString())
    val (_, back) = open("c1")
    until("the conversation drawn again") { back.turns.value.singleOrNull()?.let { it.complete && it.offers.isNotEmpty() && it.offers[0].state == OfferState.Declined } == true }
    val turn = back.turns.value.single()
    assertEquals(listOf("agua"), turn.apps.map { it.app.id })
    assertEquals(Answered("Making an app", true), turn.answered)
    // And its card still opens the app.
    val opened = ArrayList<String>()
    rule.mainClock.autoAdvance = false
    rule.setContent {
      androidx.compose.runtime.CompositionLocalProvider(dev.medra.app.ui.apps.LocalOpenApp provides { id: String -> opened += id }) {
        androidx.compose.material3.MaterialTheme { TurnView(turn, canRetry = false, onSay = {}, onTap = {}, onAnswer = {}, onOffer = { _, _ -> }, onRetry = {}) }
      }
    }
    rule.mainClock.advanceTimeBy(2_000)
    rule.onNodeWithContentDescription("Open Agua").performClick()
    assertEquals(listOf("agua"), opened)
  }

  @Test
  fun aTapThatAsksTheAgentIsANewMessageAndTheScreenItCameFromStaysAsItWas() {
    val screenText = "```openui-lang\nroot = Reply([red, blue])\nred = Button(\"Rojo\", @ToAssistant(\"Rojo\"))\nblue = Button(\"Azul\", @ToAssistant(\"Azul\", \"tono frío\"))\n```"
    val (screen, first) = open(null)
    first.send("¿rojo o azul?")
    until("the message in the log") { synchronized(log) { log.isNotEmpty() } }
    event("done", screenText)
    until("the screen") { first.turns.value.singleOrNull()?.let { it.complete && it.screen.piece != null } == true }
    // The person taps Azul: it goes as their next message, with its context, and what was tapped is chosen at once.
    first.press(0, "g:root", "Azul") { first.tap(0, "blue") }
    assertEquals(mapOf("g:root" to "Azul"), first.turns.value.first().chosen)
    until("the tap as a new message") { messages() == listOf("¿rojo o azul?", "Azul\n\nContext: \"tono frío\"") }
    until("the new turn") { first.turns.value.size == 2 }
    assertEquals("Azul", spoken(first.turns.value[1].said))
    event("done", "Buena elección.")
    until("the answer in its own turn") { first.turns.value.getOrNull(1)?.complete == true }
    // The screen the agent made first is the same text, and only says what was chosen.
    assertEquals(screenText, first.turns.value[0].text)
    assertEquals("Buena elección.", first.turns.value[1].text)
    until("the choice in the log") { synchronized(log) { log.any { it.contains("\"chose\"") } } }
    assertFalse(synchronized(log) { log.any { it.contains("\"edited\"") } })
    val kept = synchronized(log) { log.map { Json.parseToJsonElement(it).jsonObject } }
    val chose = kept.first { it["type"]!!.jsonPrimitive.content == "chose" }
    assertEquals(buildJsonObject { put("turn", 0); put("group", "g:root"); put("label", "Azul") }, Json.parseToJsonElement(chose["text"]!!.jsonPrimitive.content))
    screen.clear()
    // Opened again, it is drawn from the log: the same choice on the same screen, and the answer after it.
    val (_, back) = open("c1")
    until("the conversation drawn again") { back.turns.value.size == 2 && back.turns.value[0].chosen.isNotEmpty() && back.turns.value[1].complete }
    assertEquals(mapOf("g:root" to "Azul"), back.turns.value[0].chosen)
    assertEquals(screenText, back.turns.value[0].text)
    // A tap that tells nothing to the agent (here, nothing at all) is no choice.
    back.press(0, "g:root", "Rojo") {}
    assertEquals(mapOf("g:root" to "Azul"), back.turns.value[0].chosen)
  }

  @Test
  fun aConversationKeptWhenATapPatchedTheScreenStillOpensWithThatScreen() {
    // Before taps answered as new messages, the phone kept the screen the model changed (`edited`). Such a log opens as it was.
    val screenText = "```openui-lang\nroot = Reply([red, blue])\nred = Button(\"Rojo\", @ToAssistant(\"Rojo\"))\nblue = Button(\"Azul\", @ToAssistant(\"Azul\"))\n```"
    val changed = "```openui-lang\nroot = Reply([red, blue, note])\nred = Button(\"Rojo\", @ToAssistant(\"Rojo\"))\nblue = Button(\"Azul\", @ToAssistant(\"Azul\"))\nnote = Text(\"Buena elección\")\n```"
    val (screen, first) = open(null)
    first.send("¿rojo o azul?")
    until("the message in the log") { synchronized(log) { log.isNotEmpty() } }
    event("done", screenText)
    until("the screen") { first.turns.value.singleOrNull()?.complete == true }
    screen.clear()
    event("chose", buildJsonObject { put("turn", 0); put("group", "g:root"); put("label", "Azul") }.toString())
    event("edited", buildJsonObject { put("turn", 0); put("text", changed) }.toString())
    val (_, back) = open("c1")
    until("the old conversation drawn again") { back.turns.value.singleOrNull()?.let { it.text == changed && it.chosen.isNotEmpty() && it.screen.piece != null } == true }
    assertEquals(mapOf("g:root" to "Azul"), back.turns.value.single().chosen)
  }

  @Test
  fun aQuestionAskedWhileAwayIsThereWhenTheConversationOpens() {
    val (screen, first) = open(null)
    first.send("apunta leche")
    until("the message in the log") { synchronized(log) { log.isNotEmpty() } }
    until("the conversation kept on the phone") { java.io.File(dir, "c1.json").exists() }
    screen.clear()
    event("ask", buildJsonObject { put("id", "ask_1"); put("title", "Saving to a note"); put("detail", "name: Compra") }.toString())
    val (_, back) = open("c1")
    until("the question") { back.turns.value.lastOrNull()?.asking?.id == "ask_1" }
    back.answer(0, dev.medra.app.data.AskReply.Once)
    event("answered", buildJsonObject { put("id", "ask_1"); put("allow", JsonPrimitive(true)) }.toString())
    event("status", "Saving to a note")
    event("done", "Apuntado.")
    until("the answer") { back.turns.value.single().complete }
    val turn = back.turns.value.single()
    assertEquals(Answered("Saving to a note", true), turn.answered)
    // The allowed step shows in its answered line only.
    assertTrue(progressOf(turn).steps.isEmpty())
  }

  @Test
  fun theTitleComesInTheLogAndTheNameThePersonGivesIsKept() {
    var asked: String? = null
    http.createContext("/conversations/c1/title") { exchange ->
      val name = Json.parseToJsonElement(exchange.requestBody.readBytes().decodeToString()).jsonObject.getValue("title").jsonPrimitive.content
      asked = name
      event("title", buildJsonObject { put("title", name); put("by", "person") }.toString())
      val reply = buildJsonObject { put("id", "c1"); put("title", name); put("by", "person") }.toString().toByteArray()
      exchange.responseHeaders.add("connection", "close")
      exchange.sendResponseHeaders(200, reply.size.toLong())
      exchange.responseBody.use { it.write(reply) }
    }
    val (_, chat) = open(null)
    assertFalse(chat.canRename())
    chat.send("¿me ayudas a planear los entrenos de la semana?")
    until("the message in the log") { synchronized(log) { log.isNotEmpty() } }
    event("delta", "Claro.")
    // The titler answers while the answer is written; the title is the header's, never a turn.
    event("title", buildJsonObject { put("title", "Plan de entrenos"); put("by", "model") }.toString())
    event("done", "Claro.")
    until("the title") { chat.title.value == "Plan de entrenos" }
    until("the answer") { chat.turns.value.singleOrNull()?.complete == true }
    val stored = ConversationStore(dir)
    until("the title kept on the phone") { stored.load("c1")?.titleBy == "model" }
    assertEquals("Plan de entrenos", stored.load("c1")!!.title)
    assertTrue(chat.canRename())
    chat.rename("  Mis   entrenos ")
    until("the name kept") { stored.load("c1")?.let { it.title == "Mis entrenos" && it.titleBy == "person" } == true }
    assertEquals("Mis entrenos", asked)
    assertEquals("Mis entrenos", chat.title.value)
    // Opened again, the conversation has the person's name before and after its log is read.
    val (_, back) = open("c1")
    until("the log read again") { back.turns.value.singleOrNull()?.complete == true }
    assertEquals("Mis entrenos", back.title.value)
  }

  @Test
  fun aNameTheServerDidNotTakeGoesBackAndSaysSo() {
    val (_, chat) = open(null)
    chat.send("hola")
    until("the message in the log") { synchronized(log) { log.isNotEmpty() } }
    event("title", buildJsonObject { put("title", "Saludo"); put("by", "model") }.toString())
    event("done", "Hola.")
    until("the title") { chat.title.value == "Saludo" }
    var failed = false
    // The stand-in has no /title: the server does not take the name.
    chat.rename("Mi saludo") { failed = true }
    until("the failure") { failed }
    assertEquals("Saludo", chat.title.value)
  }

  @Test
  fun anIncognitoConversationSaysSoToTheServerIsNeverKeptAndIsDeletedWhenItCloses() {
    val (screen, chat) = open(null, incognito = true)
    assertTrue(chat.incognito.value)
    assertTrue(chat.send("algo que no quiero guardar"))
    until("the message in the log") { synchronized(log) { log.isNotEmpty() } }
    assertEquals(true, started!!["incognito"]?.jsonPrimitive?.content?.toBooleanStrictOrNull())
    // Once it started it stays incognito.
    assertFalse(chat.setIncognito(false))
    event("done", "Vale.")
    until("the answer") { chat.turns.value.lastOrNull()?.complete == true }
    Thread.sleep(200)
    shadowOf(Looper.getMainLooper()).idle()
    assertEquals(null, ConversationStore(dir).load("c1"))
    screen.clear()
    until("the server told to delete it") { deleted.contains("c1") }
  }

  @Test
  fun aConversationThatIsNotIncognitoIsKeptAndNotDeleted() {
    val (screen, chat) = open(null)
    assertFalse(chat.incognito.value)
    chat.send("hola")
    until("the message in the log") { synchronized(log) { log.isNotEmpty() } }
    assertEquals(null, started!!["incognito"])
    event("done", "Hola.")
    until("kept") { ConversationStore(dir).load("c1") != null }
    screen.clear()
    Thread.sleep(200)
    assertTrue(deleted.isEmpty())
  }

  @Test
  fun anEmptyConversationOffersTheExamplesTheServerMadeForThePerson() {
    val (_, chat) = open(null)
    until("the examples") { chat.examples.value.isNotEmpty() }
    assertEquals(listOf("¿Cómo voy en Agua?", "¿Qué tiempo hará mañana?"), chat.examples.value.map { it.text })
    assertEquals("droplet", chat.examples.value.first().icon)
  }

  @Test
  fun aPhoneActionIsDoneOnceOnScreenAndTheServerHearsWhatReallyShowed() {
    val done = java.util.concurrent.CopyOnWriteArrayList<PhoneAction>()
    val (_, chat) = open(null, phone = PhoneActor { done += it; PhoneResult(true, app = "Reloj") })
    chat.send("pon una alarma a las 7")
    until("the message in the log") { synchronized(log) { log.isNotEmpty() } }
    chat.onScreen(false)
    waitingIds += "ask_p"
    event("ask", buildJsonObject { put("id", "ask_p"); put("kind", "phone"); put("action", "alarm"); put("params", buildJsonObject { put("hour", 7); put("minute", 0) }); put("title", "Poner una alarma a las 7:00"); put("detail", "") }.toString())
    until("the action's card") { chat.turns.value.lastOrNull()?.exchanges?.size == 1 }
    // Away from the conversation the phone does nothing: Android would not show another app's screen then.
    repeat(10) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(20) }
    assertTrue(done.isEmpty())
    chat.onScreen(true)
    until("the server heard it") { approved.size == 1 }
    assertEquals("alarm", done.single().kind)
    val answer = approved.single().getValue("answer").jsonObject
    assertEquals("true", answer.getValue("done").jsonPrimitive.content)
    assertEquals("Reloj", answer.getValue("app").jsonPrimitive.content)
    until("the card says where it showed") { (chat.turns.value.last().exchanges.single().answer as? dev.medra.app.data.CardAnswer.Phone)?.result?.app == "Reloj" }
    event("done", "Hecho.")
    until("the answer") { chat.turns.value.last().complete }
    // Opened again, the log is read from its start: the action it holds is not done a second time.
    val again = java.util.concurrent.CopyOnWriteArrayList<PhoneAction>()
    val (_, reopened) = open("c1", phone = PhoneActor { again += it; PhoneResult(true) })
    reopened.onScreen(true)
    until("the conversation read again") { reopened.turns.value.lastOrNull()?.complete == true || reopened.turns.value.lastOrNull()?.text == "Hecho." }
    repeat(10) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(20) }
    assertTrue(again.isEmpty())
    assertEquals(1, approved.size)
  }
}
