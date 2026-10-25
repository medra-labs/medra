package dev.medra.app.routines

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/**
 * The routines the phone runs by itself, with no network (`GET /routines/phone-plan`, services/src/medra/wake/phone_plan.py):
 * each routine whose triggers, checks and steps are all on the phone or a time, with its next slots as epochs and the day
 * facts it needs worked out ahead. Everything here is plain logic, tested on the JVM (PhonePlanTest); PhonePlanRunner.kt
 * is the phone's side of it.
 */
@Serializable
data class Plan(
  val zone: String? = null,
  @SerialName("offset_minutes") val offsetMinutes: Int = 0,
  val from: Long = 0,
  val until: Long = 0,
  /** The `day` fact of each day ahead, by its date; JSON null when the server could not say (it is then not guessed). */
  val days: Map<String, JsonElement> = emptyMap(),
  /** Whether a notification's title and text may reach the server's log. */
  val text: Boolean = false,
  @SerialName("text_max") val textMax: Int = 1000,
  val routines: List<PlanRoutine> = emptyList(),
  val version: String = "",
)

@Serializable
data class PlanRoutine(
  val id: String,
  val agent: String = "",
  val name: String = "",
  val version: String = "",
  @SerialName("when") val triggers: List<JsonObject> = emptyList(),
  @SerialName("only_if") val onlyIf: JsonObject? = null,
  val steps: List<JsonObject> = emptyList(),
  val fallback: List<JsonObject> = emptyList(),
  val restore: Boolean = false,
  @SerialName("quiet_hours") val quietHours: String? = null,
  @SerialName("catch_up_minutes") val catchUpMinutes: Double = 30.0,
  @SerialName("cooldown_seconds") val cooldownSeconds: Double = 60.0,
  @SerialName("event_max_age_minutes") val eventMaxAgeMinutes: Double = 60.0,
  val until: String? = null,
  @SerialName("ran_on") val ranOn: String? = null,
  val slots: List<PlanSlot> = emptyList(),
)

/** One time a routine runs: [at] in epoch seconds, the [slot] it stands for (later when quiet hours moved it), what it gives a step. */
@Serializable
data class PlanSlot(
  val at: Long,
  val slot: String = "",
  val trigger: Int = 0,
  val once: Boolean = false,
  val missed: Int = 0,
  val detail: Map<String, String> = emptyMap(),
  val by: String = "time",
)

internal fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

internal fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

internal fun JsonObject.flag(key: String): Boolean = (this[key] as? JsonPrimitive)?.booleanOrNull == true

private fun fold(value: String?) = value?.trim()?.lowercase().orEmpty()

/** The zone the plan's days and times are read in: the server's, as it sent it, or its offset. */
fun zoneOf(plan: Plan): ZoneId = plan.zone?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: ZoneOffset.ofTotalSeconds(plan.offsetMinutes * 60)

// --- slots ------------------------------------------------------------------------------------------------------------

/** The key a slot is remembered by once it ran, so it never runs twice. */
fun slotKey(routine: PlanRoutine, slot: PlanSlot): String = "${routine.id}@${slot.at}"

/**
 * The slots due at [nowSeconds]: for each routine, the latest one that has come, is not past its catch-up window and has
 * not run ([done]). An older one missed meanwhile is counted, not run again: one run, as the server does.
 */
fun dueSlots(plan: Plan, nowSeconds: Long, done: Set<String>): List<Pair<PlanRoutine, PlanSlot>> = plan.routines.mapNotNull { routine ->
  val come = routine.slots.filter { it.at <= nowSeconds && slotKey(routine, it) !in done }
  val latest = come.maxByOrNull { it.at } ?: return@mapNotNull null
  if (nowSeconds - latest.at > routine.catchUpMinutes * 60) null else routine to latest.copy(missed = latest.missed + come.size - 1)
}

/** When the next slot of any routine comes after [nowSeconds], in epoch seconds, or null when none does. */
fun nextSlotAt(plan: Plan, nowSeconds: Long, done: Set<String>): Long? =
  plan.routines.flatMap { r -> r.slots.filter { it.at > nowSeconds && slotKey(r, it) !in done }.map { it.at } }.minOrNull()

/** The remembered slots still worth remembering: the ones the plan still has. */
fun keptDone(plan: Plan, done: Set<String>): Set<String> {
  val known = plan.routines.flatMap { r -> r.slots.map { slotKey(r, it) } }.toSet()
  return done.filter { it in known }.toSet()
}

// --- what the phone hears ---------------------------------------------------------------------------------------------

enum class Way { Start, End }

/**
 * Whether [heard] is what [trigger] (one of a plan routine's `when`, the server's shape) waits for: [Way.Start] when it
 * starts the routine, [Way.End] when it ends a held trigger's state, null when it is not this trigger's. The phone's copy
 * of the server's `fits` (wake/watch.py), over every kind the phone notices; a notification's words are read here, on the
 * phone, whatever may reach the server.
 */
fun wayOf(trigger: JsonObject, heard: Heard): Way? {
  val kind = trigger.str("kind")
  val match = trigger.obj("match") ?: JsonObject(emptyMap())
  val held = trigger.flag("while")
  val edge = trigger.str("edge")
  fun lasting(begins: Boolean, default: String, happened: String): Way? = when {
    held -> if (begins) Way.Start else Way.End
    (edge ?: default) == happened -> Way.Start
    else -> null
  }
  return when (heard) {
    is Heard.Place -> {
      if (kind != "place" || trigger.str("place_id") == null || trigger.str("place_id") != heard.id) return null
      lasting(heard.arrived, "arrive", if (heard.arrived) "arrive" else "leave")
    }
    is Heard.Charging -> {
      if (kind != "phone" || match.str("state") != "charging") return null
      lasting(heard.on, "start", if (heard.on) "start" else "end")
    }
    Heard.Unlock -> if (kind == "phone" && match.str("state") == "unlock") Way.Start else null
    is Heard.Wifi -> {
      if (kind != "phone" || match.str("wifi") == null || fold(match.str("wifi")) != fold(heard.name)) return null
      lasting(heard.joined, "start", if (heard.joined) "start" else "end")
    }
    is Heard.Bluetooth -> {
      if (kind != "phone" || match.str("bluetooth") == null || fold(match.str("bluetooth")) != fold(heard.name)) return null
      lasting(heard.connected, "start", if (heard.connected) "start" else "end")
    }
    is Heard.Notice -> {
      if (kind != "notification") return null
      val app = fold(match.str("app"))
      if (app.isEmpty() || app !in setOf(fold(heard.app), fold(heard.label))) return null
      val words = fold(match.str("contains"))
      if (words.isNotEmpty() && words !in fold("${heard.title.orEmpty()}\n${heard.text.orEmpty()}")) return null
      Way.Start
    }
  }
}

/** The wake's event name for [heard], as the server names it (wake/watch.py, event_of). */
fun eventOf(heard: Heard): String = when (heard) {
  is Heard.Place -> if (heard.arrived) "place.arrive" else "place.leave"
  is Heard.Charging -> if (heard.on) "phone.start" else "phone.end"
  Heard.Unlock -> "phone.start"
  is Heard.Wifi -> if (heard.joined) "phone.start" else "phone.end"
  is Heard.Bluetooth -> if (heard.connected) "phone.start" else "phone.end"
  is Heard.Notice -> if (heard.title != null || heard.text != null) "phone_notification.text" else "phone_notification"
}

/** What [heard] gives a step (`{{trigger.<field>}}`), as the server's `detail_of` does; a notification's words clipped at [textMax]. */
fun detailOf(heard: Heard, trigger: JsonObject, textMax: Int): Map<String, String> = when (heard) {
  is Heard.Place -> mapOf("place" to (trigger.str("place_name") ?: heard.id), "edge" to if (heard.arrived) "arrive" else "leave")
  is Heard.Charging -> mapOf("state" to "charging", "edge" to if (heard.on) "start" else "end")
  Heard.Unlock -> mapOf("state" to "unlock", "edge" to "start")
  is Heard.Wifi -> mapOf("wifi" to heard.name, "edge" to if (heard.joined) "start" else "end")
  is Heard.Bluetooth -> mapOf("bluetooth" to heard.name, "edge" to if (heard.connected) "start" else "end")
  is Heard.Notice -> buildMap {
    put("app", heard.app)
    put("label", heard.label)
    heard.title?.takeIf { it.isNotBlank() }?.let { put("title", it.take(textMax)) }
    heard.text?.takeIf { it.isNotBlank() }?.let { put("text", it.take(textMax)) }
  }
}

// --- checks -----------------------------------------------------------------------------------------------------------

/** What the phone knows when it reads a fact: the day facts the plan worked out, its clock in the plan's zone, and whether the routine ran today. */
data class FactContext(val days: Map<String, JsonElement>, val today: LocalDate, val now: LocalTime, val ranToday: Boolean)

/**
 * A fact's fields as the phone reads it alone, or null when it cannot be read: `day` from the plan (today or tomorrow),
 * `time` from the clock, `ran` from the runs. Any other fact is the server's; a plan never asks for one.
 */
fun factOf(fact: String, args: JsonObject?, context: FactContext): Map<String, JsonElement>? = when (fact) {
  "day" -> {
    val day = if (args?.str("day") == "tomorrow") context.today.plusDays(1) else context.today
    (context.days[day.toString()] as? JsonObject)?.takeIf { it.isNotEmpty() }
  }
  "time" -> mapOf("now" to JsonPrimitive("%02d:%02d".format(context.now.hour, context.now.minute)))
  "ran" -> mapOf("today" to JsonPrimitive(context.ranToday))
  else -> null
}

private const val CLOCK_CHARS = 5

/** A number, or a time HH:MM as minutes, or null: the server's `_comparable`. */
fun comparable(value: JsonElement?): Double? {
  val p = value as? JsonPrimitive ?: return null
  if (p is JsonNull || p.booleanOrNull != null && !p.isString) return null
  if (!p.isString) return p.doubleOrNull
  val text = p.content
  if (text.length == CLOCK_CHARS && text[2] == ':' && text.substring(0, 2).all { it.isDigit() } && text.substring(3).all { it.isDigit() }) {
    return text.substring(0, 2).toDouble() * 60 + text.substring(3).toDouble()
  }
  return text.toDoubleOrNull()
}

private fun same(a: JsonElement?, b: JsonElement?): Boolean {
  val x = comparable(a)
  val y = comparable(b)
  if (x != null && y != null) return x == y
  val pa = a as? JsonPrimitive
  val pb = b as? JsonPrimitive
  if (pa != null && pb != null && pa.isString && pb.isString) return pa.content.trim().lowercase() == pb.content.trim().lowercase()
  return a == b
}

/** Whether a fact's [actual] value passes [op] against [value]: the server's `guard_holds`, over every operator. */
fun guardHolds(actual: JsonElement?, op: String, value: JsonElement?): Boolean {
  when (op) {
    "eq" -> return same(actual, value)
    "ne" -> return !same(actual, value)
    "in" -> return (value as? JsonArray).orEmpty().any { same(actual, it) }
    "has" -> return (actual as? JsonArray)?.any { same(it, value) } == true
  }
  val a = comparable(actual)
  if (op == "between") {
    val pair = value as? JsonArray ?: return false
    if (pair.size != 2) return false
    val low = comparable(pair[0])
    val high = comparable(pair[1])
    if (a == null || low == null || high == null) return false
    return if (low <= high) a in low..high else a >= low || a <= high
  }
  val b = comparable(value)
  if (a == null || b == null) return false
  return when (op) {
    "gte" -> a >= b
    "lte" -> a <= b
    else -> false
  }
}

/** What the checks said: `holds`, `held` or `unknown` (the facts not read), each check with its value, and the facts read. */
data class Checked(val state: String, val unknown: List<String> = emptyList(), val read: List<String> = emptyList(), val seen: List<JsonObject> = emptyList())

/**
 * Whether [onlyIf] (`{"all": [...]}` or `{"any": [...]}`) holds, reading each fact once through [read] (null when it cannot
 * be read). The server's `evaluate`: with `all`, one check that does not hold holds the routine back whatever could not be
 * read; otherwise any fact not read makes it unknown. With `any`, one that holds is enough.
 */
fun evaluate(onlyIf: JsonObject?, read: (String, JsonObject?) -> Map<String, JsonElement>?): Checked {
  if (onlyIf == null) return Checked("holds")
  val all = onlyIf["all"] as? JsonArray
  val guards = (all ?: onlyIf["any"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
  val values = mutableMapOf<String, Map<String, JsonElement>?>()
  val results = mutableListOf<Boolean?>()
  val seen = mutableListOf<JsonObject>()
  for (guard in guards) {
    val fact = guard.str("fact").orEmpty()
    val field = guard.str("field").orEmpty()
    val args = guard.obj("args")
    val key = "$fact:$args"
    if (key !in values) values[key] = read(fact, args)
    val got = values[key]
    val actual = got?.get(field)
    if (got == null || actual == null || actual is JsonNull) {
      results.add(null)
      seen += JsonObject(mapOf("fact" to JsonPrimitive(fact), "field" to JsonPrimitive(field), "value" to JsonNull, "holds" to JsonNull))
      continue
    }
    val ok = guardHolds(actual, guard.str("op").orEmpty(), guard["value"])
    results += ok
    seen += JsonObject(mapOf("fact" to JsonPrimitive(fact), "field" to JsonPrimitive(field), "value" to actual, "holds" to JsonPrimitive(ok)))
  }
  val facts = guards.map { it.str("fact").orEmpty() }
  val unknown = facts.filterIndexed { i, _ -> results[i] == null }.distinct()
  val readOk = facts.filterIndexed { i, f -> results[i] != null && f !in unknown }.distinct()
  return if (all != null) {
    when {
      false in results -> Checked("held", unknown, readOk, seen)
      unknown.isNotEmpty() -> Checked("unknown", unknown, readOk, seen)
      else -> Checked("holds", emptyList(), readOk, seen)
    }
  } else {
    when {
      true in results -> Checked("holds", unknown, readOk, seen)
      unknown.isNotEmpty() -> Checked("unknown", unknown, readOk, seen)
      else -> Checked("held", emptyList(), readOk, seen)
    }
  }
}

/** Whether [time] falls in the quiet hours "HH:MM-HH:MM", which may cross midnight: the server's `quiet`. */
fun inQuiet(time: LocalTime, hours: String?): Boolean {
  val parts = hours?.split("-")?.takeIf { it.size == 2 } ?: return false
  val start = runCatching { LocalTime.parse(parts[0]) }.getOrNull() ?: return false
  val end = runCatching { LocalTime.parse(parts[1]) }.getOrNull() ?: return false
  val at = time.withSecond(0).withNano(0)
  if (start == end) return false
  return if (start < end) at >= start && at < end else at >= start || at < end
}

// --- values in a step's texts -----------------------------------------------------------------------------------------

private val TEMPLATE = Regex("""\{\{\s*([^{}]*?)\s*\}\}""")
private val TRIGGER_FIELD = Regex("""^trigger\.([a-z][a-z0-9_]{0,31})$""")
private val READ_FIELD = Regex("""^read\.([a-z][a-z0-9_]{0,31})\.([a-z][a-z0-9_]{0,31})$""")

/** A fact's value as it goes into a step's text: the server's `shown_value` for the facts the phone reads (no units). */
fun shownValue(value: JsonElement?): String {
  val p = value as? JsonPrimitive ?: return (value as? JsonArray)?.joinToString(", ") { shownValue(it) } ?: ""
  if (p is JsonNull) return ""
  if (!p.isString) {
    p.booleanOrNull?.let { return if (it) "true" else "false" }
    p.longOrNull?.let { return it.toString() }
    p.doubleOrNull?.let { d -> return if (d == Math.floor(d) && !d.isInfinite()) d.toLong().toString() else d.toString() }
  }
  return p.content
}

/**
 * The values `{{trigger.*}}` and `{{read.*}}` stand for in a run: what started it, and what its read steps kept. A value a
 * step names that is not there takes the step's [default] (the server's `_values`).
 */
fun valuesOf(trigger: Map<String, String>, reads: Map<String, Map<String, JsonElement>>): Map<String, String> = buildMap {
  trigger.forEach { (k, v) -> put("trigger.$k", v) }
  reads.forEach { (name, fields) -> fields.forEach { (field, value) -> if (value !is JsonNull) put("read.$name.$field", shownValue(value)) } }
}

/** [text] with its templates filled: the wake's time, each trigger and read value by its whole name, [default] for one not there. */
fun fill(text: String, wakeTime: String, values: Map<String, String>, default: String = ""): String = TEMPLATE.replace(text) { found ->
  val name = found.groupValues[1]
  when {
    name == "wake.time" -> wakeTime
    TRIGGER_FIELD.matches(name) || READ_FIELD.matches(name) -> values[name] ?: default
    else -> found.value
  }
}

/** Every string in [element] filled ([fill]); the rest as it is. */
fun fillAll(element: JsonElement, wakeTime: String, values: Map<String, String>, default: String = ""): JsonElement = when (element) {
  is JsonObject -> JsonObject(element.mapValues { fillAll(it.value, wakeTime, values, default) })
  is JsonArray -> JsonArray(element.map { fillAll(it, wakeTime, values, default) })
  is JsonPrimitive -> if (element.isString) JsonPrimitive(fill(element.content, wakeTime, values, default)) else element
}

/** A plan step of kind `phone` as the step the phone does ([phoneStepOf]), its texts filled, under [id]. */
fun phoneStepFrom(step: JsonObject, id: String, wakeTime: String, values: Map<String, String>): PhoneStep? {
  val default = fill(step.str("default").orEmpty(), wakeTime, emptyMap())
  val args = fillAll(step.obj("args") ?: JsonObject(emptyMap()), wakeTime, values, default)
  return phoneStepOf(JsonObject(mapOf("id" to JsonPrimitive(id), "action" to (step["action"] ?: JsonNull), "args" to args)))
}

// --- read back --------------------------------------------------------------------------------------------------------

/** Whether what the phone read back after [step] is what it asked for: the server's `as_asked`, over every action. */
fun asAsked(step: PhoneStep, answer: JsonObject): Boolean {
  if ((answer["done"] as? JsonPrimitive)?.booleanOrNull != true) return false
  val read = answer.obj("read") ?: return false
  val value = read["value"] as? JsonPrimitive
  return when (step) {
    is PhoneStep.Dnd -> value?.contentOrNull?.let { it in DND_FILTERS && (it != "all") == step.on } == true
    is PhoneStep.Ringer -> value?.contentOrNull == step.mode
    is PhoneStep.Volume -> {
      val max = (read["max"] as? JsonPrimitive)?.intOrNull ?: return false
      max > 0 && value?.intOrNull == indexOf(step.level, max)
    }
    is PhoneStep.Notice -> (read["posted"] as? JsonPrimitive)?.booleanOrNull == true
    is PhoneStep.Ring -> (read["ringing"] as? JsonPrimitive)?.booleanOrNull == true
    is PhoneStep.Speak -> (read["spoken"] as? JsonPrimitive)?.booleanOrNull == true
    is PhoneStep.Restore -> (read["left"] as? JsonPrimitive)?.booleanOrNull == true || value == step.to
  }
}

// --- "Al terminar" ----------------------------------------------------------------------------------------------------

/** The setting a step changes, as "Al terminar" names it ("dnd", "ringer", "volume.alarm"), or null. */
fun settingOf(step: PhoneStep): String? = when (step) {
  is PhoneStep.Dnd -> "dnd"
  is PhoneStep.Ringer -> "ringer"
  is PhoneStep.Volume -> "volume.${step.stream}"
  else -> null
}

/** A setting routines changed while their trigger lasts: what it was before the first, what Medra last set, who holds it. */
@Serializable
data class Hold(val before: JsonPrimitive, @SerialName("set_to") val setTo: JsonPrimitive, val holders: List<String>)

/** Put [setting] back to [to], only while it still reads [unless] (what Medra set). */
data class RestoreItem(val setting: String, val to: JsonPrimitive, val unless: JsonPrimitive)

/** [holds] after [routine] changed [setting] from [before] to [setTo]: a setting already held keeps its first [before]. */
fun hold(holds: Map<String, Hold>, setting: String, routine: String, before: JsonPrimitive, setTo: JsonPrimitive): Map<String, Hold> {
  val old = holds[setting] ?: return holds + (setting to Hold(before, setTo, listOf(routine)))
  val holders = if (routine in old.holders) old.holders else old.holders + routine
  return holds + (setting to Hold(old.before, setTo, holders))
}

/**
 * The one rule for every phone setting when [routine]'s held trigger ends, the server's `restore_plan`: the holds left, and
 * what goes back. A setting another routine still holds stays; the last one to end puts it back to the value before the first.
 */
fun restorePlan(holds: Map<String, Hold>, routine: String): Pair<Map<String, Hold>, List<RestoreItem>> {
  val left = LinkedHashMap<String, Hold>()
  val back = mutableListOf<RestoreItem>()
  for ((setting, held) in holds) {
    if (routine !in held.holders) { left[setting] = held; continue }
    val others = held.holders - routine
    if (others.isNotEmpty()) left[setting] = held.copy(holders = others) else back += RestoreItem(setting, held.before, held.setTo)
  }
  return left to back
}

// --- the run sent back ------------------------------------------------------------------------------------------------

/** One step of a run as the phone sends it back: its line in the person's words, how it ended and why not. */
data class RanStep(val line: String, val status: String, val error: String? = null)

/** A run the phone did, as `POST /routines/phone-runs` takes it; a notification's words go only when the plan lets text go. */
fun runReport(
  id: String,
  routine: PlanRoutine,
  atMillis: Long,
  endedMillis: Long?,
  trigger: JsonObject,
  outcome: String,
  reason: String? = null,
  steps: List<RanStep> = emptyList(),
  checked: Checked? = null,
  textAllowed: Boolean = false,
  zone: ZoneId = ZoneOffset.UTC,
): JsonObject {
  val detail = (trigger.obj("detail") ?: JsonObject(emptyMap())).let { d -> if (textAllowed) d else JsonObject(d - "title" - "text") }
  fun iso(millis: Long) = Instant.ofEpochMilli(millis).atZone(zone).toOffsetDateTime().withNano(0).toString()
  return JsonObject(buildMap<String, JsonElement> {
    put("id", JsonPrimitive(id))
    put("routine", JsonPrimitive(routine.id))
    put("version", JsonPrimitive(routine.version))
    put("at", JsonPrimitive(iso(atMillis)))
    endedMillis?.let { put("ended", JsonPrimitive(iso(it))) }
    put("trigger", JsonObject(trigger + ("detail" to detail)))
    put("outcome", JsonPrimitive(outcome))
    reason?.let { put("reason", JsonPrimitive(it.take(200))) }
    put("steps", JsonArray(steps.map { s -> JsonObject(buildMap<String, JsonElement> { put("line", JsonPrimitive(s.line)); put("status", JsonPrimitive(s.status)); s.error?.let { put("error", JsonPrimitive(it)) } }) }))
    checked?.let {
      put("guards", JsonArray(it.seen))
      put("unknown", JsonArray(it.unknown.map { fact -> JsonPrimitive(fact) }))
      put("read", JsonArray(it.read.map { fact -> JsonPrimitive(fact) }))
    }
  })
}

/** The trigger a slot's run is logged with, as the server's tick logs one. */
fun slotTrigger(slot: PlanSlot): JsonObject = JsonObject(buildMap<String, JsonElement> {
  put("kind", JsonPrimitive("time"))
  put("slot", JsonPrimitive(slot.slot))
  put("missed", JsonPrimitive(slot.missed))
  if (slot.by != "time") put("by", JsonPrimitive(slot.by))
  put("detail", JsonObject(slot.detail.mapValues { JsonPrimitive(it.value) }))
})

/** The trigger a heard change's run is logged with. */
fun heardTrigger(heard: Heard, detail: Map<String, String>): JsonObject =
  JsonObject(mapOf("kind" to JsonPrimitive("event"), "event" to JsonPrimitive(eventOf(heard)), "detail" to JsonObject(detail.mapValues { JsonPrimitive(it.value) })))

/** Whether the routine ran today: by the server (its last run's day) or on this phone ([localDays], the days it ran here). */
fun ranToday(routine: PlanRoutine, today: LocalDate, localDays: Set<String>): Boolean = routine.ranOn == today.toString() || today.toString() in localDays

/** Whether [routine] has ended by its last day ("Hasta el") on [today]. */
fun pastUntil(routine: PlanRoutine, today: LocalDate): Boolean = routine.until?.let { runCatching { today > LocalDate.parse(it) }.getOrDefault(false) } == true
