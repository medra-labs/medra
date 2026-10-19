package dev.medra.app.ui.render.apps

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * The cells of a month grid: blanks before day 1 so it falls on its weekday ([first], 0 is Monday), then the days. Each cell
 * is the day's index or -1 for a blank, in rows of seven; the last row is padded with blanks.
 */
fun monthCells(first: Int, days: Int): List<List<Int>> {
  val cells = List(first.coerceIn(0, 6)) { -1 } + List(days) { it }
  val padded = cells + List((7 - cells.size % 7) % 7) { -1 }
  return padded.chunked(7)
}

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
