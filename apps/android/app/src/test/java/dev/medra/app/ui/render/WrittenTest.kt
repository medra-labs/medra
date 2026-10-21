package dev.medra.app.ui.render

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

/** A figure the piece writes follows how the model wrote the value beside it, and groups thousands of four digits too. */
class WrittenTest {
  private val es = Locale.forLanguageTag("es-ES")
  private val en = Locale.US

  @Test
  fun aGoalIsWrittenAsTheValueBesideIt() {
    assertEquals("1.100 €", writeWithUnit(1100.0, "€", "1.240 €", en))
    assertEquals("8 h", writeWithUnit(8.0, "h", "6.9 h", es))
    assertEquals("71,5 kg", writeWithUnit(71.5, "kg", "71,5 kg", en))
    assertEquals("1,100", writeFigure(1100.0, "1,240", es))
  }

  @Test
  fun fourDigitsAreGroupedToo() {
    assertEquals("5.800", writeFigure(5800.0, "7.814", en))
    assertEquals("9.100", writeFigure(9100.0, "", es))
    assertEquals("9,100", writeFigure(9100.0, "", en))
    assertEquals("139.820", writeFigure(139820.0, "", es))
  }

  @Test
  fun decimalsStopAtTwoAndTrailingZerosGo() {
    assertEquals("7,8", writeFigure(7.8, "", es))
    assertEquals("0,33", writeFigure(1.0 / 3, "", es))
    assertEquals("8", writeFigure(8.0, "6.9", es))
    assertEquals("-3", writeFigure(-3.0, "", es))
  }

  @Test
  fun theUnitIsWhatFollowsTheFigure() {
    assertEquals("h", valueUnit("6.9 h"))
    assertEquals("pasos", valueUnit("9.100 pasos"))
    assertEquals("%", valueUnit("73 %"))
    assertEquals("", valueUnit("55"))
  }
}
