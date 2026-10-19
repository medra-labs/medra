package dev.medra.app.ui.feedback

import dev.medra.app.ui.chat.AuroraActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AuroraMathTest {
  private val look = FeedbackMotion()

  @Test fun aLightGoesOutAndBackAndRestsWhereItBegan() {
    assertEquals(0f, drift(0f, 23f), 0f)
    assertEquals(1f, drift(23f, 23f), 0.001f)
    assertEquals(0f, drift(46f, 23f), 0.001f)
    // Out and back is the same path: a point on the way out and its mirror on the way back are equally far along.
    assertEquals(drift(11f, 23f), drift(35f, 23f), 0.001f)
  }

  @Test fun theLightsEaseAtBothEndsOfTheirDrift() {
    // An ease-in-out is slower than a straight line near both ends.
    assertTrue(drift(2.3f, 23f) < 0.1f)
    assertTrue(drift(20.7f, 23f) > 0.9f)
  }

  @Test fun aLightGrowsAsItDriftsAndMovesByAShareOfItsOwnSize() {
    val light = referenceLights[0]
    val rest = lightPose(light, 0f, 1000f, 2000f)
    val out = lightPose(light, 1f, 1000f, 2000f)
    assertEquals(-150f + 400f, rest.x, 0.001f)
    assertEquals(-300f + 400f, rest.y, 0.001f)
    assertEquals(400f, rest.radius, 0.001f)
    assertEquals(rest.x + 0.12f * 800f, out.x, 0.001f)
    assertEquals(rest.y + 0.10f * 800f, out.y, 0.001f)
    assertEquals(460f, out.radius, 0.001f)
  }

  @Test fun theFourPeriodsShareNoFactor() {
    val periods = referenceLights.map { it.period.toInt() }
    for (a in periods) for (b in periods) if (a != b) assertEquals(1, gcd(a, b))
  }

  private fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)

  @Test fun thinkingDrawsTheLightsInAnsweringLetsThemOutAndRestSinksThem() {
    assertEquals(0.85f, auroraSpread(AuroraActivity.Thinking, look), 0f)
    assertEquals(1.1f, auroraSpread(AuroraActivity.Answering, look), 0f)
    assertEquals(1f, auroraSpread(AuroraActivity.Rest, look), 0f)
    assertEquals(0f, auroraSink(AuroraActivity.Thinking, look), 0f)
    assertEquals(0.2f, auroraSink(AuroraActivity.Rest, look), 0f)
  }

  @Test fun theLightsNeverJumpToANewPace() {
    val next = easedPace(0f, 1f, 1f / 60f, 0.03f)
    assertEquals(0.03f, next, 0.0001f)
    // A longer frame covers more of the way, and the target is reached.
    assertTrue(easedPace(0f, 1f, 1f, 0.03f) > next)
    var rate = 0f
    repeat(600) { rate = easedPace(rate, 1f, 1f / 60f, 0.03f) }
    assertEquals(1f, rate, 0f)
    assertEquals(0f, easedPace(0.005f, 0f, 1f / 60f, 0.03f), 0f)
  }

  @Test fun aLightsGlowFallsSmoothlyFromFullToNothing() {
    assertEquals(0f to 1f, auroraFalloff.first())
    assertEquals(1f to 0f, auroraFalloff.last())
    // Never rises, and no step is bigger than a third of the strength, so the rim never reads as an edge.
    for ((a, b) in auroraFalloff.zipWithNext()) {
      assertTrue(b.second <= a.second)
      assertTrue(a.second - b.second <= 0.34f)
    }
  }

  @Test fun theAuroraIsVioletInBothGroundsAndFainterOverLight() {
    for (dark in listOf(true, false)) {
      val colours = auroraPalette(dark, look)
      assertEquals(4, colours.size)
      // Violet: blue above green, and red above green.
      for (c in colours) assertTrue(c.blue > c.green && c.red > c.green)
    }
    assertTrue(auroraGroundFactor(false, look) < auroraGroundFactor(true, look))
  }

  @Test
  fun aLightFromTheBottomHangsFromTheEdgeWhateverTheHeight() {
    val light = edgeLights[0]
    for (height in listOf(1500f, 2400f)) {
      val pose = lightPose(light, 0f, 1000f, height)
      assertEquals(height + light.top * light.size * 1000f, pose.y, 0.01f)
      assertEquals(500f, pose.x, 0.01f)
    }
  }
}
