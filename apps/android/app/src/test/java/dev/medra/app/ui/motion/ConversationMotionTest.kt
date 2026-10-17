package dev.medra.app.ui.motion

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationMotionTest {
  @Test fun wordsAreRunsWithoutSpaces() {
    val text = "Hello  big\nworld"
    assertEquals(listOf("Hello", "big", "world"), wordRanges(text).map { text.substring(it) })
    assertTrue(wordRanges("  ").isEmpty())
  }

  @Test fun aBurstOfWordsIsSpreadOut() {
    assertEquals(listOf(100L, 128L, 156L), wordStarts(listOf(100L, 100L, 100L), 28).toList())
  }

  @Test fun wordsThatArriveSlowlyAreNotHeldBack() {
    assertEquals(listOf(0L, 500L, 528L), wordStarts(listOf(0L, 500L, 500L), 28).toList())
  }

  @Test fun aWordFadesFromNothingToWhole() {
    assertEquals(0f, wordAlpha(99, 100, 350), 0f)
    assertEquals(0f, wordAlpha(100, 100, 350), 0f)
    assertEquals(1f, wordAlpha(450, 100, 350), 0f)
    assertTrue(wordAlpha(275, 100, 350) in 0.1f..0.99f)
    assertEquals(1f, wordAlpha(100, 100, 0), 0f)
  }

  @Test fun theClockKeepsArrivalsAndDropsWhatWasUnwritten() {
    val clock = WordClock()
    clock.see(2, 10)
    clock.see(3, 50)
    assertEquals(listOf(10L, 38L, 66L), clock.starts(28).toList())
    clock.see(1, 70)
    assertEquals(listOf(10L), clock.starts(28).toList())
  }

  @Test fun piecesStartOneStepApart() {
    val stagger = Stagger(90)
    assertEquals(0L, stagger.claim(1000))
    assertEquals(90L, stagger.claim(1000))
    assertEquals(180L, stagger.claim(1000))
  }

  @Test fun aPieceThatArrivesLateDoesNotWait() {
    val stagger = Stagger(90)
    stagger.claim(1000)
    assertEquals(0L, stagger.claim(5000))
  }

  @Test fun theWipeEdgeTravelsTheWholeHeightAndLeaves() {
    assertEquals(-64f to 0f, wipeEdges(0f, 200f, 64f))
    assertEquals(68f to 132f, wipeEdges(0.5f, 200f, 64f))
    assertEquals(200f to 264f, wipeEdges(1f, 200f, 64f))
    assertEquals(wipeEdges(1f, 200f, 64f), wipeEdges(3f, 200f, 64f))
  }

  @Test fun theBlurClearsAsThePieceComesIn() {
    assertEquals(8f, blurLeft(0f, 8f), 0f)
    assertEquals(4f, blurLeft(0.5f, 8f), 0f)
    assertEquals(0f, blurLeft(1f, 8f), 0f)
  }

  @Test fun blurNeedsAndroid12() {
    assertFalse(canBlur(30))
    assertTrue(canBlur(31))
  }

  @Test fun theShimmerBandSweepsFromBeforeTheLineToPastIt() {
    assertEquals(-40f to 0f, shimmerBand(0f, 100f, 0.4f))
    assertEquals(100f to 140f, shimmerBand(1f, 100f, 0.4f))
  }

  @Test fun aMessageTravelsFromTheBarToItsBubble() {
    val from = Offset(20f, 800f)
    val to = Offset(120f, 100f)
    assertEquals(from, travelled(from, to, 0f))
    assertEquals(to, travelled(from, to, 1f))
    assertEquals(Offset(70f, 450f), travelled(from, to, 0.5f))
  }
}
