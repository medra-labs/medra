package dev.medra.app.ui.render.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppPieceMathTest {
  @Test
  fun aMonthStartsOnItsWeekdayInRowsOfSeven() {
    val cells = monthCells(first = 2, days = 31)
    assertEquals(listOf(-1, -1, 0, 1, 2, 3, 4), cells.first())
    assertTrue(cells.all { it.size == 7 })
    assertEquals(30, cells.flatten().max())
    assertEquals(5, cells.size)
  }

  @Test
  fun theBellFadesAndStaysQuiet() {
    val samples = bellSamples(rate = 8000, seconds = 2.0, volume = 0.5)
    assertEquals(16000, samples.size)
    val early = samples.copyOfRange(100, 900).maxOf { kotlin.math.abs(it.toInt()) }
    val late = samples.copyOfRange(15000, 15800).maxOf { kotlin.math.abs(it.toInt()) }
    assertTrue(early > late * 4)
    assertTrue(samples.maxOf { kotlin.math.abs(it.toInt()) } <= Short.MAX_VALUE / 2 + 1)
  }
}
