package dev.medra.app.phone.screen

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import dev.medra.app.MainActivity
import dev.medra.app.R
import dev.medra.app.data.AskCard
import dev.medra.app.data.AssistantClient
import dev.medra.app.data.AssistantEvent
import dev.medra.app.questions.QuestionWatch
import dev.medra.app.reminders.Reminders
import dev.medra.app.settings.ScreenDriverSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * An agent using an app on this phone now: the conversation its run is in, the agent's name, the app in front once a read
 * said it ([pkg]), and the step it is on, in a few words.
 */
data class Driving(val conversation: String, val agent: String, val pkg: String?, val step: String)

/** Whether [action] is a step on the screen (a read, a tap...) rather than an intent or a capability. */
internal fun isScreenStep(kind: String): Boolean = ScreenKind.of(kind) != null

/**
 * Whether the app in front ([pkg]) is the app a run is using, to name it by: not Medra itself, where a run starts, nor a
 * system screen passing over the app, such as the shade the person pulls down to see the run.
 */
fun namesRun(pkg: String?, settings: ScreenDriverSettings = ScreenDriverSettings()): Boolean =
  !pkg.isNullOrBlank() && pkg != settings.ownPackage && !pkg.startsWith(settings.ownPackage + ".") && pkg !in settings.passingPackages

/** The package of the screen an answer to a screen step carries, or null. */
internal fun screenPackage(answer: JsonObject?): String? =
  ((answer?.get("screen") as? JsonObject)?.get("package") as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

/**
 * The drive after one more event of [conversation]'s run: a screen step starts it or moves it on, an answer with a screen
 * names the app in front, and the run's end, or its stop on the screen, ends it. Events of another conversation leave a
 * drive of its own alone.
 */
internal fun drivingAfter(current: Driving?, conversation: String, agent: String, event: AssistantEvent, settings: ScreenDriverSettings = ScreenDriverSettings()): Driving? {
  val mine = current?.takeIf { it.conversation == conversation }
  return when (event) {
    is AssistantEvent.Ask -> (event.card as? AskCard.Phone)?.action?.takeIf { isScreenStep(it.kind) }
      ?.let { Driving(conversation, agent, mine?.pkg, it.line.ifBlank { it.title }) } ?: current
    is AssistantEvent.Answered -> if (mine == null) current else screenPackage(event.answer)?.takeIf { namesRun(it, settings) }?.let { mine.copy(pkg = it) } ?: mine
    is AssistantEvent.Done, is AssistantEvent.Failed, AssistantEvent.Stopped, is AssistantEvent.ScreenStop -> if (mine != null) null else current
    else -> current
  }
}

/**
 * What the person sees while an agent uses an app on this phone (docs/plans/phone-control.md, batch 4): an ongoing
 * notification, "Medra está usando Contactos", with the step it is on and Parar. Parar stops the run at once: every screen
 * step after it is refused here ([halted], through [screenGate]) and the server is told to stop the run
 * (POST /conversations/{id}/stop), the same stop as the conversation's own.
 *
 * A plain notification, not a foreground service: an agent drives while Medra is behind the app it uses, and Android 12 on
 * does not let an app in the background start one.
 */
object ScreenRuns {
  const val CHANNEL = "screen_runs"
  private const val TAG = "screen_run"
  private const val ID = 1
  internal const val ACTION_STOP = "dev.medra.app.screen.STOP"

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  @Volatile var current: Driving? = null
    private set

  /** The conversation the person stopped, and until when its screen steps are refused even if its end never comes. */
  @Volatile private var halt: Pair<String, Long>? = null

  /** Whether the person pressed Parar and the run has not ended yet. */
  fun halted(now: Long = SystemClock.elapsedRealtime()): Boolean = halt?.let { now < it.second } ?: false

  /** One more live event of [conversation]'s run, as its conversation's screen reads it. */
  @Synchronized
  fun after(context: Context, conversation: String, agent: String, event: AssistantEvent) {
    val ended = event is AssistantEvent.Done || event is AssistantEvent.Failed || event == AssistantEvent.Stopped
    if (ended && halt?.first == conversation) halt = null
    // A step asked after Parar is not shown: the run is being stopped.
    if (halt?.first == conversation && halted()) return
    val before = current
    val next = drivingAfter(before, conversation, agent, event)
    if (next == before) return
    current = next
    if (next == null) cancel(context) else show(context, next)
  }

  /** The person pressed Parar: nothing more is done on the screen, the notification goes, and the server stops the run. */
  fun stop(context: Context, settings: ScreenDriverSettings = ScreenDriverSettings(), client: AssistantClient = AssistantClient()) {
    val drive = synchronized(this) {
      val d = current ?: return
      halt = d.conversation to SystemClock.elapsedRealtime() + settings.haltMillis
      current = null
      d
    }
    cancel(context)
    scope.launch { runCatching { client.stop(drive.conversation) } }
  }

  /** The app's name as the launcher shows it, or null when the phone does not know the package. */
  fun appName(context: Context, pkg: String?): String? {
    if (pkg.isNullOrBlank()) return null
    val pm = context.packageManager
    return runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }.getOrNull()?.takeIf { it.isNotBlank() }
  }

  private fun show(context: Context, drive: Driving) {
    val app = context.applicationContext
    if (!Reminders.canNotify(app)) return
    channel(app)
    val open = PendingIntent.getActivity(
      app,
      drive.conversation.hashCode(),
      Intent(app, MainActivity::class.java).putExtra(QuestionWatch.EXTRA_CONVERSATION, drive.conversation).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
    val stop = PendingIntent.getBroadcast(app, 0, Intent(app, ScreenRunStop::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    val name = appName(app, drive.pkg)
    val title = if (name != null) app.getString(R.string.screen_run_using, drive.agent, name) else app.getString(R.string.screen_run_using_phone, drive.agent)
    val note = NotificationCompat.Builder(app, CHANNEL)
      .setSmallIcon(R.drawable.ic_stat_medra)
      .setContentTitle(title)
      .setContentText(drive.step)
      .setContentIntent(open)
      .setOngoing(true)
      .setOnlyAlertOnce(true)
      .setSilent(true)
      .setCategory(NotificationCompat.CATEGORY_PROGRESS)
      .addAction(0, app.getString(R.string.screen_run_stop), stop)
      .build()
    runCatching { NotificationManagerCompat.from(app).notify(TAG, ID, note) }
  }

  private fun cancel(context: Context) {
    runCatching { NotificationManagerCompat.from(context.applicationContext).cancel(TAG, ID) }
  }

  private fun channel(context: Context) {
    if (Build.VERSION.SDK_INT < 26) return
    val manager = context.getSystemService(NotificationManager::class.java) ?: return
    manager.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.screen_run_channel), NotificationManager.IMPORTANCE_LOW))
  }
}

/** Parar, from the notification of an agent using an app. */
class ScreenRunStop : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    if (intent.action == ScreenRuns.ACTION_STOP) ScreenRuns.stop(context)
  }
}
