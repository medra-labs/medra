package dev.medra.app.notifications

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.medra.app.data.NotificationsClient
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * What the person did with a notification the phone showed, as the server's gate reads it (services/README.md, "The gate"):
 * tapped it, swiped it away, or tapped "Silenciar esto" on it.
 */
enum class NoticeOutcome(val wire: String) {
  Opened("opened"),
  Dismissed("dismissed"),
  Muted("muted");

  companion object {
    fun of(wire: String?): NoticeOutcome? = entries.firstOrNull { it.wire == wire }
  }
}

/** One outcome waiting to reach the server: the notification's id, what happened and when, with its offset. */
@Serializable
data class OutcomeItem(val id: String, val what: String, val at: String? = null)

/** Where outcomes the server has not heard yet are kept, so none is lost when it cannot be reached. */
interface OutcomeStore {
  fun load(): List<OutcomeItem>
  fun save(items: List<OutcomeItem>)
}

/**
 * The outcomes this phone owes the server. [record] keeps one (once per notification and kind) and tries to send; [flush]
 * sends what waits, at most [batch] at a time, and keeps it when the server cannot be reached, to go with the next fetch.
 * The server answers with the ids it recorded and leaves out unknown ones; either way they are done, since sending one
 * again changes nothing.
 */
class OutcomeOutbox(
  private val send: suspend (List<OutcomeItem>) -> Boolean,
  private val store: OutcomeStore,
  private val keep: Int = 500,
  private val batch: Int = 200,
  private val now: () -> OffsetDateTime = { OffsetDateTime.now() },
) {
  private val lock = Mutex()

  suspend fun record(id: String, outcome: NoticeOutcome) {
    if (id.isBlank()) return
    lock.withLock {
      val item = OutcomeItem(id, outcome.wire, now().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME))
      val waiting = store.load().filterNot { it.id == id && it.what == outcome.wire } + item
      store.save(waiting.takeLast(keep.coerceAtLeast(1)))
    }
    flush()
  }

  suspend fun flush(): Int = lock.withLock {
    var sent = 0
    while (true) {
      val waiting = store.load()
      if (waiting.isEmpty()) break
      val chunk = waiting.take(batch.coerceAtLeast(1))
      if (!send(chunk)) break
      store.save(waiting.drop(chunk.size))
      sent += chunk.size
    }
    sent
  }
}

/** The phone's one outbox, and the ways a notification carries its id to say what happened to it. */
object NoticeOutcomes {
  /** The notification's id on an intent its tap or swipe sends. */
  const val EXTRA_ID = "dev.medra.app.notice_id"
  private const val EXTRA_WHAT = "dev.medra.app.notice_what"
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val json = Json { ignoreUnknownKeys = true }

  @Volatile private var outbox: OutcomeOutbox? = null

  @Synchronized
  fun outbox(context: Context): OutcomeOutbox =
    outbox ?: run {
      val prefs = context.applicationContext.getSharedPreferences("medra_notice_outcomes", Context.MODE_PRIVATE)
      val client = runCatching { NotificationsClient() }.getOrNull()
      val store = object : OutcomeStore {
        override fun load(): List<OutcomeItem> = runCatching { json.decodeFromString(ListSerializer(OutcomeItem.serializer()), prefs.getString("waiting", "[]") ?: "[]") }.getOrDefault(emptyList())
        override fun save(items: List<OutcomeItem>) { prefs.edit().putString("waiting", json.encodeToString(ListSerializer(OutcomeItem.serializer()), items)).apply() }
      }
      OutcomeOutbox(send = { client?.outcomes(it) ?: false }, store = store).also { outbox = it }
    }

  /** Records [outcome] for the notification [id], off the caller's thread. */
  fun record(context: Context, id: String?, outcome: NoticeOutcome) {
    if (id.isNullOrBlank()) return
    val box = outbox(context)
    scope.launch { runCatching { box.record(id, outcome) } }
  }

  /** Sends what waits; the inbox calls it with each fetch. */
  suspend fun flush(context: Context): Int = runCatching { outbox(context).flush() }.getOrDefault(0)

  /** [intent], the notification's tap, with its id, so the screen it opens says it was opened. */
  fun tagged(intent: Intent, id: String): Intent = intent.putExtra(EXTRA_ID, id)

  /** A screen opened from a notification's tap ([tagged]) says so, once: the id is taken off the intent. */
  fun opened(context: Context, intent: Intent?) {
    val id = intent?.getStringExtra(EXTRA_ID) ?: return
    intent.removeExtra(EXTRA_ID)
    record(context, id, NoticeOutcome.Opened)
  }

  /** The intent a notification sends when it is swiped away: only Medra's own receiver hears it. */
  fun dismissIntent(context: Context, id: String, code: Int): PendingIntent {
    val intent = Intent(context, NoticeOutcomeReceiver::class.java)
      .setAction("dev.medra.app.NOTICE_DISMISSED.$id")
      .putExtra(EXTRA_ID, id)
      .putExtra(EXTRA_WHAT, NoticeOutcome.Dismissed.wire)
    return PendingIntent.getBroadcast(context, code, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
  }

  internal fun received(context: Context, intent: Intent) {
    record(context, intent.getStringExtra(EXTRA_ID), NoticeOutcome.of(intent.getStringExtra(EXTRA_WHAT)) ?: return)
  }
}

/** A notification Medra posted was swiped away. */
class NoticeOutcomeReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) = NoticeOutcomes.received(context, intent)
}
