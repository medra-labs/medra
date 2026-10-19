package dev.medra.app.notifications

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sun.net.httpserver.HttpServer
import dev.medra.app.MainActivity
import dev.medra.app.data.AgentNotice
import dev.medra.app.data.AgentsClient
import dev.medra.app.data.ChatCard
import dev.medra.app.data.ChatCards
import dev.medra.app.data.Connection
import dev.medra.app.data.MemoryCredentials
import dev.medra.app.data.NetworkView
import dev.medra.app.data.NoticeOpens
import dev.medra.app.data.NotificationsClient
import dev.medra.app.data.Probe
import dev.medra.app.data.Server
import dev.medra.app.questions.Left
import dev.medra.app.questions.QuestionWatch
import dev.medra.app.questions.nextPassSeconds
import dev.medra.app.settings.ConnectionSettings
import dev.medra.app.settings.NoticeSettings
import dev.medra.app.settings.QuestionSettings
import dev.medra.app.ui.apps.AppActivity
import java.net.InetSocketAddress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf

/**
 * What agents send: every kind of tap goes to its place, each notification is shown once on this phone however often it is
 * fetched, nothing is taken without permission, the background passes keep coming for it, and the server's JSON is read.
 */
@RunWith(AndroidJUnit4::class)
class AgentNoticesTest {
  private val app: Application = ApplicationProvider.getApplicationContext()

  private fun notice(id: String, kind: String = "conversation", target: String? = "c1", importance: String = "normal") =
    AgentNotice(id, "Tu resumen", "Hoy no tienes nada pendiente.", "general", "Medra", "sparkles", importance, NoticeOpens(kind, target))

  // --- where a tap goes, over every kind ---------------------------------------------------------------------------

  private val taps = listOf(
    NoticeOpens("conversation", "w_general_ab12") to NoticeTap.Conversation("w_general_ab12"),
    NoticeOpens("conversation", "../x") to NoticeTap.Home,
    NoticeOpens("conversation", null) to NoticeTap.Home,
    NoticeOpens("app", "agua") to NoticeTap.App("agua"),
    NoticeOpens("app", "a/b") to NoticeTap.Home,
    NoticeOpens("app", null) to NoticeTap.Home,
    NoticeOpens("home", null) to NoticeTap.Home,
    NoticeOpens("home", "agua") to NoticeTap.Home,
    NoticeOpens("calendar", "x") to NoticeTap.Home,
  )

  @Test
  fun everyKindOfTapGoesToItsPlace() {
    for ((opens, tap) in taps) assertEquals("$opens", tap, tapOf(opens))
  }

  @Test
  fun eachTapIsTheIntentEveryOtherWayInUses() {
    val chat = AgentNotices.intentFor(app, NoticeTap.Conversation("c1"))
    assertEquals(MainActivity::class.java.name, chat.component?.className)
    assertEquals("c1", QuestionWatch.conversationOf(chat))
    val appIntent = AgentNotices.intentFor(app, NoticeTap.App("agua"))
    assertEquals(AppActivity::class.java.name, appIntent.component?.className)
    assertEquals("medra://app/agua", appIntent.dataString)
    val home = AgentNotices.intentFor(app, NoticeTap.Home)
    assertEquals(Intent.ACTION_VIEW, home.action)
    assertEquals("medra://today", home.dataString)
    assertNull(QuestionWatch.conversationOf(home))
  }

  // --- each once -----------------------------------------------------------------------------------------------------

  private class Fakes(var allowed: Boolean = true) : NoticePoster, ShownStore {
    val posted = ArrayList<String>()
    var kept = listOf<String>()
    val told = ArrayList<List<String>>()
    override fun allowed() = allowed
    override fun post(notice: AgentNotice): Boolean { posted += notice.id; return true }
    override fun shown() = kept
    override fun save(ids: List<String>) { kept = ids }
  }

  @Test
  fun eachNotificationIsShownOnceHoweverOftenItIsFetched() = runBlocking {
    val fakes = Fakes()
    var pending = listOf(notice("n1"), notice("n2"), notice("n2"))
    var serverHears = false
    val inbox = NoticeInbox({ pending }, { ids -> fakes.told += ids; serverHears }, fakes, fakes)
    assertEquals(2, inbox.check())
    assertEquals(listOf("n1", "n2"), fakes.posted)
    // The server did not hear: the same two come again, are not shown again, and the server is told again.
    assertEquals(0, inbox.check())
    assertEquals(listOf("n1", "n2"), fakes.posted)
    assertEquals(listOf(listOf("n1", "n2", "n2"), listOf("n1", "n2", "n2")), fakes.told)
    serverHears = true
    pending = listOf(notice("n3"))
    assertEquals(1, inbox.check())
    assertEquals(listOf("n1", "n2", "n3"), fakes.kept)
  }

  @Test
  fun withoutPermissionNothingIsFetchedOrTakenFromTheServer() = runBlocking {
    val fakes = Fakes(allowed = false)
    var asked = 0
    val inbox = NoticeInbox({ asked++; listOf(notice("n1")) }, { true }, fakes, fakes)
    assertEquals(0, inbox.check())
    assertEquals(0, asked)
    assertTrue(fakes.told.isEmpty())
    fakes.allowed = true
    assertEquals(1, inbox.check())
    // Off in the settings, nothing is fetched either.
    val off = NoticeInbox({ asked++; listOf(notice("n9")) }, { true }, fakes, fakes, NoticeSettings(show = false))
    assertEquals(0, off.check())
    assertEquals(1, asked)
  }

  @Test
  fun theShownIdsAreKeptToTheirLimitNewestLast() {
    assertEquals(listOf("b", "c", "d"), remembered(listOf("a", "b", "c"), listOf("d"), 3))
    assertEquals(listOf("a", "c", "b"), remembered(listOf("a", "b"), listOf("c", "b"), 5))
    assertEquals(listOf("x"), toShow(listOf(notice("x"), notice("x"), notice("y")), listOf("y")).map { it.id })
  }

  // --- on Android ----------------------------------------------------------------------------------------------------

  @Test
  fun aNotificationHasTheAgentsNameFirstAndItsChannelSaysNormalOrQuiet() {
    shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    val poster = AndroidNoticePoster(app)
    assertTrue(poster.allowed())
    assertTrue(poster.post(notice("n1")))
    assertTrue(poster.post(notice("n2", kind = "app", target = "agua", importance = "quiet")))
    val shown = shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications
    assertEquals(2, shown.size)
    val normal = shown.first { it.channelId == AgentNotices.CHANNEL }
    assertEquals("Medra · Tu resumen", normal.extras.getString(NotificationCompat.EXTRA_TITLE))
    assertEquals("Hoy no tienes nada pendiente.", normal.extras.getCharSequence(NotificationCompat.EXTRA_TEXT).toString())
    val quiet = shown.first { it.channelId == AgentNotices.CHANNEL_QUIET }
    assertEquals(AppActivity::class.java.name, shadowOf(quiet.contentIntent).savedIntent.component?.className)
    assertEquals("c1", QuestionWatch.conversationOf(shadowOf(normal.contentIntent).savedIntent))
    val channels = app.getSystemService(NotificationManager::class.java)
    assertEquals(NotificationManager.IMPORTANCE_LOW, channels.getNotificationChannel(AgentNotices.CHANNEL_QUIET).importance)
    assertEquals(NotificationManager.IMPORTANCE_DEFAULT, channels.getNotificationChannel(AgentNotices.CHANNEL).importance)
  }

  @Test
  fun withoutThePermissionThePosterSaysSo() {
    shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
    assertFalse(AndroidNoticePoster(app).allowed())
  }

  // --- the background passes keep coming for it ------------------------------------------------------------------------

  @Test
  fun theNextPassComesForWhicheverNeedsItSoonest() {
    val q = QuestionSettings()
    val table = listOf(
      Triple(Left.Nothing, 15, 900L),
      Triple(Left.Nothing, null, null),
      Triple(Left.Working, 15, q.nextPassSeconds.toLong()),
      Triple(Left.Waiting, 15, minOf(q.answeredCheckMinutes * 60L, 900L)),
      Triple(Left.Waiting, null, q.answeredCheckMinutes * 60L),
      Triple(Left.Nothing, 5, 900L),
      Triple(Left.Nothing, 60, 3600L),
    )
    for ((left, minutes, seconds) in table) assertEquals("$left $minutes", seconds, nextPassSeconds(left, q, minutes))
  }

  // --- what the server sends -----------------------------------------------------------------------------------------

  @Test
  fun theServersJsonIsRead() {
    val read = NotificationsClient.notices(
      """[{"id":"n1","at":"2026-10-19T12:00:00+02:00","agent":"general","title":"Pan","line":"Se acabó","opens":{"kind":"app","id":"agua"},"importance":"quiet","agent_name":"Medra","agent_icon":"sparkles","outcome":"sent","reason":"sent","routine":"r1","conversation":"w_x","run":"r"}]""",
    ).single()
    assertEquals(NoticeTap.App("agua"), tapOf(read.opens))
    assertEquals("Medra", read.agentName)
    assertEquals("quiet", read.importance)
    assertEquals("""{"ids":["n1","n2"]}""", NotificationsClient.deliveredBody(listOf("n1", "n2")))
    assertTrue(AgentsClient.agents("""[{"id":"general","name":"Medra","icon":"sparkles","role":"","muted":true}]""").single().muted)
    assertFalse(AgentsClient.agents("""[{"id":"general","name":"Medra","icon":"sparkles","role":""}]""").single().muted)
    val card = ChatCards.of(Json.parseToJsonElement("""{"type":"card","kind":"notification","title":"Pan","line":"x","sent":false,"reason":"muted"}""").jsonObject)
    assertEquals(ChatCard.Notice("Pan", "x", false, "muted"), card)
    val sent = ChatCards.of(Json.parseToJsonElement("""{"type":"card","kind":"notification","title":"Pan","line":"x","sent":true}""").jsonObject)
    assertEquals(ChatCard.Notice("Pan", "x", true, null), sent)
  }

  @Test
  fun thePhoneFetchesThroughItsConnectionAndSaysWhatItShowed() = runBlocking {
    val delivered = ArrayList<String>()
    val http = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    http.createContext("/notifications/pending") { ex ->
      val body = """[{"id":"n1","title":"Pan","agent_name":"Medra","opens":{"kind":"home"}}]""".toByteArray()
      ex.sendResponseHeaders(200, body.size.toLong()); ex.responseBody.use { it.write(body) }
    }
    http.createContext("/notifications/delivered") { ex ->
      synchronized(delivered) { delivered += ex.requestBody.readBytes().decodeToString() }
      ex.sendResponseHeaders(200, 2); ex.responseBody.use { it.write("{}".toByteArray()) }
    }
    http.start()
    val scope = CoroutineScope(SupervisorJob())
    try {
      val connection = Connection(ConnectionSettings(defaultAddress = null), MemoryCredentials(Server("http://127.0.0.1:${http.address.port}", "t")), { NetworkView(true, false) }, scope, probe = { _, _ -> Probe.Answered })
      val client = NotificationsClient(connection)
      val fakes = Fakes()
      val inbox = NoticeInbox({ client.pending() }, { client.delivered(it) }, fakes, fakes)
      assertEquals(1, inbox.check())
      assertEquals(listOf("""{"ids":["n1"]}"""), delivered)
    } finally {
      http.stop(0)
      scope.cancel()
    }
  }
}
