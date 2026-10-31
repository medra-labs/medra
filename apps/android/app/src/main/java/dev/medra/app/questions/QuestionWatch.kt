package dev.medra.app.questions

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.medra.app.MainActivity
import dev.medra.app.R
import dev.medra.app.data.AssistantClient
import dev.medra.app.data.AssistantEvent
import dev.medra.app.notifications.AgentNotices
import dev.medra.app.reminders.Reminders
import dev.medra.app.settings.QuestionSettings
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * A question a run waits on: the conversation, the agent that asks, and what it asks to do. A [permission] (a yes or no, not
 * a card with answers of its own) can be answered from the notification itself, so it never depends on the conversation
 * opening.
 */
data class Waiting(val conversation: String, val agent: String, val id: String, val title: String, val detail: String, val permission: Boolean = false)

/** A conversation whose run the phone watches: its agent's name, and the log's number just before the run's message. */
@Serializable
data class Watched(val conversation: String, val agent: String, val after: Long)

/**
 * The question a run waits on after one more event of its log: a new one, none once it is answered or the run ended. A
 * step on the screen is not a question: the phone answers it itself while Medra is behind the app it uses, and the run
 * shows its own notification (phone/screen/ScreenRun.kt).
 */
internal fun waitingAfter(current: AssistantEvent.Ask?, event: AssistantEvent): AssistantEvent.Ask? = when (event) {
  is AssistantEvent.Ask -> if ((event.card as? dev.medra.app.data.AskCard.Phone)?.action?.kind?.let { dev.medra.app.phone.screen.isScreenStep(it) } == true) current else event
  is AssistantEvent.Answered -> current?.takeUnless { it.id == event.id }
  is AssistantEvent.Done, is AssistantEvent.Failed, AssistantEvent.Stopped, is AssistantEvent.Message -> null
  else -> current
}

/** Whether the event closes the run. */
internal fun endsRun(event: AssistantEvent): Boolean = event is AssistantEvent.Done || event is AssistantEvent.Failed || event == AssistantEvent.Stopped

/**
 * The questions that become notifications: one waits, and the person is not looking at that conversation (another screen
 * of Medra, or Medra in the background, which leaves [onScreen] empty).
 */
internal fun notified(waiting: Collection<Waiting>, onScreen: String?): List<Waiting> = waiting.filter { it.conversation != onScreen }.sortedBy { it.conversation }

/** A question's detail as one line: the values of its `key: value` lines, as the question card shows them. */
internal fun detailLine(detail: String): String =
  detail.lineSequence().map { it.replace(Regex("^[A-Za-z_][\\w.-]*: "), "") }.filter { it.isNotBlank() }.joinToString(" · ")

/** What a background pass left behind: nothing to watch, a run still working, or only questions already shown. */
enum class Left { Nothing, Working, Waiting }

/** What a conversation's screen tells the watch. The view model takes it, so a test can leave the phone's watch out. */
interface QuestionHooks {
  /** A run of [conversation] works, started after the log's event [after]: its questions are watched until it ends. */
  fun watch(conversation: String, agent: String, after: Long) {}

  /** The person is looking at [conversation] now ([showing]), or no longer is. */
  fun showing(conversation: String, showing: Boolean) {}
}

/**
 * Tells the person that a run waits for their answer while they are not on its conversation: a notification that says
 * which agent asks for what, opens the conversation at the question, and goes away once the question is answered anywhere
 * or the run ends (docs/ANDROID.md, "Questions while away").
 *
 * There is no push from the server. While Medra runs, the run's log is followed over the connection it already has, as the
 * conversation's screen does. In the background a WorkManager pass follows it for a while and hands over to the next; once
 * every run left only waits on a question already shown, a pass comes only now and then to see whether it was answered.
 */
class QuestionWatcher(
  context: Context,
  private val client: AssistantClient,
  val settings: QuestionSettings = QuestionSettings(),
  private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
  /** Puts the next background pass in WorkManager's hands, after so many seconds; [after] the one running now. */
  private val schedule: (delaySeconds: Long, after: Boolean) -> Unit = { delay, after -> QuestionWatch.schedule(context, delay, after, settings) },
) : QuestionHooks {
  private val app = context.applicationContext
  private val json = Json { ignoreUnknownKeys = true }
  private val following = HashMap<String, Job>()
  private val waiting = MutableStateFlow<Map<String, Waiting>>(emptyMap())
  private val onScreen = MutableStateFlow<String?>(null)
  private val posted = HashSet<Int>()

  /** The notifications follow what waits and what is on screen, and the runs kept from before are followed again. */
  fun start() {
    scope.launch {
      combine(waiting, onScreen) { all, screen -> notified(all.values, screen) }.distinctUntilChanged().collect { show(it) }
    }
    kept().forEach { follow(it) }
  }

  override fun watch(conversation: String, agent: String, after: Long) {
    // An empty id names no run to follow (a routine's entry that has no conversation): it is never kept.
    if (conversation.isBlank()) return
    val now = Watched(conversation, agent, after)
    if (kept().any { it == now }) return follow(now)
    prefs().edit().putString(conversation, json.encodeToString(Watched.serializer(), now)).apply()
    follow(now)
    // A fresh pass takes over from any that waits, so a run started now is followed if Medra goes to the background.
    schedule(0, false)
  }

  override fun showing(conversation: String, showing: Boolean) {
    onScreen.update { now -> if (showing) conversation else if (now == conversation) null else now }
  }

  /**
   * The person answered [id] from its notification. True when the server took it: the notification goes now, without
   * waiting for the log to say so (Medra may be frozen in the background and not following it).
   */
  suspend fun answer(conversation: String, id: String, allow: Boolean): Boolean {
    if (!client.answer(id, if (allow) dev.medra.app.data.AskReply.Once else dev.medra.app.data.AskReply.No)) return false
    waiting.update { all -> if (all[conversation]?.id == id) all - conversation else all }
    return true
  }

  /** The questions waiting now, by conversation. */
  fun waitingNow(): Map<String, Waiting> = waiting.value

  /** The runs watched now. */
  fun kept(): List<Watched> =
    prefs().all.values.mapNotNull { v -> (v as? String)?.let { runCatching { json.decodeFromString(Watched.serializer(), it) }.getOrNull() } }.filter { it.conversation.isNotBlank() }

  private fun prefs() = app.getSharedPreferences(QuestionWatch.PREFS, Context.MODE_PRIVATE)

  private fun forget(conversation: String) {
    prefs().edit().remove(conversation).apply()
    waiting.update { it - conversation }
  }

  /** Follows [watched]'s run while Medra runs, unless it is followed already. */
  @Synchronized
  private fun follow(watched: Watched) {
    if (following[watched.conversation]?.isActive == true) return
    following[watched.conversation] = scope.launch {
      // A read that breaks (the connection went, or Android froze Medra in the background) reads again from the start
      // of the run, after a growing wait, until the run ends or is no longer watched.
      var tries = 0
      while (kept().any { it.conversation == watched.conversation }) {
        if (read(watched, keep = true, stopAtQuestion = false).ended) break
        delay(minOf(1_000L shl minOf(tries++, 5), 30_000L))
      }
    }
  }

  /** Medra came to the front: every watched run is followed again, and what changed while it was away shows. */
  @Synchronized
  fun resume() {
    // A read that hung while Medra was frozen is let go, and read again.
    following.values.forEach { it.cancel() }
    following.clear()
    kept().forEach { follow(it) }
  }

  /**
   * Reads the run's log after its start. [keep] follows it while the run goes on; [stopAtQuestion] stops once a question
   * waits (it is shown, and there is nothing more to follow until it is answered). True when the run has ended.
   */
  private suspend fun read(watched: Watched, keep: Boolean, stopAtQuestion: Boolean, from: Long = watched.after): Read {
    var ask: AssistantEvent.Ask? = null
    var ended = false
    var seen = from
    val ok = runCatching {
      client.follow(watched.conversation, from, keep).transformWhile { logged ->
        ask = waitingAfter(ask, logged.event)
        ended = ended || endsRun(logged.event)
        seen = logged.seq
        emit(Unit)
        !(stopAtQuestion && ask != null)
      }.collect { publish(watched, ask) }
    }.isSuccess
    // A log that could not be read changes nothing: what was shown stays until it is read.
    if (!ok) return Read(false, seen)
    publish(watched, ask)
    if (ended) forget(watched.conversation)
    return Read(ended, seen)
  }

  /** What one read found: whether the run ended, and the last number of the log it saw. */
  private class Read(val ended: Boolean, val seen: Long)

  private fun publish(watched: Watched, ask: AssistantEvent.Ask?) {
    waiting.update { all ->
      if (ask == null) all - watched.conversation
      else all + (watched.conversation to Waiting(watched.conversation, watched.agent, ask.id, ask.title, ask.detail, permission = ask.card == null))
    }
  }

  /** One background pass over every watched run, for at most [millis] each. */
  suspend fun pass(millis: Long): Left {
    for (run in kept()) {
      // First the log as it is now: the run may have ended, or wait on a question (shown, or answered somewhere else).
      val now = read(run, keep = false, stopAtQuestion = false)
      if (now.ended || waiting.value.containsKey(run.conversation)) continue
      // Still working with nothing asked: followed from there until it asks, ends or the pass is over.
      withTimeoutOrNull(millis) { read(run, keep = true, stopAtQuestion = true, from = now.seen) }
    }
    val left = kept()
    return when {
      left.isEmpty() -> Left.Nothing
      left.any { it.conversation !in waiting.value } -> Left.Working
      else -> Left.Waiting
    }
  }

  /** The notifications now: one per question in [shown], and none for the rest. */
  private fun show(shown: List<Waiting>) {
    val manager = NotificationManagerCompat.from(app)
    val ids = shown.map { it.conversation.hashCode() }.toSet()
    posted.filterNot { it in ids }.forEach { runCatching { manager.cancel(QuestionWatch.TAG, it) } }
    posted.retainAll(ids)
    if (!settings.notify || !Reminders.canNotify(app)) return
    channel()
    for (question in shown) {
      val open = PendingIntent.getActivity(
        app,
        question.conversation.hashCode(),
        Intent(app, MainActivity::class.java).putExtra(QuestionWatch.EXTRA_CONVERSATION, question.conversation).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )
      val note = NotificationCompat.Builder(app, QuestionWatch.CHANNEL)
        .setSmallIcon(R.drawable.ic_stat_medra)
        .setContentTitle(app.getString(R.string.question_notification_title, question.agent))
        .setContentText(question.title)
        .setStyle(NotificationCompat.BigTextStyle().bigText(listOf(question.title, detailLine(question.detail)).filter { it.isNotBlank() }.joinToString("\n")))
        .setContentIntent(open)
        .setAutoCancel(true)
        .setOnlyAlertOnce(true)
        .setCategory(NotificationCompat.CATEGORY_MESSAGE)
        .apply { if (question.permission) QuestionAnswers.actions(app, question).forEach { addAction(it) } }
        .build()
      runCatching { manager.notify(QuestionWatch.TAG, question.conversation.hashCode(), note) }
      posted += question.conversation.hashCode()
    }
  }

  private fun channel() {
    if (Build.VERSION.SDK_INT < 26) return
    val manager = app.getSystemService(NotificationManager::class.java) ?: return
    manager.createNotificationChannel(NotificationChannel(QuestionWatch.CHANNEL, app.getString(R.string.questions_channel), NotificationManager.IMPORTANCE_DEFAULT))
  }
}

/** The phone's one watch, made when Medra starts. Until then (and in a test that makes none) it does nothing. */
object QuestionWatch : QuestionHooks {
  const val CHANNEL = "questions"
  const val EXTRA_CONVERSATION = "dev.medra.app.conversation"
  const val TAG = "question"
  internal const val PREFS = "medra_questions"
  private const val WORK = "medra-questions"

  @Volatile var current: QuestionWatcher? = null
    private set

  val settings: QuestionSettings get() = current?.settings ?: QuestionSettings()

  @Synchronized
  fun start(context: Context, assistant: AssistantClient = AssistantClient()): QuestionWatcher =
    current ?: QuestionWatcher(context.applicationContext, assistant).also { current = it; it.start() }

  override fun watch(conversation: String, agent: String, after: Long) { current?.watch(conversation, agent, after) }

  override fun showing(conversation: String, showing: Boolean) { current?.showing(conversation, showing) }

  /** Medra came to the front. */
  fun resume() { current?.resume() }

  /** Puts the next background pass in WorkManager's hands, [delaySeconds] from now: [after] the pass that runs now, or in place of any that waits. */
  fun schedule(context: Context, delaySeconds: Long, after: Boolean, settings: QuestionSettings) {
    val request = OneTimeWorkRequestBuilder<QuestionWorker>()
      .setInitialDelay(delaySeconds, TimeUnit.SECONDS)
      .setBackoffCriteria(BackoffPolicy.LINEAR, settings.nextPassSeconds.toLong().coerceAtLeast(10), TimeUnit.SECONDS)
      .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
      .build()
    runCatching { WorkManager.getInstance(context).enqueueUniqueWork(WORK, if (after) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.REPLACE, request) }
  }

  /** Makes sure a background pass is waiting, without touching one that is (Medra started: what agents send is fetched in the background). */
  fun keepPassing(context: Context, delaySeconds: Long, settings: QuestionSettings) {
    val request = OneTimeWorkRequestBuilder<QuestionWorker>()
      .setInitialDelay(delaySeconds, TimeUnit.SECONDS)
      .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
      .build()
    runCatching { WorkManager.getInstance(context).enqueueUniqueWork(WORK, ExistingWorkPolicy.KEEP, request) }
  }

  /** The conversation a notification's tap opens, or null for any other start. */
  fun conversationOf(intent: Intent?): String? = intent?.getStringExtra(EXTRA_CONVERSATION)?.takeIf { Regex("^[A-Za-z0-9_-]{1,64}$").matches(it) }
}

/**
 * How long until the next background pass, in seconds, after one that left [left]: soon while a run works, now and then
 * while a question waits, and every [noticeMinutes] for what agents send (null when that is off, so the passes stop).
 */
internal fun nextPassSeconds(left: Left, settings: QuestionSettings, noticeMinutes: Int?): Long? {
  val notices = noticeMinutes?.let { it.coerceAtLeast(15) * 60L }
  val questions = when (left) {
    Left.Nothing -> null
    Left.Working -> settings.nextPassSeconds.toLong()
    Left.Waiting -> settings.answeredCheckMinutes * 60L
  }
  return listOfNotNull(questions, notices).minOrNull()
}

/**
 * A background pass: fetches what agents sent (notifications/AgentNotices.kt), follows the watched runs for a while, then
 * hands over to the next pass. It is the one background path for both, so there is one chain of work and not two.
 */
class QuestionWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
  override suspend fun doWork(): Result {
    val notices = AgentNotices.start(applicationContext)
    runCatching { notices.check() }
    // Without a push, tonight's alarm is read with the background passes.
    runCatching { dev.medra.app.alarm.AlarmFallback.refresh(applicationContext) }
    runCatching { dev.medra.app.alarm.AlarmRings.refresh(applicationContext) }
    // Without a push, a routine's steps that wait for the phone are fetched with the background passes too.
    runCatching { dev.medra.app.routines.PhoneStepRunner.check(applicationContext) }
    val watch = QuestionWatch.start(applicationContext)
    val settings = watch.settings
    val left = watch.pass(settings.followMinutes * 60_000L)
    nextPassSeconds(left, settings, notices.settings.backgroundMinutes.takeIf { notices.settings.show })?.let {
      QuestionWatch.schedule(applicationContext, it, after = true, settings)
    }
    return Result.success()
  }
}

/**
 * "Permitir" and "Ahora no" on the notification of a permission: the answer goes to the server from there, so a
 * conversation that cannot be opened (or a phone that is locked) never keeps the person from answering.
 */
object QuestionAnswers {
  private const val EXTRA_ID = "question"
  private const val EXTRA_ALLOW = "allow"

  fun actions(context: Context, question: Waiting): List<NotificationCompat.Action> = listOf(true, false).map { allow ->
    val intent = Intent(context, QuestionAnswerReceiver::class.java)
      .setAction("dev.medra.app.ANSWER.${question.id}.$allow")
      .putExtra(QuestionWatch.EXTRA_CONVERSATION, question.conversation)
      .putExtra(EXTRA_ID, question.id)
      .putExtra(EXTRA_ALLOW, allow)
    val pending = PendingIntent.getBroadcast(context, (question.id + allow).hashCode(), intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    NotificationCompat.Action.Builder(0, context.getString(if (allow) R.string.allow else R.string.not_now), pending).build()
  }

  /** Sends the answer an action carries. When the server cannot be reached the notification stays, to be tapped again. */
  suspend fun handle(context: Context, intent: Intent): Boolean {
    val conversation = QuestionWatch.conversationOf(intent) ?: return false
    val id = intent.getStringExtra(EXTRA_ID)?.takeIf { it.isNotBlank() } ?: return false
    return QuestionWatch.start(context).answer(conversation, id, intent.getBooleanExtra(EXTRA_ALLOW, false))
  }
}

/** A tap on "Permitir" or "Ahora no" in a question's notification: only Medra's own notification reaches it. */
class QuestionAnswerReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    val pending = goAsync()
    CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
      try {
        runCatching { QuestionAnswers.handle(context.applicationContext, intent) }
      } finally {
        pending.finish()
      }
    }
  }
}
