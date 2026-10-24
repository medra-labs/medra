package dev.medra.app.notifications

import android.app.Application
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.medra.app.MainActivity
import dev.medra.app.data.NotificationsClient
import java.time.OffsetDateTime
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf

/**
 * What the person did with a notification, for the server's gate (services/README.md, "The gate"): every kind over one
 * table, how each one is carried from the notification, and an outbox that never loses one while the server is away.
 */
@RunWith(AndroidJUnit4::class)
class NoticeOutcomesTest {
  private val context = ApplicationProvider.getApplicationContext<Application>()

  private class Memory : OutcomeStore {
    var items = emptyList<OutcomeItem>()
    override fun load() = items
    override fun save(items: List<OutcomeItem>) { this.items = items }
  }

  @Test
  fun everyKindIsTheServersWord() {
    val table = mapOf(NoticeOutcome.Opened to "opened", NoticeOutcome.Dismissed to "dismissed", NoticeOutcome.Muted to "muted")
    assertEquals(NoticeOutcome.entries.toSet(), table.keys)
    for ((kind, wire) in table) {
      assertEquals(wire, kind.wire)
      assertEquals(kind, NoticeOutcome.of(wire))
    }
    assertNull(NoticeOutcome.of("seen"))
  }

  @Test
  fun eachKindIsCarriedByItsOwnPartOfTheNotification() {
    // Opened: the tap's intent carries the id, and the screen it opens takes it off once.
    val tap = NoticeOutcomes.tagged(Intent(context, MainActivity::class.java), "n1")
    assertEquals("n1", tap.getStringExtra(NoticeOutcomes.EXTRA_ID))
    NoticeOutcomes.opened(context, tap)
    assertNull(tap.getStringExtra(NoticeOutcomes.EXTRA_ID))
    // Dismissed: the delete intent goes to Medra's own receiver with the id.
    val swipe = shadowOf(NoticeOutcomes.dismissIntent(context, "n2", 7)).savedIntent
    assertEquals(NoticeOutcomeReceiver::class.java.name, swipe.component?.className)
    assertEquals("n2", swipe.getStringExtra(NoticeOutcomes.EXTRA_ID))
    // Muted: "Silenciar esto" carries the id next to the source it turns off.
    val mute = shadowOf(Silence.action(context, "agent:general", AgentNotices.TAG, 7, AgentNotices.CHANNEL, "Medra", "n3").actionIntent).savedIntent
    assertEquals("n3", mute.getStringExtra(NoticeOutcomes.EXTRA_ID))
  }

  @Test
  fun anOutcomeWaitsUntilTheServerTakesIt() = runBlocking {
    val store = Memory()
    var reachable = false
    val sent = ArrayList<List<OutcomeItem>>()
    val box = OutcomeOutbox(send = { sent += it; reachable }, store = store, batch = 2, now = { OffsetDateTime.parse("2026-10-24T08:01:12+02:00") })
    box.record("n1", NoticeOutcome.Opened)
    box.record("n1", NoticeOutcome.Opened) // the same one twice is kept once
    box.record("n2", NoticeOutcome.Dismissed)
    box.record("n3", NoticeOutcome.Muted)
    assertEquals(listOf("n1", "n2", "n3"), store.items.map { it.id })
    assertEquals("2026-10-24T08:01:12+02:00", store.items.first().at)
    reachable = true
    assertEquals(3, box.flush())
    assertTrue(store.items.isEmpty())
    // At most [batch] at a time.
    assertEquals(listOf(2, 1), sent.takeLast(2).map { it.size })
    assertEquals(
      """{"outcomes":[{"id":"n1","what":"opened","at":"2026-10-24T08:01:12+02:00"},{"id":"n2","what":"dismissed"}]}""",
      NotificationsClient.outcomeBody(listOf(OutcomeItem("n1", "opened", "2026-10-24T08:01:12+02:00"), OutcomeItem("n2", "dismissed"))),
    )
  }
}
