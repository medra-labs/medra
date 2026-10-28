package dev.medra.app.ui.agents

import dev.medra.app.data.HomeEntity
import dev.medra.app.data.IdeaSlot
import dev.medra.app.data.RoutineIdea
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/**
 * The typed slots of a template, on the phone (services wake/templates.py, SLOT_TYPES). Each type is one row: which picker
 * it gets and the same check the server makes, so a slot says what is wrong before anything is sent. The server checks it
 * again when the routine is made.
 */
enum class SlotKind(val type: String) {
  Device("device"),
  Place("place"),
  App("app"),
  Contact("contact"),
  Calendar("calendar"),
  Wifi("wifi"),
  Bluetooth("bluetooth"),
  Time("time"),
  Minutes("minutes"),
  /** The app a routine fills: the home's Tu día (`home:day`), one of the person's filled apps by id, or a new one (`new:<name>`). */
  FilledApp("filled_app"),
  Text("text");

  companion object {
    fun of(type: String): SlotKind? = entries.firstOrNull { it.type == type }
  }
}

/** What is wrong with a slot's value: nothing chosen, not one of the person's, a shape it cannot have, too long, out of range. */
enum class SlotProblem { Missing, NotListed, Shape, TooLong, OutOfRange, Unknown }

private val ENTITY = Regex("^([a-z_]+)\\.[a-z0-9_]+$")
private val PACKAGE = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$")
private val CLOCK = Regex("^([01]\\d|2[0-3]):([0-5]\\d)$")

/** The most characters a value of each named type may have, as the server's check says. */
private val NAMED_MOST = mapOf(SlotKind.Place to 80, SlotKind.Contact to 200, SlotKind.Calendar to 80, SlotKind.Wifi to 32, SlotKind.Bluetooth to 80)

/** The one check of a slot's value, for every type; [listed] are the person's own when the phone knows them (places). */
fun slotProblem(slot: IdeaSlot, value: JsonElement?, listed: List<String>? = null): SlotProblem? {
  val kind = SlotKind.of(slot.type) ?: return SlotProblem.Unknown
  val text = (value as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
  val empty = value == null || value is JsonNull || (text != null && text.isBlank())
  if (empty) return if (slot.optional) null else SlotProblem.Missing
  return when (kind) {
    SlotKind.Device -> {
      val found = text?.let { ENTITY.matchEntire(it) } ?: return SlotProblem.Shape
      if (slot.domain.isNotEmpty() && found.groupValues[1] !in slot.domain) SlotProblem.Shape else null
    }
    SlotKind.App -> if (text == null || !PACKAGE.matches(text)) SlotProblem.Shape else null
    SlotKind.FilledApp -> if (text == null || text.isBlank() || '\n' in text) SlotProblem.Shape else null
    SlotKind.Time -> if (text == null || !CLOCK.matches(text)) SlotProblem.Shape else null
    SlotKind.Minutes -> {
      val p = value as? JsonPrimitive
      val n = p?.takeIf { !it.isString && it.booleanOrNull == null }?.intOrNull
      when {
        n == null || p.content.contains('.') -> SlotProblem.Shape
        n < (slot.min ?: 0) || n > (slot.max ?: 1440) -> SlotProblem.OutOfRange
        else -> null
      }
    }
    SlotKind.Text -> when {
      text == null -> SlotProblem.Shape
      text.length > (slot.maxChars ?: 500) -> SlotProblem.TooLong
      "\${" in text -> SlotProblem.Shape
      else -> null
    }
    else -> {
      val t = text?.trim() ?: return SlotProblem.Shape
      when {
        t.length > (NAMED_MOST[kind] ?: 80) -> SlotProblem.TooLong
        '\n' in t || "\${" in t || "{{" in t -> SlotProblem.Shape
        kind == SlotKind.Place && !listed.isNullOrEmpty() && listed.none { it.equals(t, ignoreCase = true) } -> SlotProblem.NotListed
        else -> null
      }
    }
  }
}

/** The values an idea starts with: each slot's default, as the server gives it in the person's language. */
/** Where a time slot with no default of its own starts: the stepper shows it, so it is the value, not an empty one. */
const val SLOT_TIME_START = "08:00"

/** Each slot's default; a time with none starts at [SLOT_TIME_START], the time its stepper shows. */
fun startValues(idea: RoutineIdea): Map<String, JsonElement> =
  idea.slots.mapNotNull { s ->
    s.default?.takeIf { it !is JsonNull }?.let { s.name to it }
      ?: (s.name to JsonPrimitive(SLOT_TIME_START)).takeIf { SlotKind.of(s.type) == SlotKind.Time }
  }.toMap()

/** The value of a filled-app slot that names the home's Tu día. */
const val HOME_DAY = "home:day"

/** The start of a filled-app slot's value that names a new app, made with the routine, by its name. */
const val NEW_FILLED = "new:"

/**
 * What a filled-app slot offers: the person's filled apps ([listed], by value and name, the home's Tu día already as
 * [HOME_DAY]), Tu día first when it is not made yet ([homeDay] names it), and the new app [chosen] names when it is one
 * ([newApp] says it: "Nueva: Tu semana").
 */
fun filledAppItems(listed: List<Pair<String, String>>, chosen: String, homeDay: String, newApp: (String) -> String): List<dev.medra.app.ui.components.PickerItem> {
  val items = listed.map { (value, name) -> dev.medra.app.ui.components.PickerItem(value, name) }.toMutableList()
  if (items.none { it.key == HOME_DAY }) items.add(0, dev.medra.app.ui.components.PickerItem(HOME_DAY, homeDay))
  if (chosen.startsWith(NEW_FILLED) && items.none { it.key == chosen }) items.add(dev.medra.app.ui.components.PickerItem(chosen, newApp(chosen.removePrefix(NEW_FILLED))))
  return items
}

/** What picking [picked] in a filled-app slot keeps: one of [items] as it is, and a name typed there as a new app. */
fun filledAppValue(picked: String, items: List<dev.medra.app.ui.components.PickerItem>): String =
  if (items.any { it.key == picked }) picked else NEW_FILLED + picked.trim()

/** Each slot's problem with [values], only for those that have one. */
fun slotProblems(idea: RoutineIdea, values: Map<String, JsonElement>, places: List<String>? = null): Map<String, SlotProblem> =
  idea.slots.mapNotNull { s -> slotProblem(s, values[s.name], places)?.let { s.name to it } }.toMap()

/** What `POST /routines/from-template` takes: the template and the values chosen, nothing empty. */
fun templateBody(idea: RoutineIdea, values: Map<String, JsonElement>): String =
  JsonObject(
    mapOf(
      "template" to JsonPrimitive(idea.id),
      "values" to JsonObject(values.filterKeys { k -> idea.slots.any { it.name == k } }.filterValues { it !is JsonNull && !(it is JsonPrimitive && it.isString && it.content.isBlank()) }),
    ),
  ).toString()

/** The devices a device slot offers: its kinds only, and what it measures when the slot says. */
fun devicesFor(slot: IdeaSlot, entities: List<HomeEntity>): List<HomeEntity> =
  entities.filter { (slot.domain.isEmpty() || it.domain in slot.domain) && (slot.deviceClass == null || it.deviceClass == slot.deviceClass) }

/** The groups of "Ideas de rutinas", in order: what works now, then what is one connection away, then the rest. */
data class IdeaGroups(val works: List<RoutineIdea>, val oneAway: List<RoutineIdea>, val more: List<RoutineIdea>)

/** An idea that cannot be read (its file is broken) is left out: there is nothing the person could do with it. */
fun ideaGroups(ideas: List<RoutineIdea>): IdeaGroups =
  IdeaGroups(ideas.filter { it.state == "works" }, ideas.filter { it.state == "one_away" }, ideas.filter { it.state == "more" })

/** An idea is made here when it has a template (a version); one with [RoutineIdea.opens] is set up where that says. */
fun madeHere(idea: RoutineIdea): Boolean = idea.version != null && idea.opens == null

/** Minutes moved one tap and kept inside the slot's range. */
fun minutesStepped(slot: IdeaSlot, now: Int, by: Int): Int = (now + by * (if ((slot.max ?: 1440) > 60) 5 else 1)).coerceIn(slot.min ?: 0, slot.max ?: 1440)
