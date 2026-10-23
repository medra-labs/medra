package dev.medra.app.ui.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Every way a data piece's value and top can arrive, finished or still streaming in, and the share of the bar it fills. */
class DataShareTest {
  private val nan = Double.NaN
  private val inf = Double.POSITIVE_INFINITY

  @Test
  fun everyValueAndTopGivesAShareFromZeroToOne() {
    val table: List<Triple<Double?, Double?, Float>> = listOf(
      Triple(5.0, 10.0, 0.5f),
      Triple(10.0, 10.0, 1f),
      Triple(15.0, 10.0, 1f), // over the top: full
      Triple(-3.0, 10.0, 0f), // under zero: empty
      Triple(0.0, 0.0, 0f), // a top of 0 while streaming: 0 / 0 is NaN
      Triple(4.0, 0.0, 0f), // 4 / 0 is infinity
      Triple(4.0, -2.0, 0f), // a backwards top
      Triple(4.0, null, 0f), // no top yet
      Triple(null, 10.0, 0f), // no value yet
      Triple(null, null, 0f),
      Triple(nan, 10.0, 0f),
      Triple(4.0, nan, 0f),
      Triple(inf, 10.0, 0f),
      Triple(4.0, inf, 0f),
    )
    table.forEach { (value, of, expected) -> assertEquals("$value of $of", expected, share(value, of), 0f) }
  }

  @Test
  fun aFractionStaysBetweenZeroAndOne() {
    listOf(0.25 to 0.25f, 1.4 to 1f, -0.2 to 0f, nan to 0f, inf to 0f, null to 0f).forEach { (f, expected) ->
      assertEquals("$f", expected, share(f), 0f)
    }
  }

  @Test
  fun aPointBetweenTwoEndsIsZeroWhenTheSpanIsEmpty() {
    assertEquals(0.5f, shareBetween(30.0, 0.0, 60.0), 0f)
    assertEquals(0f, shareBetween(30.0, 60.0, 60.0), 0f)
    assertEquals(0f, shareBetween(30.0, 60.0, 0.0), 0f)
  }

  @Test
  fun aSeriesTopIsItsMaxOrItsLargestValueAndNeverZero() {
    assertEquals(20.0, seriesTop(listOf(1.0, 2.0), 20.0)!!, 0.0)
    assertEquals(2.0, seriesTop(listOf(1.0, 2.0), null)!!, 0.0)
    assertEquals(2.0, seriesTop(listOf(1.0, 2.0), 0.0)!!, 0.0)
    assertEquals(2.0, seriesTop(listOf(1.0, nan, 2.0), nan)!!, 0.0)
    assertNull(seriesTop(listOf(0.0, 0.0), null))
    assertNull(seriesTop(emptyList(), null))
    assertNull(seriesTop(listOf(nan), 0.0))
  }
}
