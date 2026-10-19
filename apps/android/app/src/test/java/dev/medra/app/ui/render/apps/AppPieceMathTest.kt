package dev.medra.app.ui.render.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppPieceMathTest {
  @Test
  fun aBreathGoesInHoldsOutAndRests() {
    assertEquals(BreathPhase.In, breathAt(1.0, 4.0, 2.0, 6.0, 1.0)!!.phase)
    assertEquals(BreathPhase.Hold, breathAt(5.0, 4.0, 2.0, 6.0, 1.0)!!.phase)
    assertEquals(BreathPhase.Out, breathAt(7.0, 4.0, 2.0, 6.0, 1.0)!!.phase)
    assertEquals(BreathPhase.Rest, breathAt(12.5, 4.0, 2.0, 6.0, 1.0)!!.phase)
    // The cycle starts again: 13 s is the start of the next breath in.
    assertEquals(BreathPhase.In, breathAt(13.2, 4.0, 2.0, 6.0, 1.0)!!.phase)
  }

  @Test
  fun aPhaseWithNoLengthIsSkipped() {
    assertEquals(BreathPhase.Out, breathAt(4.5, 4.0, 0.0, 6.0, 0.0)!!.phase)
    assertNull(breathAt(3.0, 0.0, 0.0, 0.0, 0.0))
  }

  @Test
  fun theCircleGrowsBreathingInAndShrinksBreathingOut() {
    val start = breathAt(0.0, 4.0, 0.0, 4.0, 0.0, smallest = 0.5f)!!
    val full = breathAt(3.99, 4.0, 0.0, 4.0, 0.0, smallest = 0.5f)!!
    val out = breathAt(6.0, 4.0, 0.0, 4.0, 0.0, smallest = 0.5f)!!
    assertEquals(0.5f, start.scale, 0.01f)
    assertTrue(full.scale > 0.99f)
    assertEquals(0.75f, out.scale, 0.01f)
    assertEquals(4, start.secondsLeft)
  }

  @Test
  fun aClockAndALengthReadAsAPersonWritesThem() {
    assertEquals("4:05", clock(245))
    assertEquals("0:00", clock(-3))
    assertEquals("1:02:30", clock(3750))
    assertEquals("30 s", lengthLabel(30))
    assertEquals("5 min", lengthLabel(300))
    assertEquals("1:30", lengthLabel(90))
    assertEquals("1 h", lengthLabel(3600))
    assertEquals("1 h 30", lengthLabel(5400))
  }

  @Test
  fun aMonthStartsOnItsWeekdayInRowsOfSeven() {
    val cells = monthCells(first = 2, days = 31)
    assertEquals(listOf(-1, -1, 0, 1, 2, 3, 4), cells.first())
    assertTrue(cells.all { it.size == 7 })
    assertEquals(30, cells.flatten().max())
    assertEquals(5, cells.size)
  }

  @Test
  fun aFaceSmilesWithItsScore() {
    assertEquals(-1f, smile(0.0))
    assertEquals(0f, smile(0.5))
    assertEquals(1f, smile(1.0))
  }

  @Test
  fun aStepperKeepsToItsStepAndNeverGoesUnderZero() {
    assertEquals(62.5, stepped(60.0, 2.5, 1), 1e-9)
    assertEquals(60.0, stepped(61.0, 2.5, -1), 1e-9)
    assertEquals(0.0, stepped(1.0, 2.5, -1), 1e-9)
    assertEquals("62.5", figure(62.5))
    assertEquals("60", figure(60.0))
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
