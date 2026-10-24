package dev.medra.app.learning

import android.content.Context
import java.io.File
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * What the phone keeps between batches, in its own private storage: what the server last said of the signals, how far
 * each kind was sent, and what was heard and not sent yet (the screen's changes, other apps' notifications, the location
 * fixes of a visit still going, the coarse places, the location points and how the person read in Medra), and where each kind's coverage not sent yet starts. [clear] drops everything of a kind, so a kind that goes off
 * leaves nothing waiting.
 */
class SignalKeep(context: Context) {
  private val prefs = context.applicationContext.getSharedPreferences("medra-learning", Context.MODE_PRIVATE)
  private val dir = File(context.applicationContext.filesDir, "learning").apply { mkdirs() }
  private val json = Json { ignoreUnknownKeys = true }

  var server: ServerSignals
    get() = ServerSignals(prefs.getBoolean("enabled", false), prefs.getStringSet("on", emptySet()).orEmpty().toSet())
    set(value) { prefs.edit().putBoolean("enabled", value.enabled).putStringSet("on", value.on).apply() }

  /** What the server last said of its optional features (features/Features.kt): which are off, or not heard yet. */
  var features: dev.medra.app.features.FeatureStates
    get() = dev.medra.app.features.FeatureStates(if (prefs.getBoolean("features.known", false)) prefs.getStringSet("features.off", emptySet()).orEmpty().toSet() else null)
    set(value) { prefs.edit().putBoolean("features.known", value.off != null).putStringSet("features.off", value.off.orEmpty()).apply() }

  /** The kinds that were running at the last sync, so a kind that starts can send at once. */
  var lastRunning: Set<SignalKind>
    get() = prefs.getStringSet("running", emptySet()).orEmpty().mapNotNull { SignalKind.of(it) }.toSet()
    set(value) { prefs.edit().putStringSet("running", value.map { it.id }.toSet()).apply() }

  /** Until when [kind] was sent, or null when it was never sent (or was cleared). */
  fun cursor(kind: SignalKind): Long? = prefs.getLong("cursor.${kind.id}", 0L).takeIf { it > 0 }

  fun moveCursor(kind: SignalKind, to: Long) { prefs.edit().putLong("cursor.${kind.id}", to).apply() }

  @Synchronized fun screen(): List<ScreenChange> = read(SCREEN, ScreenChange.serializer())
  @Synchronized fun heardScreen(change: ScreenChange) = write(SCREEN, (screen() + change).takeLast(MAX_HEARD), ScreenChange.serializer())
  @Synchronized fun keepScreen(changes: List<ScreenChange>) = write(SCREEN, changes, ScreenChange.serializer())

  @Synchronized fun notices(): List<NoticeSeen> = read(NOTICES, NoticeSeen.serializer())
  @Synchronized fun heardNotice(notice: NoticeSeen, max: Int) = write(NOTICES, (notices() + notice).takeLast(max), NoticeSeen.serializer())
  @Synchronized fun keepNotices(notices: List<NoticeSeen>) = write(NOTICES, notices, NoticeSeen.serializer())

  @Synchronized fun fixes(): List<Fix> = read(FIXES, Fix.serializer())
  @Synchronized fun keepFixes(fixes: List<Fix>) = write(FIXES, fixes, Fix.serializer())

  @Synchronized fun places(): List<Place> = read(PLACES, Place.serializer())
  @Synchronized fun keepPlaces(places: List<Place>) = write(PLACES, places, Place.serializer())

  @Synchronized fun points(): List<Point> = read(POINTS, Point.serializer())
  @Synchronized fun heardPoints(points: List<Point>, max: Int) = write(POINTS, (points() + points).distinctBy { it.at }.sortedBy { it.at }.takeLast(max), Point.serializer())
  @Synchronized fun keepPoints(points: List<Point>) = write(POINTS, points, Point.serializer())

  @Synchronized fun reading(): List<ReadingSeen> = read(READING, ReadingSeen.serializer())
  @Synchronized fun heardReading(item: ReadingSeen, max: Int) = write(READING, (reading() + item).takeLast(max), ReadingSeen.serializer())
  @Synchronized fun keepReading(items: List<ReadingSeen>) = write(READING, items, ReadingSeen.serializer())

  /** Where the coverage of [kind] that was not sent yet starts: when it began to run, or the end of the last batch the server took. */
  fun coveredFrom(kind: SignalKind): Long? = prefs.getLong("covered.${kind.id}", 0L).takeIf { it > 0 }

  fun moveCovered(kind: SignalKind, to: Long) { prefs.edit().putLong("covered.${kind.id}", to).apply() }

  /** Drops everything of [kind]: its cursor, its coverage and whatever was heard and not sent. The coarse places go with location too. */
  @Synchronized fun clear(kind: SignalKind) {
    prefs.edit().remove("cursor.${kind.id}").remove("covered.${kind.id}").apply()
    when (kind) {
      SignalKind.Screen -> File(dir, SCREEN).delete()
      SignalKind.Notifications -> File(dir, NOTICES).delete()
      SignalKind.Location -> { File(dir, FIXES).delete(); File(dir, PLACES).delete() }
      SignalKind.Points -> File(dir, POINTS).delete()
      SignalKind.Reading -> File(dir, READING).delete()
      SignalKind.AppUse, SignalKind.Calendar -> Unit
    }
  }

  /** Whether anything of [kind] is waiting here: a test and the screens can tell a kind that went off left nothing. */
  fun pending(kind: SignalKind): Boolean = cursor(kind) != null || coveredFrom(kind) != null || when (kind) {
    SignalKind.Screen -> File(dir, SCREEN).exists()
    SignalKind.Notifications -> File(dir, NOTICES).exists()
    SignalKind.Location -> File(dir, FIXES).exists() || File(dir, PLACES).exists()
    SignalKind.Points -> File(dir, POINTS).exists()
    SignalKind.Reading -> File(dir, READING).exists()
    else -> false
  }

  private fun <T> read(name: String, serializer: kotlinx.serialization.KSerializer<T>): List<T> =
    runCatching { json.decodeFromString(ListSerializer(serializer), File(dir, name).readText()) }.getOrDefault(emptyList())

  private fun <T> write(name: String, items: List<T>, serializer: kotlinx.serialization.KSerializer<T>) {
    val file = File(dir, name)
    val tmp = File(dir, "$name.tmp")
    tmp.writeText(json.encodeToString(ListSerializer(serializer), items))
    tmp.renameTo(file)
  }

  companion object {
    private const val SCREEN = "screen.json"
    private const val NOTICES = "notifications.json"
    private const val FIXES = "fixes.json"
    private const val PLACES = "places.json"
    private const val POINTS = "points.json"
    private const val READING = "reading.json"
    private const val MAX_HEARD = 2000
  }
}
