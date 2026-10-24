package dev.medra.app.notifications

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import dev.medra.app.MainActivity
import dev.medra.app.R
import dev.medra.app.data.AgentNotice
import dev.medra.app.data.NoticeOpens
import dev.medra.app.data.NotificationsClient
import dev.medra.app.questions.QuestionWatch
import dev.medra.app.reminders.Reminders
import dev.medra.app.settings.NoticeSettings
import dev.medra.app.ui.apps.AppLaunch
import dev.medra.app.widgets.LINK_SCHEME
import dev.medra.app.widgets.validAppId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Where a notification's tap takes the person. Every kind the server names goes through [tapOf]. */
sealed interface NoticeTap {
  data class Conversation(val id: String) : NoticeTap
  data class App(val id: String) : NoticeTap
  data object Home : NoticeTap
}

private val CONVERSATION_ID = Regex("^[A-Za-z0-9_-]{1,64}$")

/** The place a tap opens. A kind this phone does not know, or an id that is not one, opens the home. */
fun tapOf(opens: NoticeOpens): NoticeTap {
  val id = opens.id.orEmpty()
  return when (opens.kind) {
    "conversation" -> if (CONVERSATION_ID.matches(id)) NoticeTap.Conversation(id) else NoticeTap.Home
    "app" -> if (validAppId(id)) NoticeTap.App(id) else NoticeTap.Home
    else -> NoticeTap.Home
  }
}

/** The ones of [pending] this phone has not shown yet, each once. */
internal fun toShow(pending: List<AgentNotice>, shown: Collection<String>): List<AgentNotice> = pending.distinctBy { it.id }.filter { it.id !in shown }

/** The ids this phone remembers as shown, newest last, kept to [keep]. */
internal fun remembered(before: List<String>, added: List<String>, keep: Int): List<String> = (before.filterNot { it in added } + added).takeLast(keep.coerceAtLeast(1))

/** Shows notifications. A test puts a stand-in in its place. */
interface NoticePoster {
  /** Whether the person lets Medra post notifications. */
  fun allowed(): Boolean

  /** Posts [notice]. True when it was posted. */
  fun post(notice: AgentNotice): Boolean
}

/** Remembers which notifications this phone already showed. */
interface ShownStore {
  fun shown(): List<String>
  fun save(ids: List<String>)
}

/**
 * What agents send, shown on this phone once each (docs/ANDROID.md, "Notifications from agents"). [check] asks the server
 * for what this phone has not shown, posts it, remembers it and tells the server, which then gives it to no other pass of
 * this phone. Without permission to post nothing is fetched as shown: it waits on the server for when the person allows it.
 */
class NoticeInbox(
  private val fetch: suspend () -> List<AgentNotice>?,
  private val markDelivered: suspend (List<String>) -> Boolean,
  private val poster: NoticePoster,
  private val store: ShownStore,
  val settings: NoticeSettings = NoticeSettings(),
) {
  private val lock = Mutex()

  /** One look at the server. Returns how many notifications it posted. */
  suspend fun check(): Int = lock.withLock {
    if (!settings.show || !poster.allowed()) return@withLock 0
    val pending = fetch() ?: return@withLock 0
    val before = store.shown()
    val posted = toShow(pending, before).filter { poster.post(it) }.map { it.id }
    if (posted.isNotEmpty()) store.save(remembered(before, posted, settings.rememberShown))
    // What was shown before and the server did not hear about is told again now.
    val shownNow = before.toSet() + posted
    markDelivered(pending.map { it.id }.filter { it in shownNow })
    posted.size
  }
}

/** The phone's one inbox, made when Medra starts; and the loop that asks every minute while Medra is in front. */
object AgentNotices {
  const val CHANNEL = "agents"
  const val CHANNEL_QUIET = "agents_quiet"
  const val TAG = "agent"

  @Volatile var current: NoticeInbox? = null
    private set

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private var front: Job? = null

  @Synchronized
  fun start(context: Context, settings: NoticeSettings = NoticeSettings()): NoticeInbox =
    current ?: run {
      val app = context.applicationContext
      val client = runCatching { NotificationsClient() }.getOrNull()
      NoticeInbox(
        // What the person did with earlier notifications goes with each fetch (NoticeOutcomes).
        fetch = { NoticeOutcomes.flush(app); client?.pending() },
        markDelivered = { client?.delivered(it) ?: false },
        poster = AndroidNoticePoster(app),
        store = PrefsShownStore(app),
        settings = settings,
      ).also { current = it }
    }

  /** Asks now, off the caller's thread: a push arrived, or Medra came to the front. */
  fun checkSoon(context: Context) {
    val inbox = start(context)
    scope.launch { runCatching { inbox.check() } }
  }

  /** While Medra is in front ([on]) the server is asked every `foregroundSeconds`. */
  @Synchronized
  fun inFront(context: Context, on: Boolean) {
    front?.cancel()
    front = null
    if (!on) return
    val inbox = start(context)
    front = scope.launch {
      while (isActive) {
        runCatching { inbox.check() }
        delay(inbox.settings.foregroundSeconds.coerceAtLeast(15) * 1000L)
      }
    }
  }

  /** The intent a tap sends: the conversation through the chat, an app in its own task, or the home. */
  fun intentFor(context: Context, tap: NoticeTap): Intent =
    when (tap) {
      is NoticeTap.Conversation -> Intent(context, MainActivity::class.java).putExtra(QuestionWatch.EXTRA_CONVERSATION, tap.id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
      is NoticeTap.App -> AppLaunch.intent(context, tap.id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      NoticeTap.Home -> Intent(Intent.ACTION_VIEW, Uri.parse("$LINK_SCHEME://today"), context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }
}

/** Posts on Android: the agent's name before the title, Medra's icon, and a channel for normal and one for quiet. */
class AndroidNoticePoster(private val app: Context) : NoticePoster {
  override fun allowed(): Boolean = Reminders.canNotify(app)

  override fun post(notice: AgentNotice): Boolean {
    channels()
    val quiet = notice.importance == "quiet"
    val code = notice.id.hashCode()
    // The tap carries the notification's id, so the screen it opens tells the server it was opened (NoticeOutcomes).
    val open = PendingIntent.getActivity(app, code, NoticeOutcomes.tagged(AgentNotices.intentFor(app, tapOf(notice.opens)), notice.id), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    val title = if (notice.agentName.isBlank()) notice.title else app.getString(R.string.notice_title, notice.agentName, notice.title)
    val channel = if (quiet) AgentNotices.CHANNEL_QUIET else AgentNotices.CHANNEL
    val built = NotificationCompat.Builder(app, channel)
      .setSmallIcon(R.drawable.ic_stat_medra)
      .setContentTitle(title)
      .setContentText(notice.line)
      .setStyle(NotificationCompat.BigTextStyle().bigText(notice.line))
      .setContentIntent(open)
      // Swiped away, it says so too.
      .setDeleteIntent(NoticeOutcomes.dismissIntent(app, notice.id, code))
      .setAutoCancel(true)
      .setPriority(if (quiet) NotificationCompat.PRIORITY_LOW else NotificationCompat.PRIORITY_DEFAULT)
      .setSilent(quiet)
      // Every notification carries a way to turn off what sent it (docs/DECISIONS.md, "One place for everything that notifies the person").
      .apply { notice.source?.let { addAction(Silence.action(app, it, AgentNotices.TAG, code, channel, notice.agentName, notice.id)) } }
      .build()
    return runCatching { NotificationManagerCompat.from(app).notify(AgentNotices.TAG, code, built) }.isSuccess
  }

  private fun channels() {
    if (Build.VERSION.SDK_INT < 26) return
    val manager = app.getSystemService(NotificationManager::class.java) ?: return
    manager.createNotificationChannel(NotificationChannel(AgentNotices.CHANNEL, app.getString(R.string.notices_channel), NotificationManager.IMPORTANCE_DEFAULT))
    manager.createNotificationChannel(NotificationChannel(AgentNotices.CHANNEL_QUIET, app.getString(R.string.notices_channel_quiet), NotificationManager.IMPORTANCE_LOW))
  }
}

/** The ids shown, in shared preferences, one line each. */
class PrefsShownStore(context: Context) : ShownStore {
  private val prefs = context.getSharedPreferences("medra_notices", Context.MODE_PRIVATE)

  override fun shown(): List<String> = prefs.getString("shown", "").orEmpty().lines().filter { it.isNotBlank() }

  override fun save(ids: List<String>) { prefs.edit().putString("shown", ids.joinToString("\n")).apply() }
}
