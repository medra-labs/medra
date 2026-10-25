package dev.medra.app.ui.actions

import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.medra.app.settings.ActionSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ActionLogicTest {
  private val labels = ActionLabels("Send", "Sending", "Sent", "Not sent")

  @Test fun `the word follows what came of the action and the name follows what it is doing`() {
    assertEquals("Send", labels.word(ActionPhase.Rest))
    assertEquals("Send", labels.word(ActionPhase.Working))
    assertEquals("Sent", labels.word(ActionPhase.Done))
    assertEquals("Not sent", labels.word(ActionPhase.Failed))
    assertEquals("Sending", labels.name(ActionPhase.Working))
    assertEquals("Sent", labels.name(ActionPhase.Done))
  }

  @Test fun `only a button at rest takes a press`() {
    assertEquals(listOf(true, false, false, false), ActionPhase.entries.map { it.pressable() })
  }

  @Test fun `a confirm button asks, and a second press takes the question back`() {
    assertEquals(ConfirmState.Asking, ConfirmState.Rest.afterPress())
    assertEquals(ConfirmState.Leaving, ConfirmState.Asking.afterPress())
    assertEquals(ConfirmState.Working, ConfirmState.Working.afterPress())
  }

  @Test fun `leaving goes to work when it was confirmed and back to rest when it was not`() {
    assertEquals(ConfirmState.Working, ConfirmState.Asking.afterConfirm().afterLeaving(confirmed = true))
    assertEquals(ConfirmState.Rest, ConfirmState.Asking.afterCancel().afterLeaving(confirmed = false))
  }

  @Test fun `an answer only counts while the question is asked`() {
    for (state in ConfirmState.entries.filter { it != ConfirmState.Asking }) {
      assertEquals(state, state.afterConfirm())
      assertEquals(state, state.afterCancel())
    }
  }

  @Test fun `work ends in an outcome and only work does`() {
    assertEquals(ConfirmState.Done, ConfirmState.Working.afterWork(true))
    assertEquals(ConfirmState.Failed, ConfirmState.Working.afterWork(false))
    assertEquals(ConfirmState.Rest, ConfirmState.Rest.afterWork(true))
  }

  @Test fun `the icon shows until the action starts and the tint stays until the end`() {
    assertEquals(listOf(true, true, true, false, false, false), ConfirmState.entries.map { it.showsIcon() })
    assertEquals(listOf(false, false, false, true, true, true), ConfirmState.entries.map { it.tinted() })
    assertFalse(ConfirmState.Asking.busy())
    assertTrue(ConfirmState.Leaving.busy())
  }

  @Test fun `the pill widens by a gap, two answers and their room`() {
    assertEquals(48.dp, confirmWidth(false, 48.dp, 32.dp))
    assertEquals(48.dp + 8.dp + 16.dp + 64.dp + 6.dp, confirmWidth(true, 48.dp, 32.dp))
    // The reference: a 40 square and two 24 answers make a 118 pill.
    assertEquals(118.dp, confirmWidth(true, 40.dp, 24.dp))
  }

  @Test fun `the corner keeps the reference's share of the height`() {
    assertEquals(14.dp, confirmCorner(40.dp))
  }

  @Test fun `a call is confirmed twice when it reaches out or writes what cannot be undone`() {
    val s = ActionSettings()
    assertTrue(asksAgain("external", null, s))
    assertTrue(asksAgain("write", false, s))
    assertFalse(asksAgain("write", true, s))
    assertFalse(asksAgain("write", null, s))
    assertFalse(asksAgain("read", false, s))
    assertFalse(asksAgain(null, false, s))
  }

  @Test fun `the settings decide what is asked twice`() {
    val s = ActionSettings(askAgainEffects = setOf("write"), askAgainWhenNotUndoable = false)
    assertTrue(asksAgain("write", true, s))
    assertFalse(asksAgain("external", false, s))
  }

  @Test fun `less motion zeroes the movement and keeps the time to read a result`() {
    val s = ActionSettings().reducedIf(true)
    assertEquals(0, s.widthMillis)
    assertEquals(0, s.pillMillis)
    assertEquals(0, s.hintInMillis)
    assertTrue(s.reduced)
    assertEquals(ActionSettings().resultMillis, s.resultMillis)
    assertEquals(ActionSettings().confirmResultMillis, s.confirmResultMillis)
    assertEquals(ActionSettings(), ActionSettings().reducedIf(false))
  }

  @Test fun `a hint sits above its anchor, centred`() {
    val at = hintOffset(IntRect(100, 200, 160, 248), IntSize(80, 30), IntSize(400, 800), gap = 6, margin = 8)
    assertEquals(IntOffset(90, 164), at)
  }

  @Test fun `a hint goes below when there is no room above and stays inside the window`() {
    val below = hintOffset(IntRect(0, 10, 40, 58), IntSize(100, 30), IntSize(400, 800), gap = 6, margin = 8)
    assertEquals(IntOffset(8, 64), below)
    val right = hintOffset(IntRect(380, 300, 400, 340), IntSize(100, 30), IntSize(400, 800), gap = 6, margin = 8)
    assertEquals(292, right.x)
  }

  @Test fun `a count past the cap shows the cap and a plus`() {
    assertEquals("7", countText(7))
    assertEquals("99", countText(99))
    assertEquals("99+", countText(100))
    assertEquals("9+", countText(12, max = 9))
    assertEquals("0", countText(-3))
  }

  @Test fun `a switch knob rests at the inset or at the far end`() {
    assertEquals(2.dp, switchKnobX(false, 36.dp, 16.dp, 2.dp))
    assertEquals(18.dp, switchKnobX(true, 36.dp, 16.dp, 2.dp))
  }

  @Test fun `a retry works from the press until the work it started has run and stopped`() {
    var track = RetryTrack().press()
    assertEquals(ActionPhase.Working, track.phase)
    // The turn has not started yet: still stopped, which is not its end.
    track = track.observe(working = false, failed = false)
    assertEquals(ActionPhase.Working, track.phase)
    track = track.observe(working = true, failed = false)
    assertTrue(track.started)
    assertEquals(ActionPhase.Done, track.observe(working = false, failed = false).phase)
    assertEquals(ActionPhase.Failed, track.observe(working = false, failed = true).phase)
  }

  @Test fun `a retry presses once and goes back to rest only when its outcome was read`() {
    val working = RetryTrack().press()
    assertEquals(working, working.press())
    assertEquals(working, working.read())
    val done = working.observe(true, false).observe(false, false)
    assertEquals(RetryTrack(), done.read())
    assertEquals(RetryTrack(), RetryTrack().observe(working = true, failed = false))
  }

  @Test
  fun `an action that cannot be tapped is dimmed, never hidden, and whole otherwise`() {
    val look = ActionSettings()
    assertEquals(1f, actionAlpha(true, look))
    assertTrue(actionAlpha(false, look) in 0.1f..0.9f)
    assertEquals(0.6f, actionAlpha(false, look.copy(disabledAlpha = 0.6f)))
  }
}
