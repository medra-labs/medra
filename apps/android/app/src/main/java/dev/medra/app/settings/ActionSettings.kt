package dev.medra.app.settings

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * How buttons and the actions behind them behave, from elastic-ui's action-button, confirm-button, tooltip and switch.
 * Every time and size is a setting with the value the reference uses, so the feel can be changed without touching a
 * screen. The times a result stays on screen are kept when the person asks for less motion: they are for reading.
 */
data class ActionSettings(
  /** An action button changing its width, tone and corners between rest, working, done and failed. */
  val widthMillis: Int = 400,
  /** An icon, the turning arc or an outcome taking another's place: opacity, scale and blur together. */
  val glyphMillis: Int = 250,
  /** The arc waits this long for the icon to be gone before it shows. */
  val spinnerDelayMillis: Int = 150,
  /** One turn of the arc. */
  val spinnerTurnMillis: Int = 1300,
  /** How long an action button shows what happened before it is itself again. */
  val resultMillis: Int = 1800,
  /** A confirm button widening into its question and folding back. */
  val pillMillis: Int = 350,
  /** The question's half growing out of the icon: how long, and how long it waits for the pill. */
  val askInMillis: Int = 300,
  val askInDelayMillis: Int = 75,
  val askOutMillis: Int = 150,
  /** The question fading before the pill folds. */
  val leaveMillis: Int = 160,
  /** The two answers coming into focus, one after the other. */
  val answerInMillis: Int = 350,
  val answerDelayMillis: Int = 150,
  val answerStepMillis: Int = 40,
  /** How long a confirm button shows its outcome. */
  val confirmResultMillis: Int = 1100,
  /** A hint growing in, going out, and how long it stays after a finger lets go. */
  val hintInMillis: Int = 250,
  val hintOutMillis: Int = 150,
  val hintHoldMillis: Int = 1600,
  /** A status line taking another tone, and coming into focus after it waited. */
  val inkMillis: Int = 350,
  val arriveMillis: Int = 450,
  /** A card's details opening and folding away (the reference's disclosure), and the content leaving before the fold. */
  val disclosureOpenMillis: Int = 450,
  val disclosureCloseMillis: Int = 300,
  val disclosureLeaveMillis: Int = 150,
  /** A switch: its track changing tone and its knob travelling. */
  val switchTrackMillis: Int = 200,
  val switchKnobMillis: Int = 300,
  /** The blur a glyph or a word has while it is out of focus. */
  val blur: Dp = 2.dp,
  /** How visible a button is while it cannot be tapped (a routine that cannot be turned on yet): dimmed, never hidden. */
  val disabledAlpha: Float = 0.4f,
  /** How much of the outcome's colour a failed or confirmed button takes, over its surface. */
  val dangerTint: Float = 0.16f,
  val warningTint: Float = 0.18f,
  /** The square of a button: the usual one, a small one and a large one. The usual one is a thumb's size. */
  val size: Dp = 48.dp,
  val smallSize: Dp = 40.dp,
  val largeSize: Dp = 56.dp,
  /** The icon inside a button. */
  val glyph: Dp = 16.dp,
  /** The round answers inside a confirm button's question. */
  val answerSize: Dp = 32.dp,
  /** A call that does this to the world is confirmed twice: the effects named here, and a write that cannot be undone. */
  val askAgainEffects: Set<String> = setOf("external"),
  val askAgainWhenNotUndoable: Boolean = true,
  /** Off when the person asks for less motion: no arc turns, nothing travels. */
  val reduced: Boolean = false,
) {
  /** The same settings with every duration of movement at zero. The times for reading a result stay. */
  fun reducedIf(reduce: Boolean): ActionSettings =
    if (!reduce) this else copy(
      widthMillis = 0, glyphMillis = 0, spinnerDelayMillis = 0, pillMillis = 0, askInMillis = 0, askInDelayMillis = 0, askOutMillis = 0,
      leaveMillis = 0, answerInMillis = 0, answerDelayMillis = 0, answerStepMillis = 0, hintInMillis = 0, hintOutMillis = 0,
      switchTrackMillis = 0, switchKnobMillis = 0, inkMillis = 0, arriveMillis = 0, disclosureOpenMillis = 0, disclosureCloseMillis = 0, disclosureLeaveMillis = 0, reduced = true,
    )
}
