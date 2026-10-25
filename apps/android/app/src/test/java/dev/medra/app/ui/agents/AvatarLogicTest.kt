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

class AvatarLogicTest {
  private val settings = AvatarSettings()

  /** Every kind of detail, with an agent id and an icon that each say it, as the shipped agents and templates name them. */
  private val table = listOf(
    Triple("general", "sparkles", AvatarDetail.General),
    Triple("planner", "calendar-clock", AvatarDetail.Headset),
    Triple("study", "graduation-cap", AvatarDetail.Mortarboard),
    Triple("fitness", "dumbbell", AvatarDetail.Headband),
    Triple("money", "wallet", AvatarDetail.Monocle),
    Triple("cooking", "chef-hat", AvatarDetail.ChefHat),
    Triple("travel", "plane", AvatarDetail.Pin),
    Triple("reading", "book-open", AvatarDetail.Beret),
  )

  @Test
  fun theTableCoversEveryKindOfDetail() {
    assertEquals(AvatarDetail.entries.toSet(), table.map { it.third }.toSet())
    assertEquals(AvatarDetail.entries.toSet(), settings.figures.keys)
  }

  @Test
  fun everyAgentGetsItsDetailByIdByIconAndByBoth() {
    table.forEach { (id, icon, detail) ->
      assertEquals(id, detail, avatarDetail(id, null))
      assertEquals(icon, detail, avatarDetail("someone-new", icon))
      assertEquals(id, detail, avatarDetail(id, icon))
      // The look carries the figure of that detail, the one place the drawing reads it from.
      assertEquals(settings.figures.getValue(detail), avatarLook(id, icon).figure)
    }
  }

  @Test
  fun theIdWinsOverTheIcon() {
    assertEquals(AvatarDetail.Headset, avatarDetail("planner", "graduation-cap"))
  }

  @Test
  fun anUnknownAgentGetsMedrasOwnBubble() {
    listOf("garden-helper" to "flower", "x" to null, "" to null, "" to "").forEach { (id, icon) ->
      assertEquals(AvatarDetail.General, avatarDetail(id, icon))
      assertEquals(settings.figures.getValue(AvatarDetail.General), avatarLook(id, icon).figure)
    }
  }

  @Test
  fun theDetailsTheFallbackAndTheFiguresComeFromTheSettings() {
    val mine = settings.copy(details = mapOf("planner" to AvatarDetail.Monocle), fallback = AvatarDetail.Pin)
    assertEquals(AvatarDetail.Monocle, avatarDetail("planner", null, mine))
    assertEquals(AvatarDetail.Pin, avatarDetail("someone", "calendar-clock", mine))
    val noFigures = settings.copy(figures = emptyMap())
    assertEquals(settings.figures.getValue(AvatarDetail.General), avatarLook("planner", null, noFigures).figure)
  }

  @Test
  fun everyFigureMatchesThePage() {
    settings.figures.forEach { (detail, figure) ->
      assertEquals("$detail has two eyes", 2, figure.eyes.size)
      assertTrue("$detail has a bubble", figure.bubble.isNotEmpty())
      // Every shape and eye stays in the page's 100-unit box.
      figure.eyes.forEach { (x, y) -> assertTrue(x in 0f..100f && y in 0f..100f) }
    }
    // Only the monocle lies on the face and only the headband is clipped to the head, as on the page.
    assertEquals(setOf(AvatarDetail.Monocle), settings.figures.filterValues { it.onFace }.keys)
    assertEquals(setOf(AvatarDetail.Headband), settings.figures.filterValues { it.clipped }.keys)
    assertEquals(setOf(AvatarDetail.Monocle, AvatarDetail.Pin), settings.figures.filterValues { it.holes.isNotEmpty() }.keys)
  }

  @Test
  fun aProfileIsAnAgentWhenItsIconIsAnAgents() {
    listOf("sparkles", "calendar-clock", "graduation-cap", "bot", null).forEach { assertTrue("$it", profileIsAgent(it)) }
    listOf("plug", "watch", "layout-grid", "file-text", "message-circle").forEach { assertTrue("$it", !profileIsAgent(it)) }
  }

  @Test
  fun theSofteningIsThePagesBlurAndCut() {
    // Android's blur radius gives back the page's sigma.
    listOf(1.32f, 2.2f, 7.4f).forEach { sigma -> assertEquals(sigma, blurRadius(sigma) * 0.57735f + 0.5f, 1e-4f) }
    assertTrue(blurRadius(0.1f) > 0f)
    val m = gooMatrix(22f, -10f)
    assertEquals(22f, m[18], 0f)
    assertEquals(-2550f, m[19], 0f)
    assertEquals(1f, m[0], 0f)
    assertEquals(1f, m[6], 0f)
    assertEquals(1f, m[12], 0f)
  }

  @Test
  fun aBreathSwellsFromNothingToItsDepthAndBack() {
    assertEquals(0f, breathAt(0.025f, 0.7f, 0f, 0f), 1e-6f)
    val top = (Math.PI / (0.7 * 2)).toFloat()
    assertEquals(0.025f, breathAt(0.025f, 0.7f, top, 0f), 1e-5f)
    assertEquals(0f, breathAt(0f, 0.7f, top, 0f), 0f)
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

  /** Every state: only the resting ones, once settled, slow down; the rest draw every frame. */
  @Test
  fun anAvatarAtRestIsDrawnAtTheRestRateAndEveryOtherStateEveryFrame() {
    val motion = settings.motion
    val settled = motion.settleMillis / 1000f + 1f
    val expected = mapOf(
      AvatarState.Idle to 1000L / motion.restFps,
      AvatarState.Done to 1000L / motion.restFps,
      AvatarState.Thinking to 0L,
      AvatarState.Working to 0L,
      AvatarState.Waiting to 0L,
      AvatarState.Blocked to 0L,
    )
    assertEquals(AvatarState.entries.toSet(), expected.keys)
    for ((state, gap) in expected) assertEquals("$state", gap, avatarFrameGapMillis(state, settled, motion))
    // Just arrived, it eases and bounces at full rate first.
    assertEquals(0L, avatarFrameGapMillis(AvatarState.Done, 0.2f, motion))
    // 60 or more is every frame; the default is a third of that.
    assertEquals(0L, avatarFrameGapMillis(AvatarState.Idle, settled, motion.copy(restFps = 60)))
    assertTrue(motion.restFps in 1..59)
  }
}
