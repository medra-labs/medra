package dev.medra.app.learning

import android.content.Context
import dev.medra.app.settings.LearningSettings
import java.text.Normalizer
import java.time.ZoneId
import kotlin.math.max
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * How the person reads in Medra, for the learned form (services/src/medra/form.py; the `reading` kind of
 * services/README.md): how far down an answer was read and for how long, whether a generated screen was opened and used or
 * skipped, and when what they typed asked for the answer in another form. It is heard inside Medra's own chat only, never
 * in an incognito conversation, and only while [mayCollect] lets the kind run; what was heard waits for the next batch.
 */

/** One reading item, as kept between batches. [event] is `answer`, `screen` or `asked`. */
@Serializable
data class ReadingSeen(
  val at: Long,
  val event: String,
  val ref: String? = null,
  val depth: Double? = null,
  val seconds: Double? = null,
  val opened: Boolean? = null,
  val asked: String? = null,
  val device: String? = null,
)

object ReadingEvent {
  const val ANSWER = "answer"
  const val SCREEN = "screen"
  const val ASKED = "asked"
}

fun ReadingSeen.item(zone: ZoneId = ZoneId.systemDefault()): JsonObject = buildJsonObject {
  put("at", iso(at, zone))
  put("event", event)
  ref?.let { put("ref", it.take(200)) }
  depth?.let { put("depth", it.coerceIn(0.0, 1.0)) }
  seconds?.let { put("seconds", it.coerceIn(0.0, 86_400.0)) }
  opened?.let { put("opened", it) }
  asked?.let { put("asked", it) }
  device?.let { put("device", it) }
}

/** Words without case or accents, anything that is not a letter or a digit one space, for matching phrases. */
fun folded(text: String): String =
  Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

/** What [text] asks of the answer's form ([phrases], `LearningSettings.readingAsks`): each kind whose phrase it holds as whole words. */
fun askedIn(text: String, phrases: Map<String, List<String>>): List<String> {
  val said = " ${folded(text)} "
  return phrases.filter { (_, list) -> list.any { p -> folded(p).let { it.isNotEmpty() && " $it " in said } } }.keys.toList()
}

/**
 * How far down each answer was seen and for how long, from what the chat shows. [view] is told what is in view at each
 * change of the list (each ref with how far down it shows, 0 to 1); the time between two calls counts for what was in view
 * at the first. [pause] stops the time (the app went to the background). [end] closes one answer for good.
 */
class AnswerWatch {
  private class Seen(var depth: Double = 0.0, var millis: Long = 0L, var since: Long? = null)

  private val seen = LinkedHashMap<String, Seen>()

  @Synchronized fun view(now: Long, inView: Map<String, Double>) {
    for (s in seen.values) s.since?.let { s.millis += (now - it).coerceAtLeast(0L); s.since = null }
    for ((ref, depth) in inView) {
      val s = seen.getOrPut(ref) { Seen() }
      s.depth = max(s.depth, depth.coerceIn(0.0, 1.0))
      s.since = now
    }
  }

  fun pause(now: Long) = view(now, emptyMap())

  /** Every answer watched, closed at [now]: how far down it was read and for how many seconds. Seen less than [minSeconds], it is left out. */
  @Synchronized fun endAll(now: Long, minSeconds: Double): Map<String, Pair<Double, Double>> {
    pause(now)
    val out = seen.mapValues { (_, s) -> s.depth to s.millis / 1000.0 }.filterValues { it.second >= minSeconds }
    seen.clear()
    return out
  }
}

/** Where reading items are kept for the next batch: only while the kind may run ([mayCollect]), asked again for each item. */
object Reading {
  fun heard(context: Context, items: List<ReadingSeen>, settings: LearningSettings = Collectors.settings) {
    if (items.isEmpty()) return
    val keep = SignalKeep(context)
    if (!mayCollect(SignalKind.Reading, keep.server, Permissions.granted(context), keep.features)) return
    items.forEach { keep.heardReading(it, settings.readingKept) }
  }
}
