package dev.medra.app.alarm

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/*
 * The Despertador's alarms as the server keeps them (`GET /alarms`, services/src/medra/alarms.py): one kind of alarm with
 * an optional time, optional norms in plain words, its days, and what happens when it rings, each part at its own offset
 * from the alarm time. The rules here have no Android in them and are tested on the JVM (AlarmsTest).
 */

// A null where the phone keeps a default (a speech with no text yet) reads as that default.
val alarmsJson = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true; coerceInputValues = true }

/** One thing that happens when an alarm rings. [offsetMinutes] is from the alarm time; negative is before it. */
@Serializable
data class AlarmAction(
  val id: String = "",
  val kind: String,
  @SerialName("offset_minutes") val offsetMinutes: Int = 0,
  val args: JsonObject = JsonObject(emptyMap()),
  val label: String = "",
  val detail: String = "",
  val group: String = "",
  val removable: Boolean = true,
) {
  fun arg(key: String): String? = (args[key] as? JsonPrimitive)?.contentOrNull
}

@Serializable data class ActionStart(val action: String, val at: String)

/** The alarm's next ring, as the server worked it out. */
@Serializable
data class AlarmNext(
  @SerialName("for") val forDay: String? = null,
  val time: String? = null,
  val base: String? = null,
  val by: String = "time",
  val why: String? = null,
  val norm: String? = null,
  @SerialName("ring_at_epoch") val ringAtEpoch: Long? = null,
  @SerialName("decides_at") val decidesAt: String? = null,
  val starts: List<ActionStart> = emptyList(),
)

@Serializable data class ShadowCount(val evenings: Int = 0, val needed: Int = 7)

@Serializable
data class Alarm(
  val id: String = "",
  val name: String = "",
  val on: Boolean = true,
  val time: String? = null,
  val norms: String? = null,
  val days: List<Int> = emptyList(),
  val mode: String = "active",
  val actions: List<AlarmAction> = emptyList(),
  val ring: String = "always",
  val next: AlarmNext? = null,
  val shadow: ShadowCount? = null,
) {
  val hasNorms: Boolean get() = !norms.isNullOrBlank()
  val normLines: List<String> get() = norms.orEmpty().lines().map { it.trim() }.filter { it.isNotEmpty() }
}

@Serializable
data class Night(
  @SerialName("next_alarm") val nextAlarm: String? = null,
  @SerialName("ring_at_epoch") val ringAtEpoch: Long? = null,
  @SerialName("now_epoch") val nowEpoch: Long? = null,
  @SerialName("sleep_minutes") val sleepMinutes: Int? = null,
)

@Serializable
data class AlarmList(
  val alarms: List<Alarm> = emptyList(),
  val night: Night = Night(),
  @SerialName("decide_at") val decideAt: String = "06:00",
  @SerialName("evening_at") val eveningAt: String = "22:00",
)

/** One thing that can be added to what happens when an alarm rings, from what is connected. */
@Serializable
data class ActionChoice(val kind: String, val label: String = "", val detail: String = "", val args: JsonObject = JsonObject(emptyMap()))

@Serializable
data class ActionGroup(val key: String, val connected: Boolean = true, val items: List<ActionChoice> = emptyList())

@Serializable data class ActionCatalogue(val groups: List<ActionGroup> = emptyList())

@Serializable data class ProposalLine(val op: String, val text: String)

@Serializable data class ProposalAgent(val id: String = "alarm-clock", val name: String = "")

/** A change of norms the agent proposes: nothing is saved until Apply. */
@Serializable
data class Proposal(
  val id: String,
  val alarm: String = "",
  val said: String = "",
  val before: String = "",
  val after: String = "",
  val lines: List<ProposalLine> = emptyList(),
  val agent: ProposalAgent = ProposalAgent(),
)

/** A ring the server plans for the phone (`GET /alarms/rings`). Shadow alarms are never in it. */
@Serializable
data class PlannedRing(
  val alarm: String,
  val name: String = "",
  @SerialName("night_id") val nightId: String,
  @SerialName("ring_at_epoch") val ringAtEpoch: Long,
  val state: String = "armed",
  val ring: String = "always",
  val sound: JsonObject? = null,
  val vibrate: Boolean = true,
  val music: JsonObject? = null,
  /** Whether its alarm says "Buenos días" when it is dismissed: the phone then asks the server for the words. */
  val speech: Boolean = false,
)

@Serializable
data class RingList(val rings: List<PlannedRing> = emptyList(), @SerialName("grace_seconds") val graceSeconds: Long = 0)

/** What an alarm is sent to the server as: everything the person can change, never what the server works out. */
@Serializable
data class AlarmIn(
  val name: String,
  val on: Boolean,
  val time: String?,
  val norms: String?,
  val days: List<Int>,
  val mode: String,
  val actions: List<ActionIn>,
)

@Serializable
data class ActionIn(val kind: String, @SerialName("offset_minutes") val offsetMinutes: Int, val args: JsonObject)

fun Alarm.toIn(): AlarmIn =
  AlarmIn(name.trim(), on, time, norms?.trim()?.takeIf { it.isNotEmpty() }, days.sorted().distinct(), mode, actions.map { ActionIn(it.kind, it.offsetMinutes, it.args) })

/** The words said when an alarm is dismissed ("Buenos días"), as the server wrote them, and where they are said. */
@Serializable
data class SpeechReply(
  val text: String = "",
  @SerialName("audio_url") val audioUrl: String? = null,
  val voice: String = "",
  @SerialName("spoken_on") val spokenOn: String = "phone",
)

/** The voices "Buenos días" may be said with, in the order they are tried, and which can be used now. */
@Serializable
data class SpeechVoices(val chain: List<String> = emptyList(), val available: Map<String, Boolean> = emptyMap())

/** What the phone does with the words: plays the audio the server made, says the text itself, or leaves it to the TV. */
enum class SpeakHow { Audio, PhoneVoice, Tv, Nothing }

/** The one rule for the words of a dismissed alarm. */
fun speakHow(reply: SpeechReply?): SpeakHow =
  when {
    reply == null -> SpeakHow.Nothing
    reply.spokenOn == "tv" -> SpeakHow.Tv
    !reply.audioUrl.isNullOrBlank() -> SpeakHow.Audio
    reply.text.isNotBlank() -> SpeakHow.PhoneVoice
    else -> SpeakHow.Nothing
  }

/** The speech action's norms, as its screen edits them. */
fun speechNorms(action: AlarmAction): String = action.arg("norms").orEmpty()

/** The speech action with [norms] and [voice] as its args, everything else kept. */
fun withSpeech(action: AlarmAction, norms: String, voice: String?): AlarmAction =
  action.copy(args = JsonObject((action.args - "voice") + mapOf("norms" to JsonPrimitive(norms.trim())) + (voice?.let { mapOf("voice" to JsonPrimitive(it)) } ?: emptyMap())))

// --- where each kind of action runs ------------------------------------------------------------------------------------

/** Where a part of an alarm happens: on the phone when it rings, or on the server (the house, Medra's words). */
enum class ActionPlace { Phone, Server }

/** What the phone itself does for a part when the alarm rings. */
enum class PhoneDoes { Sound, Vibrate, MusicApp, MusicFile, Ring, Speak, Nothing }

/** [onDismiss]: it happens when the ring is dismissed, not at an offset from the time (it has no "when" to choose). */
data class ActionRule(val place: ActionPlace, val does: PhoneDoes, val icon: String, val group: String, val confirms: Boolean, val onDismiss: Boolean = false)

/**
 * The one rule over every kind of action (AlarmsTest walks the whole table): where it runs, what the phone does for it,
 * the icon it is drawn with, the group it is offered in, and whether it has to confirm its effect for the house to count
 * as having woken the person. An unknown kind runs on the server and the phone does nothing for it.
 */
val ACTION_RULES: Map<String, ActionRule> =
  mapOf(
    "sound" to ActionRule(ActionPlace.Phone, PhoneDoes.Sound, "bell", "phone", false),
    "vibrate" to ActionRule(ActionPlace.Phone, PhoneDoes.Vibrate, "vibrate", "phone", false),
    "ring" to ActionRule(ActionPlace.Phone, PhoneDoes.Ring, "alarm-clock", "phone", false),
    "ha_light" to ActionRule(ActionPlace.Server, PhoneDoes.Nothing, "lightbulb", "home_assistant", true),
    "ha_script" to ActionRule(ActionPlace.Server, PhoneDoes.Nothing, "sunrise", "home_assistant", true),
    "ha_tv" to ActionRule(ActionPlace.Server, PhoneDoes.Nothing, "tv", "home_assistant", true),
    "ha_switch" to ActionRule(ActionPlace.Server, PhoneDoes.Nothing, "plug", "home_assistant", true),
    "words" to ActionRule(ActionPlace.Server, PhoneDoes.Nothing, "message-circle", "medra", false),
    "music_app" to ActionRule(ActionPlace.Phone, PhoneDoes.MusicApp, "music", "music", false),
    "music_file" to ActionRule(ActionPlace.Phone, PhoneDoes.MusicFile, "file-music", "music", false),
    // "Buenos días": written by the agent and said when the alarm is dismissed (on the phone or the TV), not at a time.
    "speech" to ActionRule(ActionPlace.Server, PhoneDoes.Speak, "message-circle", "medra", false, onDismiss = true),
    // The TV's own morning page (a connector of the person's): the server opens it and hands it the words.
    "tv_page" to ActionRule(ActionPlace.Server, PhoneDoes.Nothing, "monitor", "tv", true),
  )

fun ruleOf(kind: String): ActionRule = ACTION_RULES[kind] ?: ActionRule(ActionPlace.Server, PhoneDoes.Nothing, "circle", "medra", false)

/** The groups of the picker, in the order the mockup shows them. */
val GROUP_ORDER = listOf("phone", "home_assistant", "tv", "medra", "music")

/** The ring at the alarm time can never be taken away, whatever the server sent. */
fun canRemove(action: AlarmAction): Boolean = action.kind != "ring" && action.removable

// --- the ring: when it fires, does it sound? --------------------------------------------------------------------------

enum class RingKind { Always, UnlessConfirmed }

fun ringKindOf(ring: String): RingKind = if (ring == "unless_confirmed") RingKind.UnlessConfirmed else RingKind.Always

/** What the server said about one ring when it fired. */
sealed interface RingAnswer {
  data class Got(val state: String?) : RingAnswer
  data object NoAnswer : RingAnswer
}

/**
 * The one rule when a planned ring fires. An alarm that always rings (a time, as any phone alarm) rings without asking.
 * One that rings only if the house did not confirm asks the server and stays silent only when it says this night was
 * verified (the house woke the person) or disarmed; anything else, no answer included, rings.
 */
fun fireOf(kind: RingKind, answer: RingAnswer): Fire =
  when (kind) {
    RingKind.Always -> Fire.Ring
    RingKind.UnlessConfirmed -> if (answer is RingAnswer.Got && answer.state in setOf("verified", "disarmed")) Fire.Silent else Fire.Ring
  }

/** When a planned ring is set on the phone: at its time when it always rings, a grace later when it waits for the house. */
fun ringMillisOf(ring: PlannedRing, graceSeconds: Long): Long =
  (ring.ringAtEpoch + if (ringKindOf(ring.ring) == RingKind.UnlessConfirmed) graceSeconds.coerceAtLeast(0) else 0L) * 1000

/** The rings the phone sets: armed, not in the past, one per night. */
fun ringsToSet(list: RingList, nowMillis: Long): List<Pair<PlannedRing, Long>> =
  list.rings.filter { it.state == "armed" }.map { it to ringMillisOf(it, list.graceSeconds) }.filter { it.second > nowMillis }.distinctBy { it.first.nightId }

// --- fixed-time alarms on the phone, without the server ------------------------------------------------------------------

/** "HH:MM" as a time, or null. */
fun clockOf(text: String?): LocalTime? {
  val parts = text?.trim()?.split(':') ?: return null
  val h = parts.getOrNull(0)?.toIntOrNull() ?: return null
  val m = parts.getOrNull(1)?.toIntOrNull() ?: return null
  return if (h in 0..23 && m in 0..59 && parts.size == 2) LocalTime.of(h, m) else null
}

/**
 * The next time a fixed-time alarm rings after [now], worked out on the phone: on one of its [days] (1 is Monday), or the
 * next time that hour comes round when it has none (once). Null with no time or nothing within [daysAhead].
 */
fun nextLocalRing(time: String?, days: List<Int>, now: ZonedDateTime, daysAhead: Int = 8): ZonedDateTime? {
  val at = clockOf(time) ?: return null
  for (i in 0..daysAhead) {
    val day = now.toLocalDate().plusDays(i.toLong())
    val candidate = day.atTime(at).atZone(now.zone)
    if (!candidate.isAfter(now)) continue
    if (days.isEmpty() || day.dayOfWeek.value in days) return candidate
  }
  return null
}

/** The rings the phone can set by itself from the alarms it keeps, when the server cannot be reached: time-only alarms that are on and active. */
fun localRings(alarms: List<Alarm>, now: ZonedDateTime, daysAhead: Int): List<PlannedRing> =
  alarms.filter { it.on && it.mode == "active" && it.time != null && !it.hasNorms && ringKindOf(it.ring) == RingKind.Always }.mapNotNull { a ->
    nextLocalRing(a.time, a.days, now, daysAhead)?.let { PlannedRing(a.id, a.name, "${a.id}@${it.toLocalDate()}T${a.time}", it.toEpochSecond(), "armed", "always", vibrate = a.actions.any { x -> x.kind == "vibrate" }, speech = a.actions.any { x -> x.kind == "speech" }) }
  }

// --- what the screens say --------------------------------------------------------------------------------------------

/** An offset as the list shows it: "a la hora", "−20 min", "+5 min" ([atTime] is the words for zero). */
fun offsetText(minutes: Int, atTime: String): String =
  when {
    minutes == 0 -> atTime
    minutes < 0 -> "−${-minutes} min"
    else -> "+$minutes min"
  }

/** An action's own time from the alarm's time, as HH:MM, or null with no time. */
fun actionAt(time: String?, offsetMinutes: Int): String? {
  val t = clockOf(time) ?: return null
  return t.plusMinutes(offsetMinutes.toLong()).toString()
}

/** The minutes from [nowEpoch] to [ringEpoch], as "8 h 32 min", "45 min" or "8 h"; null when it is past. */
fun untilText(nowEpoch: Long, ringEpoch: Long?): String? {
  ringEpoch ?: return null
  val minutes = ((ringEpoch - nowEpoch) / 60).toInt()
  if (minutes < 0) return null
  val h = minutes / 60
  val m = minutes % 60
  return when {
    h == 0 -> "$m min"
    m == 0 -> "$h h"
    else -> "$h h $m min"
  }
}

/** Hours as the night line says them: "8 h", "7 h 30". */
fun hoursText(minutes: Int): String {
  val h = minutes / 60
  val m = minutes % 60
  return if (m == 0) "$h h" else "$h h ${"%02d".format(m)}"
}

/** Whether the next time shown was set or moved by the agent: it is drawn in lavender. */
fun byAgent(next: AlarmNext?): Boolean = next?.by == "agent" || next?.by == "fallback"

/** What the card's big figure is: the next time, or nothing yet while the agent has not decided. */
fun shownTime(alarm: Alarm): String? = alarm.next?.time ?: if (alarm.hasNorms && alarm.time == null) null else alarm.time

/** The day [forDay] seen from [today]: 0 today, 1 tomorrow, more another day. */
fun daysFrom(today: LocalDate, forDay: String?): Long? = forDay?.let { runCatching { LocalDate.parse(it) }.getOrNull() }?.let { java.time.temporal.ChronoUnit.DAYS.between(today, it) }

/** Days 1..7 as the letters the person's language uses, each marked whether the alarm rings on it. */
fun dayMarks(days: List<Int>, letters: List<String>): List<Pair<String, Boolean>> = (1..7).map { (letters.getOrNull(it - 1) ?: "") to (it in days) }

/** A day chip tapped: on becomes off and off on, kept in order. */
fun toggleDay(days: List<Int>, day: Int): List<Int> = (if (day in days) days - day else days + day).sorted()

/** The day of week 1..7 of a date. */
fun weekday(day: LocalDate): Int = day.dayOfWeek.value

/** Whether an alarm can be saved: a name, and a time or norms (one of the two blocks). */
fun canSave(alarm: Alarm): Boolean = alarm.name.isNotBlank() && (alarm.time != null || alarm.hasNorms)

/** Whether the editor changed anything that is sent: what the save check compares. */
fun changed(before: Alarm?, now: Alarm): Boolean = before == null || before.toIn() != now.toIn()

/** The night line: where on the track (0..1) [epoch] falls between [from] and [to]. */
fun trackShare(from: Long, to: Long, epoch: Long): Float = if (to <= from) 0f else ((epoch - from).toFloat() / (to - from)).coerceIn(0f, 1f)

/** The steps in hours the night line's labels may take, smallest first. */
val NIGHT_STEPS = listOf(1, 2, 3, 4, 6, 8, 12, 24)

/**
 * The one rule for the night line's hour labels: the smallest step of [steps] hours whose labels, each [labelDp] wide with
 * [gapDp] between them, never overlap on a line [widthDp] wide from [fromEpoch] to [toEpoch]. They fall on whole hours
 * from the first one at or after [fromEpoch], each as "HH:00" in [zone]. A line with no room or no span has none.
 */
fun nightTicks(fromEpoch: Long, toEpoch: Long, widthDp: Float, labelDp: Float, zone: ZoneId, gapDp: Float = 8f, steps: List<Int> = NIGHT_STEPS): List<Pair<Long, String>> {
  if (toEpoch <= fromEpoch || widthDp <= 0f || labelDp <= 0f) return emptyList()
  val dpPerHour = widthDp * 3600f / (toEpoch - fromEpoch)
  val step = steps.firstOrNull { it * dpPerHour >= labelDp + gapDp } ?: return emptyList()
  val first = (fromEpoch + 3599) / 3600 * 3600
  return generateSequence(first) { it + step * 3600L }.takeWhile { it <= toEpoch }.map { it to "%02d:00".format(zoned(it, zone).hour) }.toList()
}

/** A music app as the picker offers it, from the phone. */
data class MusicApp(val packageName: String, val name: String)

/** The args a music app choice is kept with. */
fun musicAppArgs(app: MusicApp, query: String): JsonObject =
  JsonObject(mapOf("package" to JsonPrimitive(app.packageName), "app_name" to JsonPrimitive(app.name), "query" to JsonPrimitive(query.trim())))

fun musicFileArgs(uri: String, title: String): JsonObject = JsonObject(mapOf("uri" to JsonPrimitive(uri), "title" to JsonPrimitive(title)))

/** A ring's music, as the ring service takes it: an app with a search, a file, or nothing. */
sealed interface RingMusic {
  data class App(val packageName: String, val query: String) : RingMusic
  data class File(val uri: String) : RingMusic
}

fun musicOf(music: JsonObject?): RingMusic? {
  music ?: return null
  fun s(k: String) = (music[k] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
  s("uri")?.let { return RingMusic.File(it) }
  val pkg = s("package") ?: return null
  return RingMusic.App(pkg, s("query").orEmpty())
}

/** A JSON value as an int, for a sound's volume. */
fun intOf(o: JsonObject?, key: String): Int? = (o?.get(key) as? JsonPrimitive)?.intOrNull

fun boolOf(o: JsonObject?, key: String): Boolean? = (o?.get(key) as? JsonPrimitive)?.booleanOrNull

/** The variables of a script action as one line, "velocidad 1". */
fun variablesText(args: JsonObject): String =
  (args["variables"] as? JsonObject)?.entries?.joinToString(", ") { (k, v) -> "$k ${(v as? JsonPrimitive)?.contentOrNull ?: v}" }.orEmpty()

/** The text of a JsonElement for display. */
fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.contentOrNull ?: (this as? JsonArray)?.joinToString(", ") { it.text().orEmpty() }

/** The epoch now, for code that has no clock of its own. */
fun nowEpoch(): Long = Instant.now().epochSecond

fun zoned(epoch: Long, zone: ZoneId = ZoneId.systemDefault()): ZonedDateTime = Instant.ofEpochSecond(epoch).atZone(zone)

