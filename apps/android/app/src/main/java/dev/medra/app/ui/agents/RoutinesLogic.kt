package dev.medra.app.ui.agents

import dev.medra.app.data.EventRule
import dev.medra.app.data.Routine
import dev.medra.app.data.RoutinesClient
import dev.medra.app.data.Schedule
import dev.medra.app.data.Wake
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.encodeToJsonElement
import java.time.LocalDate
import java.time.OffsetDateTime

/**
 * How a routine's schedule is chosen in its editor: none (events only), the three simple forms, or a cron expression.
 * Which of them are advanced the server says (`GET /routines/schedules`): those are written in the editor's Avanzado, where
 * a routine that has one keeps it, and are not choices under "Cuándo".
 */
enum class WhenKind(val key: String?) { None(null), Day("day"), Weekdays("weekdays"), Hours("hours"), Cron("cron") }

/** The forms of schedule offered as choices under "Cuándo", in order: every one the server does not call [advanced]. */
fun whenChoices(advanced: Set<String>): List<WhenKind> = WhenKind.entries.filter { it.key == null || it.key !in advanced }

/** The forms the server calls advanced, in order: they live in the editor's Avanzado. */
fun advancedChoices(advanced: Set<String>): List<WhenKind> = WhenKind.entries.filter { it.key != null && it.key in advanced }

/** The events a routine can listen to, as the server names them, with the one field each can be narrowed by. */
enum class WakeEvent(val key: String, val matchKey: String) {
  NoteWritten("note_written", "note"),
  AppEntry("app_entry", "app"),
  ConversationEnded("conversation_ended", "agent"),
  LiveAppRefreshed("live_app_refreshed", "app"),
  ;

  companion object {
    fun of(key: String?): WakeEvent? = entries.firstOrNull { it.key == key }
  }
}

/**
 * The one rule for which of a routine's event rules its editor can show and change: a kind it offers, narrowed by at most
 * that kind's one field and not routed. Any other rule (a `notification` or `visit_ended` rule, a routed one, one narrowed
 * by something the editor has no field for) is not shown as a switch and is kept as it is, so saving never drops it.
 */
fun editable(rule: EventRule): WakeEvent? =
  WakeEvent.of(rule.kind)?.takeIf { e -> !rule.routed && rule.match.keys.all { it == e.matchKey } }

/** What is wrong with a draft, said by the editor next to the field. */
enum class DraftProblem { NoName, NoPrompt, NothingWakes, BadTime, BadEvery, BadCron }

private val CLOCK = Regex("^([01]\\d|2[0-3]):[0-5]\\d$")

/**
 * A routine as its editor holds it while the person changes it. Every form of schedule keeps its own fields, so moving
 * between forms loses nothing. [events] holds the events it listens to, each with what narrows it ("" for any).
 */
data class RoutineDraft(
  val name: String = "",
  val prompt: String = "",
  val whenKind: WhenKind = WhenKind.Day,
  val at: String = "08:00",
  val every: Int = 2,
  val start: String = "08:00",
  val end: String = "20:00",
  val cron: String = "",
  val events: Map<WakeEvent, String> = emptyMap(),
  /** The routine's rules the editor cannot show ([editable]), sent back as they came. */
  val kept: List<EventRule> = emptyList(),
  /** The routine has fixed steps: they do its work, so a prompt is not needed. */
  val hasSteps: Boolean = false,
) {
  /**
   * The draft with [text] as its cron expression, written in Avanzado. A written expression is the schedule. Emptied, the
   * routine goes back to the first form with a time among [choices], since "Cuándo" has no choice that stands for cron.
   */
  fun withCron(text: String, choices: List<WhenKind>): RoutineDraft =
    copy(cron = text, whenKind = if (text.isNotBlank()) WhenKind.Cron else if (whenKind == WhenKind.Cron) (choices.firstOrNull { it.key != null && it != WhenKind.Cron } ?: WhenKind.Day) else whenKind)

  /** The schedule it stands for, or null for events only. */
  fun schedule(): Schedule? =
    when (whenKind) {
      WhenKind.None -> null
      WhenKind.Day, WhenKind.Weekdays -> Schedule(whenKind.key!!, at = at.trim())
      WhenKind.Hours -> Schedule("hours", every = every, start = start.trim(), end = end.trim())
      WhenKind.Cron -> Schedule("cron", cron = cron.trim())
    }

  fun rules(): List<EventRule> =
    WakeEvent.entries.mapNotNull { e -> events[e]?.let { match -> EventRule(e.key, if (match.isBlank()) emptyMap() else mapOf(e.matchKey to match.trim())) } } + kept

  /** What keeps it from being saved, in the order the fields come. Empty when it can be. */
  fun problems(): List<DraftProblem> = buildList {
    if (name.isBlank()) add(DraftProblem.NoName)
    if (prompt.isBlank() && !hasSteps) add(DraftProblem.NoPrompt)
    if (whenKind == WhenKind.None && events.isEmpty() && kept.isEmpty()) add(DraftProblem.NothingWakes)
    when (whenKind) {
      WhenKind.Day, WhenKind.Weekdays -> if (!CLOCK.matches(at.trim())) add(DraftProblem.BadTime)
      WhenKind.Hours -> {
        if (!CLOCK.matches(start.trim()) || !CLOCK.matches(end.trim()) || end.trim() < start.trim()) add(DraftProblem.BadTime)
        if (every !in 1..23) add(DraftProblem.BadEvery)
      }
      WhenKind.Cron -> if (cron.trim().split(Regex("\\s+")).size != 5) add(DraftProblem.BadCron)
      WhenKind.None -> Unit
    }
  }

  /** The body `POST /agents/{id}/routines` takes. A schedule that is not wanted is sent as null, so a change removes it. */
  fun body(): String =
    JsonObject(
      mapOf(
        "name" to JsonPrimitive(name.trim()),
        "prompt" to JsonPrimitive(prompt.trim()),
        "schedule" to (schedule()?.let { RoutinesClient.json.encodeToJsonElement(it) } ?: JsonNull),
        "events" to JsonArray(rules().map { RoutinesClient.json.encodeToJsonElement(it) }),
      ),
    ).toString()

  companion object {
    /** The draft of a routine that exists, with the defaults for the forms it does not use. */
    fun of(routine: Routine): RoutineDraft {
      val s = routine.schedule
      val base = RoutineDraft(name = routine.name, prompt = routine.prompt.orEmpty(), hasSteps = routine.steps.isNotEmpty())
      val withWhen =
        when (s?.kind) {
          null -> base.copy(whenKind = WhenKind.None)
          "day" -> base.copy(whenKind = WhenKind.Day, at = s.at ?: base.at)
          "weekdays" -> base.copy(whenKind = WhenKind.Weekdays, at = s.at ?: base.at)
          "hours" -> base.copy(whenKind = WhenKind.Hours, every = s.every ?: base.every, start = s.start ?: base.start, end = s.end ?: base.end)
          else -> base.copy(whenKind = WhenKind.Cron, cron = s.cron.orEmpty())
        }
      val events = routine.events.mapNotNull { r -> editable(r)?.let { it to (r.match[it.matchKey] ?: "") } }.toMap()
      return withWhen.copy(events = events, kept = routine.events.filter { editable(it) == null })
    }
  }
}

/** The body that pauses or resumes a routine and changes nothing else. */
fun pauseBody(paused: Boolean): String = JsonObject(mapOf("paused" to JsonPrimitive(paused))).toString()

/** A moment as a line says it: today, yesterday, tomorrow or another day, and the time of day. */
data class DayTime(val day: Day, val date: LocalDate, val time: String) {
  enum class Day { Today, Yesterday, Tomorrow, Other }
}

/** [at] as the server writes it ("2026-10-20T08:00+02:00", seconds optional), against [today]. Null when it cannot be read. */
fun dayTime(at: String?, today: LocalDate): DayTime? =
  at?.let {
    runCatching {
      val moment = OffsetDateTime.parse(it)
      val date = moment.toLocalDate()
      val day = when (date) {
        today -> DayTime.Day.Today
        today.minusDays(1) -> DayTime.Day.Yesterday
        today.plusDays(1) -> DayTime.Day.Tomorrow
        else -> DayTime.Day.Other
      }
      DayTime(day, date, "%02d:%02d".format(moment.hour, moment.minute))
    }.getOrNull()
  }
