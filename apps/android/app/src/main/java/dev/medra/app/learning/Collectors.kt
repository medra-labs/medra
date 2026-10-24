package dev.medra.app.learning

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.medra.app.data.LearningClient
import dev.medra.app.data.SignalsState
import dev.medra.app.settings.LearningSettings
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.JsonElement

/**
 * The collectors of the signals the person allowed (docs/DECISIONS.md, "Learning through permissions, on the phone"). One
 * periodic WorkManager batch gathers every kind that [mayCollect] lets run and sends it in one request; the screen's
 * receiver and the notification listener only note what they hear between batches. [sync] is called whenever the server's
 * switches or Android's permissions may have changed: it starts or stops the batch and the receiver, and drops everything a
 * kind that may not run left behind.
 */
object Collectors {
  private const val PERIODIC = "medra-signals"
  private const val ONCE = "medra-signals-now"
  val settings = LearningSettings()

  /** The kinds that may run now, from what the server last said and what Android grants. */
  fun running(context: Context, keep: SignalKeep = SignalKeep(context)): Set<SignalKind> = collecting(keep.server, Permissions.granted(context), keep.features)

  /**
   * Takes the server's state ([state], as `GET /signals` gave it) and brings the collectors in line with it. A kind that
   * starts running sends its first batch at once when [soon], so what the person just allowed reaches the server now.
   */
  fun heard(context: Context, state: SignalsState, soon: Boolean = true) {
    SignalKeep(context).server = ServerSignals(state.enabled, state.kinds.filter { it.on }.map { it.kind }.toSet())
    sync(context, soon)
  }

  /**
   * Starts or stops each collector by [mayCollect]; a kind that may not run is cleared, so nothing of it waits to be sent.
   * A kind that was not running at the last sync and is now (a switch on the server, or a permission given in Android's
   * settings) sends its first batch at once when [soon].
   */
  fun sync(context: Context, soon: Boolean = true) {
    val app = context.applicationContext
    val keep = SignalKeep(app)
    val running = running(app, keep)
    val fresh = running - keep.lastRunning
    keep.lastRunning = running
    val now = soon && fresh.isNotEmpty()
    SignalKind.entries.filterNot { it in running }.forEach { keep.clear(it) }
    // A kind that runs is collecting from now: its coverage starts here.
    val clock = System.currentTimeMillis()
    running.filter { keep.coveredFrom(it) == null }.forEach { keep.moveCovered(it, clock) }
    ScreenReceiver.follow(app, SignalKind.Screen in running)
    PointsRequest.follow(app, SignalKind.Points in running)
    val work = runCatching { WorkManager.getInstance(app) }.getOrNull() ?: return
    if (running.isEmpty()) {
      work.cancelUniqueWork(PERIODIC)
      work.cancelUniqueWork(ONCE)
      return
    }
    val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).setRequiresBatteryNotLow(settings.batteryNotLow).build()
    val request = PeriodicWorkRequestBuilder<SignalsWorker>(settings.batchMinutes.toLong().coerceAtLeast(15), TimeUnit.MINUTES).setConstraints(constraints).build()
    work.enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, request)
    if (now) work.enqueueUniqueWork(ONCE, ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<SignalsWorker>().setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build())
  }

  /**
   * Reads the server's switches the collectors follow, the optional features and the signals (`GET /features`,
   * `GET /signals`), and brings the collectors in line with them. The app's start, every return of the server, a screen's
   * change and each batch go through this one path, so a switch turned on elsewhere starts its collector without
   * "Lo que sé de ti" being opened. False when the signals could not be read; what was heard before stays.
   */
  suspend fun refresh(
    context: Context,
    client: LearningClient = LearningClient(),
    features: dev.medra.app.data.FeaturesClient = dev.medra.app.data.FeaturesClient(),
    soon: Boolean = true,
    sync: (Context, SignalsState, Boolean) -> Unit = Collectors::heard,
    featuresHeard: (Context, List<dev.medra.app.data.FeatureRow>) -> Unit = dev.medra.app.features.Features::heard,
  ): Boolean {
    val app = context.applicationContext
    features.list()?.let { featuresHeard(app, it) }
    val signals = client.signals() ?: return false
    sync(app, signals, soon)
    return true
  }

  /** Reads the server's switches, then gathers and sends one batch. False when the server could not be reached. */
  suspend fun batch(context: Context, client: LearningClient = LearningClient(), clock: () -> Long = System::currentTimeMillis): Boolean {
    val app = context.applicationContext
    val keep = SignalKeep(app)
    // The features too, so a kind turned off in Ajustes stops here even when no screen was opened since.
    if (!refresh(app, client, soon = false)) return false
    val running = running(app, keep)
    if (running.isEmpty()) return true
    val now = clock()
    val gathered = running.associateWith { gather(app, keep, it, now) }
    val items: Map<SignalKind, List<JsonElement>> = gathered.mapValues { it.value.items.take(settings.maxBatchItems) }
    val covered: Map<SignalKind, List<Span>> = gathered.mapValues { it.value.covered }
    if (items.values.all { it.isEmpty() } && covered.values.all { it.isEmpty() }) {
      gathered.values.forEach { it.done() }
      return true
    }
    val answer = client.send(batch(items, covered)) ?: return false
    val by = answers(answer)
    val byCoverage = answers(answer, "coverage")
    for ((kind, g) in gathered) {
      when (afterBatch(by[kind.id], byCoverage[kind.id], g.items.isNotEmpty(), g.covered.isNotEmpty())) {
        AfterSend.MoveOn -> g.done()
        AfterSend.Drop -> keep.clear(kind)
        AfterSend.Keep -> Unit
      }
    }
    return true
  }

  /**
   * What one kind gathered, the spans it was collecting ([covered], by [coverage]), and what to do once the server took it
   * ([done] moves its cursor and its coverage on, and empties what it heard).
   */
  class Gathered(val items: List<JsonElement>, val covered: List<Span>, val done: () -> Unit)

  private suspend fun gather(context: Context, keep: SignalKeep, kind: SignalKind, now: Long): Gathered {
    val look = settings.firstLookBackHours * 3_600_000L
    val since = keep.cursor(kind) ?: (now - look)
    val from = keep.coveredFrom(kind) ?: now
    val gap = settings.pointsGapMinutes * 60_000L
    fun gathered(items: List<JsonElement>, collecting: Collecting, done: () -> Unit) =
      Gathered(items, coverage(kind, collecting, gap)) { done(); keep.moveCovered(kind, collecting.to) }
    return when (kind) {
      SignalKind.Screen -> {
        val heard = keep.screen()
        val changes = screenChanges(heard.filter { it.at > since }, Readers.screenHistory(context, since + 1, now), settings.screenSameSeconds * 1000L)
        gathered(changes.map { it.item() }, Collecting(since, now)) { keep.keepScreen(keep.screen().filter { it.at > now }); keep.moveCursor(kind, now) }
      }
      SignalKind.AppUse -> {
        val bucket = settings.appUseBucketMinutes * 60_000L
        // A stay that began before [since] is read from a little earlier, so its start is known.
        val moves = Readers.appMoves(context, since - bucket, now)
        val used = appUse(moves, since, now, bucket, skip = setOf(context.packageName) + Readers.homes(context)).map { it.copy(label = Readers.label(context, it.app)) }
        val to = lastWhole(now, bucket)
        gathered(used.map { it.item() }, Collecting(since, to)) { if (to > since) keep.moveCursor(kind, to) }
      }
      SignalKind.Notifications -> {
        val heard = keep.notices().take(settings.maxBatchItems)
        gathered(heard.map { it.item() }, Collecting(from, now)) { keep.keepNotices(keep.notices().drop(heard.size)) }
      }
      SignalKind.Calendar -> {
        val day = 86_400_000L
        val events = Readers.calendar(context, now - settings.calendarPastDays * day, now + settings.calendarAheadDays * day)
        gathered(events.map { it.item(settings.calendarTitles) }, Collecting(from, now)) { keep.moveCursor(kind, now) }
      }
      SignalKind.Points -> {
        val last = keep.cursor(kind)
        val heard = keep.points().filter { last == null || it.at > last }.take(settings.maxBatchItems)
        val sentTo = heard.lastOrNull()?.at ?: last
        gathered(heard.map { it.item() }, Collecting(from, now, points = heard.map { it.at }, last = last)) {
          keep.keepPoints(keep.points().filter { p -> sentTo == null || p.at > sentTo })
          sentTo?.let { keep.moveCursor(kind, it) }
        }
      }
      SignalKind.Reading -> {
        val heard = keep.reading().take(settings.maxBatchItems)
        gathered(heard.map { it.item() }, Collecting(from, now)) { keep.keepReading(keep.reading().drop(heard.size)) }
      }
      SignalKind.Location -> {
        val fix = Readers.fix(context)?.takeIf { it.accuracy <= settings.maxFixAccuracyMeters }
        fix?.let { keep.keepFixes(keep.fixes() + it) }
        var places = keep.places()
        val placed = keep.fixes().map { fix ->
          val (place, next) = placeOf(fix, places, settings.placeRadiusMeters) { UUID.randomUUID().toString().take(8) }
          places = next
          fix to place.id
        }
        keep.keepPlaces(places)
        val found = visits(placed, settings.minVisitMinutes * 60_000L, settings.visitGapMinutes * 60_000L)
        gathered(found.closed.map { it.item() }, Collecting(from, now, fixed = fix != null)) { keep.keepFixes(keep.fixes().filter { f -> found.open == null || f.at >= found.open }); keep.moveCursor(kind, now) }
      }
    }
  }
}

/** One batch: the server's switches, then what each kind that may run gathered. A miss waits for the next one. */
class SignalsWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
  override suspend fun doWork(): Result {
    val reached = runCatching { Collectors.batch(applicationContext) }.getOrDefault(false)
    return if (reached || runAttemptCount >= 2) Result.success() else Result.retry()
  }
}

/**
 * Hears the screen turn on and off while Medra's process lives, which for a launcher is most of the time. Android only
 * delivers these to a receiver registered at run time. What it misses is filled from the usage history in the batch.
 */
object ScreenReceiver : BroadcastReceiver() {
  private var registered = false

  @Synchronized fun follow(context: Context, on: Boolean) {
    if (on == registered) return
    if (on) {
      ContextCompat.registerReceiver(context.applicationContext, this, IntentFilter().apply { addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_SCREEN_OFF) }, ContextCompat.RECEIVER_NOT_EXPORTED)
    } else runCatching { context.applicationContext.unregisterReceiver(this) }
    registered = on
  }

  override fun onReceive(context: Context, intent: Intent) {
    val on = when (intent.action) {
      Intent.ACTION_SCREEN_ON -> true
      Intent.ACTION_SCREEN_OFF -> false
      else -> return
    }
    val keep = SignalKeep(context)
    // The rule is asked again for every change heard, so one heard after a switch went off is not kept.
    if (mayCollect(SignalKind.Screen, keep.server, Permissions.granted(context))) keep.heardScreen(ScreenChange(System.currentTimeMillis(), on), Collectors.settings.screenChangesKept)
  }
}
