package dev.medra.app.ui.agents

import dev.medra.app.data.LastRun
import dev.medra.app.data.PlanRow
import dev.medra.app.data.PlanValue
import dev.medra.app.data.Routine
import dev.medra.app.data.RoutinesClient
import dev.medra.app.data.StepRecord
import dev.medra.app.data.StepRun
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.encodeToJsonElement
import java.time.LocalDate

/**
 * [element] with [new] at [path] inside it, everything else as it was. A path that does not lead through objects is
 * left alone (null): the server's plan only names paths in the routine's own JSON.
 */
fun setAt(element: JsonElement?, path: List<String>, new: JsonElement): JsonElement? {
  if (path.isEmpty()) return new
  val node = (element as? JsonObject) ?: if (element == null || element is JsonNull) JsonObject(emptyMap()) else return null
  val inner = setAt(node[path.first()], path.drop(1), new) ?: return null
  return JsonObject(node + (path.first() to inner))
}

/**
 * The body of the routine's own update that sets one value of the plan card ([value] of [row]) to [new] and changes
 * nothing else: the whole list of steps (or the fallback) with that one step changed, or the model turn's `prepare`. Every
 * kind of row goes through here. Null when the row is not in the routine as the phone has it.
 */
fun valueBody(routine: Routine, row: PlanRow, value: PlanValue, new: JsonElement): String? =
  when (row.phase) {
    "model" -> {
      // The model row's paths start at the routine: ["prepare", "at_offset_min"].
      val field = value.path.firstOrNull() ?: return null
      val current = if (field == "prepare") routine.prepare else null
      val changed = setAt(current, value.path.drop(1), new) ?: return null
      JsonObject(mapOf(field to changed)).toString()
    }
    "steps", "fallback" -> {
      val list = if (row.phase == "steps") routine.steps else routine.fallback
      if (row.index !in list.indices) return null
      val changed = setAt(list[row.index], value.path, new) ?: return null
      JsonObject(mapOf(row.phase to JsonArray(list.mapIndexed { i, s -> if (i == row.index) changed else s }))).toString()
    }
    else -> null
  }

/** The body that moves a day or weekdays schedule to [at] and keeps its kind. Null for any other schedule. */
fun hourBody(routine: Routine, at: String): String? {
  val s = routine.schedule?.takeIf { it.kind == "day" || it.kind == "weekdays" } ?: return null
  return JsonObject(mapOf("schedule" to RoutinesClient.json.encodeToJsonElement(s.copy(at = at)))).toString()
}

/** The value at [path] of the row at [phase] and [index], as the server's plan has it now: what a change is read back from. */
fun valueAt(routine: Routine?, phase: String, index: Int, path: List<String>): JsonElement? =
  routine?.plan?.rows?.firstOrNull { it.phase == phase && it.index == index }?.values?.firstOrNull { it.path == path }?.value

/** Whether a value read back is the one sent: numbers as numbers (120 and 120.0 are the same), anything else as it is. */
fun sameValue(a: JsonElement?, b: JsonElement?): Boolean {
  val x = (a as? JsonPrimitive)?.doubleOrNull
  val y = (b as? JsonPrimitive)?.doubleOrNull
  if (x != null && y != null) return x == y
  return a == b
}

/** The number a value holds, or null. */
fun numberOf(value: JsonElement?): Double? = (value as? JsonPrimitive)?.doubleOrNull

/** The text a value holds (an entity), or "". */
fun textOf(value: JsonElement?): String = (value as? JsonPrimitive)?.contentOrNull.orEmpty()

/**
 * How far one tap moves a value of [unit] that is now [now]: seconds by the minute from a minute up, by five below it;
 * minutes by five; any other number by one.
 */
fun stepOf(unit: String, now: Double): Double =
  when (unit) {
    "seconds" -> if (now >= 60) 60.0 else 5.0
    "minutes" -> 5.0
    else -> 1.0
  }

/** [now] moved [by] taps, never below zero, as the JSON number the server keeps (whole numbers without a point). */
fun stepped(unit: String, now: Double, by: Int): JsonPrimitive {
  val next = (now + by * stepOf(unit, now)).coerceAtLeast(0.0)
  return if (next == Math.floor(next)) JsonPrimitive(next.toLong()) else JsonPrimitive(next)
}

/** A wait or a number as the card says it: "10 min", "45 s", "30 min" for minutes, the number for anything else. */
data class Amount(val number: String, val unit: AmountUnit)

enum class AmountUnit { Minutes, Seconds, Plain }

fun amountOf(unit: String, value: JsonElement?): Amount {
  val n = numberOf(value) ?: return Amount(textOf(value), AmountUnit.Plain)
  fun plain(x: Double) = if (x == Math.floor(x)) x.toLong().toString() else x.toString()
  return when (unit) {
    "seconds" -> if (n >= 60 && n % 60 == 0.0) Amount(plain(n / 60), AmountUnit.Minutes) else Amount(plain(n), AmountUnit.Seconds)
    "minutes" -> Amount(plain(n), AmountUnit.Minutes)
    else -> Amount(plain(n), AmountUnit.Plain)
  }
}

/** The routine's one line after it runs: when (today, yesterday...), and whether it went well or which step failed. */
data class RunLine(val day: DayTime?, val outcome: RunOutcome, val failed: String?)

enum class RunOutcome { Ok, Failed, Running }

fun runLine(last: LastRun?, today: LocalDate): RunLine? {
  last?.state ?: return null
  val outcome = when (last.state) {
    "done" -> RunOutcome.Ok
    "running" -> RunOutcome.Running
    else -> RunOutcome.Failed
  }
  return RunLine(dayTime(last.at, today), outcome, last.failed)
}

/** How one step of a run ended, for the timeline: it worked, it failed, it did not run, or it is still going. */
enum class StepOutcome { Ok, Failed, Skipped, Running }

fun stepOutcome(step: StepRecord): StepOutcome =
  when (step.status) {
    "done" -> StepOutcome.Ok
    "failed", "interrupted" -> StepOutcome.Failed
    "running" -> StepOutcome.Running
    else -> StepOutcome.Skipped
  }

/** The words "Ver qué pasó" sends with the run: one per step, filled by the screen from its strings. */
interface RunWords {
  fun step(record: StepRecord, outcome: StepOutcome): String

  fun ask(name: String, steps: List<String>): String
}

/** What the person sends an agent to have the run explained: the routine's name and one line per step of [run]. */
fun runQuestion(name: String, run: StepRun, words: RunWords): String = words.ask(name, run.steps.map { words.step(it, stepOutcome(it)) })
