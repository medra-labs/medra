package dev.medra.app.ui.render.apps

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin

/** Where a breath is: which phase, how far into it from 0 to 1, how many whole seconds are left of it, and how big the circle is. */
data class Breath(val phase: BreathPhase, val progress: Float, val secondsLeft: Int, val scale: Float)

enum class BreathPhase { In, Hold, Out, Rest }

/**
 * The breath at [elapsed] seconds into a session paced [inhale], [hold], [exhale] and [rest] seconds. The circle grows from
 * [smallest] to 1 while breathing in, stays full while holding, shrinks while breathing out and stays small while resting.
 * Null when there is no pace (no inhale and no exhale).
 */
fun breathAt(elapsed: Double, inhale: Double, hold: Double, exhale: Double, rest: Double, smallest: Float = 0.55f): Breath? {
  val parts = listOf(BreathPhase.In to inhale, BreathPhase.Hold to hold, BreathPhase.Out to exhale, BreathPhase.Rest to rest).filter { it.second > 0 }
  if (inhale <= 0 && exhale <= 0) return null
  val cycle = parts.sumOf { it.second }
  var t = ((elapsed % cycle) + cycle) % cycle
  for ((phase, length) in parts) {
    if (t < length) {
      val p = (t / length).toFloat()
      val eased = ((1 - kotlin.math.cos(PI * p)) / 2).toFloat()
      val scale = when (phase) {
        BreathPhase.In -> smallest + (1 - smallest) * eased
        BreathPhase.Hold -> 1f
        BreathPhase.Out -> 1 - (1 - smallest) * eased
        BreathPhase.Rest -> smallest
      }
      return Breath(phase, p, kotlin.math.ceil(length - t).toInt().coerceAtLeast(1), scale)
    }
    t -= length
  }
  return Breath(parts.last().first, 1f, 1, smallest)
}

/** A time left as the clock shows it: 4:05, or 1:02:30 past an hour. */
fun clock(seconds: Long): String {
  val s = max(0, seconds)
  val h = s / 3600
  val m = (s % 3600) / 60
  val r = s % 60
  return if (h > 0) "%d:%02d:%02d".format(h, m, r) else "%d:%02d".format(m, r)
}

/** A session length as a chip says it: "30 s", "5 min", "1 h 30". */
fun lengthLabel(seconds: Int, minuteWord: String = "min", secondWord: String = "s", hourWord: String = "h"): String =
  when {
    seconds < 60 -> "$seconds $secondWord"
    seconds % 60 != 0 -> "${seconds / 60}:${"%02d".format(seconds % 60)}"
    seconds < 3600 -> "${seconds / 60} $minuteWord"
    seconds % 3600 == 0 -> "${seconds / 3600} $hourWord"
    else -> "${seconds / 3600} $hourWord ${(seconds % 3600) / 60}"
  }

/**
 * The cells of a month grid: blanks before day 1 so it falls on its weekday ([first], 0 is Monday), then the days. Each cell
 * is the day's index or -1 for a blank, in rows of seven; the last row is padded with blanks.
 */
fun monthCells(first: Int, days: Int): List<List<Int>> {
  val cells = List(first.coerceIn(0, 6)) { -1 } + List(days) { it }
  val padded = cells + List((7 - cells.size % 7) % 7) { -1 }
  return padded.chunked(7)
}

/** How much a face smiles, from -1 (a frown) to 1 (a full smile), for a mood from 0 to 1. */
fun smile(score: Double): Float = (score.coerceIn(0.0, 1.0) * 2 - 1).toFloat()

/** The next value of a stepper: [value] moved by [step] times [direction], never under zero, kept to the step's grid. */
fun stepped(value: Double, step: Double, direction: Int): Double {
  val grid = value / step
  val n = if (direction > 0) Math.floor(grid + 1e-9) + 1 else Math.ceil(grid - 1e-9) - 1
  return max(0.0, Math.round(n * step * 1000) / 1000.0)
}

/** A figure without a needless ".0". */
fun figure(value: Double): String = if (value == Math.floor(value) && kotlin.math.abs(value) < 1e12) value.toLong().toString() else value.toString()

/**
 * A bell as 16-bit samples at [rate] Hz: a few partials of a struck bowl, each fading at its own rate, for [seconds]. Quiet at
 * [volume] (0 to 1), so it never startles.
 */
fun bellSamples(rate: Int = 22050, seconds: Double = 3.0, base: Double = 528.0, volume: Double = 0.5): ShortArray {
  val partials = listOf(1.0 to 1.0, 2.76 to 0.45, 5.40 to 0.22, 8.93 to 0.1)
  val n = (rate * seconds).toInt()
  val total = partials.sumOf { it.second }
  return ShortArray(n) { i ->
    val t = i.toDouble() / rate
    val attack = (t / 0.008).coerceAtMost(1.0)
    var v = 0.0
    partials.forEachIndexed { k, (ratio, amp) -> v += amp * sin(2 * PI * base * ratio * t) * exp(-t * (1.1 + k * 0.9)) }
    (v / total * attack * volume * Short.MAX_VALUE).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
  }
}
