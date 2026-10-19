package dev.medra.app.ui.agents

import dev.medra.app.data.Agent
import dev.medra.app.settings.AvatarDetail
import dev.medra.app.settings.AvatarPose
import dev.medra.app.settings.AvatarSettings
import dev.medra.app.settings.AvatarState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class AvatarLogicTest {
  private val settings = AvatarSettings()

  @Test
  fun knownAgentsKeepTheVariationChosenByHand() {
    assertEquals(settings.shapes.getValue("planner"), avatarLook("planner", "calendar-clock").shape)
    assertEquals(settings.shapes.getValue("general"), avatarLook("general", "sparkles").shape)
  }

  @Test
  fun eachRoleGetsItsDetailAndMedraGetsTheCompanion() {
    assertEquals(AvatarDetail.Companion, avatarLook("general", "sparkles").detail)
    assertEquals(AvatarDetail.Tab, avatarLook("planner", "calendar-clock").detail)
    assertEquals(AvatarDetail.Cap, avatarLook("study", "graduation-cap").detail)
    assertEquals(AvatarDetail.Band, avatarLook("fitness", null).detail)
    assertEquals(AvatarDetail.Coin, avatarLook("money", null).detail)
    assertEquals(AvatarDetail.Sprout, avatarLook("cooking", null).detail)
  }

  @Test
  fun anUnknownAgentIsKnownByItsIconWhenTheIconSaysWhatItDoes() {
    assertEquals(AvatarDetail.Band, avatarLook("boxing-coach", "dumbbell").detail)
  }

  @Test
  fun anUnknownAgentGetsTheSameVariationEveryTimeWithinTheRanges() {
    val a = avatarLook("garden-helper", "flower")
    assertEquals(a, avatarLook("garden-helper", "flower"))
    assertTrue(a.shape.hue in settings.hues)
    assertTrue(a.shape.light in settings.lights)
    assertTrue(a.shape.roundness in settings.roundness)
    assertTrue(a.shape.width in settings.widths)
    assertTrue(a.shape.height in settings.heights)
    assertTrue(a.shape.lean in settings.leans)
    assertTrue(a.detail in settings.pickable)
  }

  @Test
  fun differentUnknownAgentsLookDifferent() {
    val looks = listOf("garden", "music", "travel", "reading", "sleep", "pets").map { avatarLook(it, "x").shape }
    assertEquals(looks.size, looks.distinct().size)
  }

  @Test
  fun theCompanionIsNeverPickedForAnAgentThatIsNotMedra() {
    (1..200).forEach { assertNotEquals(AvatarDetail.Companion, avatarLook("agent-$it", "x").detail) }
  }

  @Test
  fun theDetailsAndRangesComeFromTheSettings() {
    val mine = settings.copy(details = mapOf("planner" to AvatarDetail.Coin), hues = 100f..100f, pickable = listOf(AvatarDetail.Sprout))
    assertEquals(AvatarDetail.Coin, avatarLook("planner", null, mine).detail)
    assertEquals(100f, avatarLook("someone", null, mine).shape.hue)
    assertEquals(AvatarDetail.Sprout, avatarLook("someone", null, mine).detail)
  }

  @Test
  fun theListOfAgentsOnlyShowsWhatTheBackendSays() {
    val agent = Agent("planner", "Planner", "calendar-clock", "Plans your days")
    assertEquals(AvatarState.Idle, avatarState(agent))
    assertEquals(AvatarState.Working, avatarState(agent.copy(working = true)))
    assertEquals(AvatarState.Blocked, avatarState(agent.copy(paused = true)))
    assertEquals(AvatarState.Blocked, avatarState(agent.copy(paused = true, working = true)))
    assertEquals(AvatarState.Idle, avatarState(agent.copy(paused = true), settings.copy(pausedAs = AvatarState.Idle)))
  }

  @Test
  fun aPoseEasesTowardsTheNextStateWithoutJumping() {
    val from = poseOf(AvatarState.Idle)
    val to = poseOf(AvatarState.Blocked)
    val half = from.towards(to, 0.5f)
    assertEquals((from.grey + to.grey) / 2f, half.grey, 1e-5f)
    assertEquals(to, from.towards(to, 1f))
    assertEquals(from, from.towards(to, 0f))
    // One sixtieth of a second covers the per-frame share, and more time covers more of the way.
    assertEquals(0.07f, easeShare(0.07f, 1f / 60f), 1e-4f)
    assertTrue(easeShare(0.07f, 0.5f) > easeShare(0.07f, 0.1f))
    assertEquals(0f, easeShare(0.07f, 0f), 1e-6f)
  }

  @Test
  fun theEyesAreDotsLinesWhenBlockedAndArcsWhenDone() {
    assertEquals(EyeKind.Dots, eyeKind(poseOf(AvatarState.Idle)))
    assertEquals(EyeKind.Dots, eyeKind(poseOf(AvatarState.Working)))
    assertEquals(EyeKind.Lines, eyeKind(poseOf(AvatarState.Blocked)))
    assertEquals(EyeKind.Arcs, eyeKind(poseOf(AvatarState.Done)))
  }

  @Test
  fun everyStateHasThePoseOfTheReference() {
    assertEquals(1f, poseOf(AvatarState.Working).orbit)
    assertEquals(1f, poseOf(AvatarState.Waiting).halo)
    assertEquals(1f, poseOf(AvatarState.Waiting).hop)
    assertEquals(1f, poseOf(AvatarState.Thinking).sway)
    assertTrue(poseOf(AvatarState.Thinking).lookY < 0f)
    assertTrue(poseOf(AvatarState.Blocked).tilt < 0f)
    assertEquals(AvatarPose(), poseOf(AvatarState.Idle, settings.copy(poses = emptyMap())))
  }

  @Test
  fun theBodyIsASymmetricSuperellipseInsideItsBox() {
    val shape = settings.shapes.getValue("planner")
    val points = bodyOutline(shape, AvatarPose(), 0f, 0f, 36, 1.4f)
    assertEquals(72, points.size)
    for (j in 0 until 36) {
      assertTrue(abs(points[j * 2]) < 50f && abs(points[j * 2 + 1]) < 50f)
      // The point at angle th mirrors the one at pi - th.
      val k = (18 - j + 36) % 36
      assertEquals(-points[j * 2], points[k * 2], 1e-3f)
      assertEquals(points[j * 2 + 1], points[k * 2 + 1], 1e-3f)
    }
    // A squarer superellipse reaches further into the corner than a rounder one.
    val corner = { n: Float -> bodyOutline(shape.copy(roundness = n), AvatarPose(), 0f, 0f, 8, 1.4f).let { abs(it[2]) } }
    assertTrue(corner(3.2f) > corner(2.2f))
  }

  @Test
  fun hopsAndBouncesAreZeroWhenTheStateHasNone() {
    hopAt(0f, 0.2f, 0f, 1.3f, 6f).let { assertEquals(0f, it.first, 0f); assertEquals(0f, it.second, 0f) }
    assertTrue(hopAt(1f, 0.1f, 0f, 1.3f, 6f).first < 0f)
    assertEquals(0f, settleAt(1f, 2f, 1.2f), 0f)
    assertEquals(0f, settleAt(0f, 0.1f, 1.2f), 0f)
    assertNotEquals(0f, settleAt(1f, 0.1f, 1.2f))
  }

  @Test
  fun holdingAnAvatarSaysWhatTheDataHas() {
    val agent = Agent("planner", "Planner", "calendar-clock", "Plans your days")
    assertEquals(AvatarLine(LineKind.Role, "Plans your days"), avatarLine(agent))
    assertEquals(AvatarLine(LineKind.Said, "Your week is ready"), avatarLine(agent.copy(said = "Your week is ready")))
    assertEquals(AvatarLine(LineKind.Working), avatarLine(agent.copy(working = true, said = "x")))
    assertEquals(AvatarLine(LineKind.Paused), avatarLine(agent.copy(paused = true, working = true)))
    assertEquals(AvatarLine(LineKind.Idle), avatarLine(agent.copy(role = "")))
  }
}
