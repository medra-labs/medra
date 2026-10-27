package dev.medra.app.questions

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sun.net.httpserver.HttpServer
import dev.medra.app.data.AssistantClient
import dev.medra.app.data.AssistantEvent
import dev.medra.app.data.Connection
import dev.medra.app.data.MemoryCredentials
import dev.medra.app.data.NetworkView
import dev.medra.app.data.Probe
import dev.medra.app.data.Server
import dev.medra.app.settings.ConnectionSettings
import java.net.InetSocketAddress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf

/**
 * A run that waits for the person while they are elsewhere: the notification says which agent asks for what, goes while
 * they look at the conversation, and goes for good once the question is answered anywhere or the run ends. The run's log
 * is a stand-in of the server's (GET /conversations/{id}/events).
 */
@RunWith(AndroidJUnit4::class)
class QuestionWatchTest {
  private val log = ArrayList<String>()
  @Volatile private var running = true
  @Volatile private var closed = false
  private lateinit var http: HttpServer
  private val scope = CoroutineScope(SupervisorJob())
  private lateinit var watcher: QuestionWatcher
  private val app: Application = ApplicationProvider.getApplicationContext()
  private val scheduled = ArrayList<Pair<Long, Boolean>>()
  private val approved = ArrayList<String>()
  /** Requests for any conversation but c1, such as `/conversations//events` from an empty id. */
  private val strays = java.util.concurrent.atomic.AtomicInteger()

  private fun event(type: String, text: String = ""): Unit = synchronized(log) {
    log += buildJsonObject { put("seq", log.size + 1); put("type", type); put("text", text); put("run", "r1") }.toString()
    if (type in setOf("done", "error", "stopped")) running = false
  }

  private fun ask(id: String) = event("ask", buildJsonObject { put("id", id); put("title", "Make an app"); put("detail", "template: Tracker\nwhat: Agua") }.toString())

  @Before
  fun serve() {
    http = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    http.executor = java.util.concurrent.Executors.newCachedThreadPool()
    http.createContext("/conversations/c1/events") { exchange ->
      var seen = exchange.requestURI.query.substringAfter("after=").substringBefore('&').toLong()
      val keep = !exchange.requestURI.query.contains("follow=false")
      exchange.responseHeaders.add("content-type", "text/event-stream")
      exchange.responseHeaders.add("connection", "close")
      exchange.sendResponseHeaders(200, 0)
      runCatching {
        exchange.responseBody.use { out ->
          while (true) {
            val fresh = synchronized(log) { log.drop(seen.toInt()) }
            for (line in fresh) { out.write("data: $line\n\n".toByteArray()); seen++ }
            out.flush()
            if (closed || !keep || !running && synchronized(log) { log.size.toLong() == seen }) break
            Thread.sleep(20)
          }
        }
      }
    }
    http.createContext("/conversations/") { exchange ->
      strays.incrementAndGet()
      exchange.sendResponseHeaders(404, -1)
      exchange.close()
    }
    http.createContext("/approve") { exchange ->
      synchronized(approved) { approved += exchange.requestBody.readBytes().decodeToString() }
      exchange.sendResponseHeaders(200, 2)
      exchange.responseBody.use { it.write("{}".toByteArray()) }
    }
    http.start()
    val connection = Connection(ConnectionSettings(defaultAddress = null), MemoryCredentials(Server("http://127.0.0.1:${http.address.port}", "t")), { NetworkView(true, false) }, scope, probe = { _, _ -> Probe.Answered })
    shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    watcher = QuestionWatcher(app, AssistantClient(connection), schedule = { delay, after -> synchronized(scheduled) { scheduled += delay to after } })
    watcher.start()
  }

  @After
  fun close() {
    closed = true
    http.stop(0)
    scope.cancel()
  }

  private val notifications get() = shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications

  private fun until(what: String, ok: () -> Boolean) {
    repeat(1500) {
      shadowOf(Looper.getMainLooper()).idle()
      if (ok()) return
      Thread.sleep(20)
    }
    throw AssertionError("timed out waiting for $what; log $log; notifications ${notifications.size}")
  }

  @Test
  fun aQuestionWhileAwayIsANotificationUntilItIsAnswered() {
    event("message", "hazme una app para el agua")
    event("status", "Making an app")
    ask("q1")
    watcher.watch("c1", "Medra", 0)
    // A background pass takes over, in place of any that waited.
    assertEquals(listOf(0L to false), synchronized(scheduled) { scheduled.toList() })
    until("the notification") { notifications.size == 1 }
    val note = notifications.single()
    assertEquals("Medra is asking you", note.extras.getString(NotificationCompat.EXTRA_TITLE))
    assertEquals("Make an app", note.extras.getString(NotificationCompat.EXTRA_TEXT))
    assertEquals("Make an app\nTracker · Agua", note.extras.getCharSequence(NotificationCompat.EXTRA_BIG_TEXT).toString())
    // Looking at the conversation takes it away; leaving it brings it back.
    watcher.showing("c1", true)
    until("no notification while it is on screen") { notifications.isEmpty() }
    watcher.showing("c1", false)
    until("the notification again") { notifications.size == 1 }
    // Answered anywhere (here, on another phone), it goes.
    event("answered", buildJsonObject { put("id", "q1"); put("allow", true) }.toString())
    until("no notification once answered") { notifications.isEmpty() }
    // The run goes on and ends: it is no longer watched.
    event("status", "Making an app")
    event("done", "Hecha.")
    until("the run forgotten") { watcher.kept().isEmpty() }
    assertTrue(notifications.isEmpty())
  }

  @Test
  fun anEmptyConversationIdIsNeverFollowedOrAsked() {
    // The home's away list gives "" for a routine's run that has no conversation; the phone polled
    // GET /conversations//events with it every few seconds. It is not kept, and one kept by an older version is let go.
    watcher.watch("", "Medra", 0)
    app.getSharedPreferences(QuestionWatch.PREFS, android.content.Context.MODE_PRIVATE).edit().putString("", "{\"conversation\":\"\",\"agent\":\"Medra\",\"after\":0}").commit()
    watcher.resume()
    Thread.sleep(400)
    assertTrue(watcher.kept().isEmpty())
    assertEquals(0, strays.get())
    assertNull(AssistantClient.conversationPath(""))
    assertNull(AssistantClient.conversationPath("  ", "/events"))
    assertEquals("/conversations/c1/events?after=3", AssistantClient.conversationPath("c1", "/events?after=3"))
  }

  @Test
  fun aPermissionIsAnsweredFromItsNotificationWithoutOpeningTheConversation() {
    event("message", "apunta el agua")
    ask("q3")
    watcher.watch("c1", "Medra", 0)
    until("the notification") { notifications.size == 1 }
    val note = notifications.single()
    assertEquals(listOf("Allow", "Not now"), note.actions.map { it.title.toString() })
    // The answer goes to the server straight from the action, and the notification goes.
    val answered = runBlocking { watcher.answer("c1", "q3", allow = true) }
    assertTrue(answered)
    assertEquals(listOf("""{"id":"q3","allow":true}"""), synchronized(approved) { approved.toList() })
    until("no notification once answered from it") { notifications.isEmpty() }
  }

  @Test
  fun aCardHasNoAnswersOnItsNotification() {
    event("message", "hazme una app")
    event("ask", buildJsonObject { put("id", "q4"); put("title", "El plan"); put("detail", ""); put("kind", "plan"); put("name", "Agua"); put("plan", "Una pestaña.") }.toString())
    watcher.watch("c1", "Medra", 0)
    until("the notification") { notifications.size == 1 }
    assertTrue(notifications.single().actions.isNullOrEmpty())
  }

  @Test
  fun aBackgroundPassSaysWhatIsLeft() = runBlocking {
    event("message", "hola")
    watcher.watch("c1", "Medra", 0)
    // A run that works and asks nothing: the next pass comes soon.
    assertEquals(Left.Working, watcher.pass(300))
    ask("q2")
    // A question waits and is shown: the next pass only looks whether it was answered.
    assertEquals(Left.Waiting, watcher.pass(2_000))
    assertEquals("q2", watcher.waitingNow()["c1"]?.id)
    event("answered", buildJsonObject { put("id", "q2"); put("allow", false) }.toString())
    event("done", "Vale.")
    assertEquals(Left.Nothing, watcher.pass(2_000))
    assertNull(watcher.waitingNow()["c1"])
  }

  @Test
  fun theQuestionAWaitingRunShowsIsFoldedFromItsLog() {
    val ask = AssistantEvent.Ask("q", "Make an app", "")
    assertEquals(ask, waitingAfter(null, ask))
    assertEquals(ask, waitingAfter(ask, AssistantEvent.Status("x")))
    assertEquals(ask, waitingAfter(ask, AssistantEvent.Answered("other", true)))
    assertNull(waitingAfter(ask, AssistantEvent.Answered("q", false)))
    assertNull(waitingAfter(ask, AssistantEvent.Stopped))
    // A step on the screen is the phone's to answer, never a question for the person; an intent still is one.
    val step = AssistantEvent.Ask("s", "Pulsar", "", card = dev.medra.app.data.AskCard.Phone(dev.medra.app.phone.PhoneAction("screen_tap", kotlinx.serialization.json.JsonObject(emptyMap()), "Pulsar")))
    assertNull(waitingAfter(null, step))
    assertEquals(ask, waitingAfter(ask, step))
    val intent = step.copy(card = dev.medra.app.data.AskCard.Phone(dev.medra.app.phone.PhoneAction("alarm", kotlinx.serialization.json.JsonObject(emptyMap()), "Alarma")))
    assertEquals(intent, waitingAfter(null, intent))
    val w = Waiting("c1", "Medra", "q", "t", "")
    assertEquals(listOf(w), notified(listOf(w), onScreen = null))
    assertEquals(listOf(w), notified(listOf(w), onScreen = "c2"))
    assertTrue(notified(listOf(w), onScreen = "c1").isEmpty())
    assertEquals("Tracker · Agua", detailLine("template: Tracker\nwhat: Agua"))
  }
}
