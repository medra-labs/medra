package dev.medra.app.learning

import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * How the phone turns what Android gives into the items the server takes (services/README.md, "What the phone sends").
 * Plain functions over plain values, so each can be tested with synthetic data; the Android reads live in Collectors.kt.
 */

/** A moment as ISO 8601 with the offset of [zone] at that moment, as the server requires ("2026-10-22T23:30:00+02:00"). */
fun iso(millis: Long, zone: ZoneId = ZoneId.systemDefault()): String =
  OffsetDateTime.ofInstant(Instant.ofEpochMilli(millis), zone).withNano(0).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)

/** The screen turning on or off at [at]. */
@Serializable
data class ScreenChange(val at: Long, val on: Boolean)

fun ScreenChange.item(zone: ZoneId = ZoneId.systemDefault()): JsonObject = buildJsonObject {
  put("at", iso(at, zone))
  put("state", if (on) "on" else "off")
}

/**
 * The screen's changes from the receiver ([heard]) and, where it did not hear one, from the usage history ([history]): the
 * receiver lives only while Medra's process does, so the history fills what it missed. A change in the history within
 * [sameMillis] of one heard in the same state is the same change.
 */
fun screenChanges(heard: List<ScreenChange>, history: List<ScreenChange>, sameMillis: Long): List<ScreenChange> {
  val extra = history.filter { h -> heard.none { it.on == h.on && kotlin.math.abs(it.at - h.at) <= sameMillis } }
  // Two changes in a row in the same state say nothing new: the first one stays.
  val merged = (heard + extra).sortedBy { it.at }
  return merged.filterIndexed { i, c -> i == 0 || merged[i - 1].on != c.on }
}

/** An app coming to the foreground ([resumed]) or leaving it, from the usage history. */
data class AppMove(val app: String, val at: Long, val resumed: Boolean)

/** One app's use within one interval: foreground seconds and how many times it came up. */
data class AppUse(val app: String, val start: Long, val end: Long, val seconds: Long, val opens: Int, val label: String? = null)

fun AppUse.item(zone: ZoneId = ZoneId.systemDefault()): JsonObject = buildJsonObject {
  put("app", app)
  label?.takeIf { it.isNotBlank() }?.let { put("label", it.take(80)) }
  put("start", iso(start, zone))
  put("end", iso(end, zone))
  put("seconds", seconds)
  put("opens", opens)
}

/**
 * App use from [moves] between [from] and [to], summed per app over intervals of [bucket] that start on the clock
 * (00:00, 01:00...). Only whole intervals are summed, so an interval is sent once, when it is over. A stay that crosses an
 * interval's edge is split at it; one still open at [to] counts until [to]. [skip] (Medra itself, the launcher) is left out.
 * An app that comes back within [join] of leaving (one of its screens giving way to another) is one stay and one open.
 */
fun appUse(moves: List<AppMove>, from: Long, to: Long, bucket: Long, skip: Set<String> = emptySet(), join: Long = 2000): List<AppUse> {
  val end = to - Math.floorMod(to, bucket)
  if (end <= from) return emptyList()
  val stays = mutableListOf<Triple<String, Long, Long>>() // app, start, end
  val open = HashMap<String, Long>()
  val opens = HashMap<Pair<String, Long>, Int>()
  for (m in moves.sortedBy { it.at }) {
    if (m.app in skip) continue
    if (m.resumed) {
      val left = stays.indexOfLast { it.first == m.app }.takeIf { it >= 0 && m.app !in open && m.at - stays[it].third <= join }
      if (left != null) {
        open[m.app] = stays.removeAt(left).second
      } else if (m.app !in open) {
        open[m.app] = m.at
        if (m.at in from until end) {
          val key = m.app to (m.at - Math.floorMod(m.at, bucket))
          opens[key] = (opens[key] ?: 0) + 1
        }
      }
    } else {
      // A pause with no resume before it began before [from]: it counts from there.
      val start = open.remove(m.app) ?: from
      stays += Triple(m.app, start, m.at)
    }
  }
  open.forEach { (app, start) -> stays += Triple(app, start, to) }
  val seconds = HashMap<Pair<String, Long>, Long>()
  for ((app, s, e) in stays) {
    var a = maxOf(s, from)
    val b = minOf(e, end)
    while (a < b) {
      val slot = a - Math.floorMod(a, bucket)
      val cut = minOf(b, slot + bucket)
      seconds[app to slot] = (seconds[app to slot] ?: 0L) + (cut - a)
      a = cut
    }
  }
  val keys = (seconds.keys + opens.keys).filter { it.second >= from - Math.floorMod(from, bucket) }
  return keys.distinct().map { (app, slot) ->
    AppUse(app, maxOf(slot, from), slot + bucket, (seconds[app to slot] ?: 0L) / 1000, opens[app to slot] ?: 0)
  }.filter { it.seconds > 0 || it.opens > 0 }.sortedWith(compareBy({ it.start }, { it.app }))
}

/** The interval [AppUse] ends at, for a cursor: the last whole interval before [to]. */
fun lastWhole(to: Long, bucket: Long): Long = to - Math.floorMod(to, bucket)

/** A notification another app posted: when, which app and its category. Never its title or its text. */
@Serializable
data class NoticeSeen(val at: Long, val app: String, val label: String? = null, val category: String? = null)

fun NoticeSeen.item(zone: ZoneId = ZoneId.systemDefault()): JsonObject = buildJsonObject {
  put("at", iso(at, zone))
  put("app", app)
  label?.takeIf { it.isNotBlank() }?.let { put("label", it.take(80)) }
  category?.takeIf { it.isNotBlank() }?.let { put("category", it.take(40)) }
}

/** A calendar event as the phone reads it. An all-day event's times are the calendar's own (UTC midnights). */
data class CalendarEvent(val id: String, val start: Long, val end: Long, val allDay: Boolean, val title: String?, val calendar: String?)

fun CalendarEvent.item(titles: Boolean, zone: ZoneId = ZoneId.systemDefault()): JsonObject = buildJsonObject {
  put("id", id.take(200))
  put("start", iso(start, if (allDay) ZoneId.of("UTC") else zone))
  put("end", iso(maxOf(end, start), if (allDay) ZoneId.of("UTC") else zone))
  if (allDay) put("all_day", true)
  if (titles) title?.takeIf { it.isNotBlank() }?.let { put("title", it.take(200)) }
  calendar?.takeIf { it.isNotBlank() }?.let { put("calendar", it.take(80)) }
}

/** One location fix. Kept only on the phone, and only until the visits it belongs to are sent. */
@Serializable
data class Fix(val at: Long, val lat: Double, val lon: Double, val accuracy: Float = 0f)

/** A coarse place: where fixes gathered, with a stable id. Its centre never leaves the phone. */
@Serializable
data class Place(val id: String, val lat: Double, val lon: Double, val fixes: Int = 1)

/** A stay at one place, from its first fix to its last. */
data class Visit(val place: String, val start: Long, val end: Long)

fun Visit.item(zone: ZoneId = ZoneId.systemDefault()): JsonObject = buildJsonObject {
  put("place", place)
  put("start", iso(start, zone))
  put("end", iso(end, zone))
}

/** Metres between two points on the Earth (haversine). */
fun metres(aLat: Double, aLon: Double, bLat: Double, bLon: Double): Double {
  val r = 6_371_000.0
  val dLat = Math.toRadians(bLat - aLat)
  val dLon = Math.toRadians(bLon - aLon)
  val h = sin(dLat / 2).let { it * it } + cos(Math.toRadians(aLat)) * cos(Math.toRadians(bLat)) * sin(dLon / 2).let { it * it }
  return 2 * r * atan2(sqrt(h), sqrt(1 - h))
}

/**
 * The place of [fix] among [places]: the nearest within [radius] metres, whose centre moves a little toward it, or a new one.
 * Geofence-free and greedy: there is no map, only the places this phone has been.
 */
fun placeOf(fix: Fix, places: List<Place>, radius: Double, newId: () -> String): Pair<Place, List<Place>> {
  val near = places.map { it to metres(it.lat, it.lon, fix.lat, fix.lon) }.filter { it.second <= radius }.minByOrNull { it.second }?.first
  if (near == null) {
    val made = Place(newId(), fix.lat, fix.lon)
    return made to places + made
  }
  val n = near.fixes + 1
  // A running mean, capped so an old place still follows a little.
  val w = 1.0 / minOf(n, 50)
  val moved = near.copy(lat = near.lat + (fix.lat - near.lat) * w, lon = near.lon + (fix.lon - near.lon) * w, fixes = n)
  return moved to places.map { if (it.id == near.id) moved else it }
}

/**
 * The visits in [fixes] (oldest first, each already given its place): a run of fixes at one place, broken by a fix
 * elsewhere or a gap longer than [gap]. A run shorter than [minStay] is passing by. The last run is still going and is
 * left out ([open] gives where it started), so a visit is sent once, when it is over.
 */
data class Visits(val closed: List<Visit>, val open: Long?)

fun visits(fixes: List<Pair<Fix, String>>, minStay: Long, gap: Long): Visits {
  val out = mutableListOf<Visit>()
  var place: String? = null
  var start = 0L
  var last = 0L
  var openStart: Long? = null
  for ((fix, at) in fixes.sortedBy { it.first.at }) {
    val broken = place != null && (at != place || fix.at - last > gap)
    if (broken) {
      if (last - start >= minStay) out += Visit(place!!, start, last)
      place = null
    }
    if (place == null) {
      place = at
      start = fix.at
    }
    last = fix.at
    openStart = start
  }
  return Visits(out, openStart)
}

/** One raw location point. Kept on the phone only until the batch takes it, and sent only while points are on. */
@Serializable
data class Point(val at: Long, val lat: Double, val lon: Double, val accuracy: Float? = null)

fun Point.item(zone: ZoneId = ZoneId.systemDefault()): JsonObject = buildJsonObject {
  put("at", iso(at, zone))
  put("lat", lat)
  put("lon", lon)
  accuracy?.takeIf { it > 0f }?.let { put("accuracy_m", it.toDouble()) }
}

/** A span of time the phone was collecting a kind, in milliseconds. */
data class Span(val start: Long, val end: Long)

fun Span.item(zone: ZoneId = ZoneId.systemDefault()): JsonObject = buildJsonObject {
  put("start", iso(start, zone))
  put("end", iso(end, zone))
}

/**
 * What a batch knows of when it was collecting one kind: the window it read ([from] to [to]), whether location gave a fix
 * this time ([fixed]), and for points the times of the points it heard ([points]) after the last one sent ([last]).
 */
data class Collecting(val from: Long, val to: Long, val fixed: Boolean = false, val points: List<Long> = emptyList(), val last: Long? = null)

/**
 * The one rule for every kind (services/README.md, "Coverage"): the spans the phone was collecting it, which the server
 * keeps so a gap reads as no data, never as nothing happening.
 *
 * - Screen and app use read the phone's usage history, which keeps going while Medra is closed: the whole window.
 * - Notifications and the calendar are heard or read while their kind runs: the whole window since the last batch.
 * - Location (visits) counts only when this batch got a fix; without one, the window is a gap.
 * - Points vouch for themselves: each covers up to [gap] after it, or until the next one comes sooner.
 */
fun coverage(kind: SignalKind, c: Collecting, gap: Long): List<Span> {
  val window = if (c.to > c.from) listOf(Span(c.from, c.to)) else emptyList()
  return when (kind) {
    SignalKind.Screen, SignalKind.AppUse, SignalKind.Notifications, SignalKind.Calendar -> window
    SignalKind.Location -> if (c.fixed) window else emptyList()
    SignalKind.Points -> pointSpans(listOfNotNull(c.last) + c.points, gap, c.to)
    // Reading happens only while the person is in Medra: a quiet stretch says nothing, so no coverage is claimed.
    SignalKind.Reading -> emptyList()
  }
}

/** The spans the points at [times] cover: each up to [gap] after it or to the next point, whichever is sooner, never past [to]. */
fun pointSpans(times: List<Long>, gap: Long, to: Long): List<Span> {
  val sorted = times.distinct().sorted()
  val out = mutableListOf<Span>()
  sorted.forEachIndexed { i, t ->
    val end = minOf(t + gap, sorted.getOrNull(i + 1) ?: Long.MAX_VALUE, to)
    if (end <= t) return@forEachIndexed
    val prev = out.lastOrNull()
    if (prev != null && t <= prev.end) out[out.size - 1] = prev.copy(end = maxOf(prev.end, end)) else out += Span(t, end)
  }
  return out
}

/**
 * A batch as the server takes it: `{"signals": {"<kind>": [...]}, "coverage": {"<kind>": [{"start", "end"}]}}`, each only
 * with the kinds that have something. With no items at all it carries only coverage: the phone collected and nothing happened.
 */
fun batch(items: Map<SignalKind, List<JsonElement>>, covered: Map<SignalKind, List<Span>> = emptyMap(), zone: ZoneId = ZoneId.systemDefault()): JsonObject {
  val signals = items.filterValues { it.isNotEmpty() }.mapKeys { it.key.id }.mapValues { JsonArray(it.value) }
  val coverage = covered.filterValues { it.isNotEmpty() }.mapKeys { it.key.id }.mapValues { (_, spans) -> JsonArray(spans.map { it.item(zone) }) }
  return JsonObject(buildMap {
    if (signals.isNotEmpty() || coverage.isEmpty()) put("signals", JsonObject(signals))
    if (coverage.isNotEmpty()) put("coverage", JsonObject(coverage))
  })
}

/** What the server did with one kind of a batch: how many it kept and why it refused the rest, if it did. */
data class KindAnswer(val stored: Int, val refused: Int, val reason: String?)

/** The server's answer to a batch, by kind: of its signals ([part] `kinds`) or of its coverage (`coverage`). A kind it did not mention is null. */
fun answers(body: JsonObject?, part: String = "kinds"): Map<String, KindAnswer> {
  val kinds = body?.get(part) as? JsonObject ?: return emptyMap()
  return kinds.mapValues { (_, v) ->
    val o = v as? JsonObject
    KindAnswer(
      (o?.get("stored") as? JsonPrimitive)?.content?.toIntOrNull() ?: 0,
      (o?.get("refused") as? JsonPrimitive)?.content?.toIntOrNull() ?: 0,
      (o?.get("reason") as? JsonPrimitive)?.takeIf { it.isString }?.content,
    )
  }
}

/**
 * What the phone does with what it gathered of a kind after the server answered: taken (or partly, the rest being items
 * that did not fit and will never fit) moves the kind on; off, server_off, unknown and not_a_list drop it, since nothing of
 * it may wait and sending it again would be refused again; no answer at all (the server was not reached) keeps it for the
 * next batch.
 */
enum class AfterSend { MoveOn, Drop, Keep }

fun afterSend(answer: KindAnswer?): AfterSend = when {
  answer == null -> AfterSend.Keep
  answer.reason == null || answer.reason == "invalid" -> AfterSend.MoveOn
  else -> AfterSend.Drop
}

/**
 * What the phone does with a kind after the server answered a batch: by its items' answer when it sent items, or else by
 * its coverage's answer when it sent only coverage; a kind that sent neither moves on.
 */
fun afterBatch(items: KindAnswer?, coverage: KindAnswer?, sentItems: Boolean, sentCoverage: Boolean): AfterSend = when {
  sentItems -> afterSend(items)
  sentCoverage -> afterSend(coverage)
  else -> AfterSend.MoveOn
}
