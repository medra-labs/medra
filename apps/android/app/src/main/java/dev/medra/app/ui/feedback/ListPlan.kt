package dev.medra.app.ui.feedback

import dev.medra.app.settings.MotionSettings
import dev.medra.app.ui.motion.ContainerMotion
import dev.medra.app.ui.motion.EaseSoft
import dev.medra.app.ui.motion.MedraEase
import kotlin.math.abs

/**
 * Every time a list's change takes, gathered from the settings that own them: the wave from the container motion, the
 * fold from the motion's closing time and the rest from the feedback motion.
 */
internal data class ListTiming(
  val appearMillis: Int,
  val waveStepMillis: Int,
  val waveMaxIndex: Int,
  val leaveMillis: Int,
  val foldMillis: Int,
  val slideMillis: Int,
  val makeRoomMillis: Int,
) {
  /** How long an item of a wave waits before it starts: its place in the order, up to the cap. */
  fun waveDelay(index: Int): Int = minOf(index.coerceAtLeast(0), waveMaxIndex) * waveStepMillis
}

internal fun listTiming(feedback: FeedbackMotion, container: ContainerMotion, motion: MotionSettings): ListTiming =
  ListTiming(
    appearMillis = container.waveItemMillis,
    waveStepMillis = container.waveStepMillis,
    waveMaxIndex = (container.waveCap - 1).coerceAtLeast(0),
    leaveMillis = feedback.leaveMillis,
    foldMillis = motion.closeMillis,
    slideMillis = feedback.slideMillis,
    makeRoomMillis = feedback.makeRoomMillis,
  )

/** How the items that stayed get to their new place after a change (elastic-ui's `travel`). */
internal enum class Travel { None, Slide, Wave }

/**
 * When they all go the same way along the line (a list closing a gap, or making room), they slide there. When any would
 * cut across another (opposite directions: a reorder), sliding would cross them over one another, so they fade where
 * they were and come into focus where they land. [shifts] is how far each one moved, in pixels, and less than half a
 * pixel is not a move.
 */
internal fun travelOf(shifts: Collection<Float>): Travel {
  val moves = shifts.filter { abs(it) > 0.5f }
  if (moves.isEmpty()) return Travel.None
  return if (moves.any { it > 0f } && moves.any { it < 0f }) Travel.Wave else Travel.Slide
}

/** Where a sliding item is [elapsed] ms into the slide: it started [shift] pixels from its place and eases into it. */
internal fun slideOffset(shift: Float, elapsed: Float, slideMillis: Int): Float =
  if (slideMillis <= 0) 0f else shift * (1f - MedraEase.transform((elapsed / slideMillis).coerceIn(0f, 1f)))

/**
 * How visible an item of a wave is [elapsed] ms in. It fades out where it was for [leave] ms (linear), then comes into
 * focus where it lands over [appear] ms on the soft curve, [order] places behind the first, [step] ms apart and none
 * past [maxOrder].
 */
internal fun waveAlpha(elapsed: Float, order: Int, leave: Int, appear: Int, step: Int, maxOrder: Int): Float {
  if (elapsed < leave) return 1f - elapsed / leave
  val start = leave + minOf(order, maxOrder) * step
  return if (appear <= 0) 1f else EaseSoft.transform(((elapsed - start) / appear).coerceIn(0f, 1f))
}

/** Where a wave item is drawn: held at its old place while it fades out, at its new one after. */
internal fun waveOffset(shift: Float, elapsed: Float, leave: Int): Float = if (elapsed < leave) shift else 0f

/** How long the whole choreography of a change takes, so a clock knows when to stop. */
internal fun ListTiming.choreographyMillis(): Int = maxOf(slideMillis, leaveMillis + appearMillis + waveMaxIndex * waveStepMillis)

/**
 * The keys after a change: the new ones in their order, with the ones that are leaving kept where they were (right after
 * the key that came before them), so they fade in their own place.
 */
internal fun <K> mergeKeys(shown: List<K>, wanted: List<K>): List<K> {
  val result = wanted.toMutableList()
  val gone = shown.filter { it !in wanted }
  for (key in gone) {
    val before = shown.subList(0, shown.indexOf(key)).lastOrNull { it in result }
    result.add(if (before == null) 0 else result.indexOf(before) + 1, key)
  }
  return result
}

/** Whether the items kept in both lists changed their order, which is what makes a wave. */
internal fun <K> reordered(shown: List<K>, wanted: List<K>): Boolean {
  val kept = shown.filter { it in wanted }
  return kept != wanted.filter { it in shown }
}

/**
 * How long an arriving item waits. A whole new set (nothing of it was there) comes as one wave; an item that arrives
 * among others waits until they have mostly made room, after the leavers are gone.
 */
internal fun ListTiming.enterDelay(index: Int, wave: Boolean, removed: Boolean, collapse: Boolean): Int =
  if (wave) waveDelay(index) else (if (removed) leaveMillis + (if (collapse) foldMillis else 0) else 0) + makeRoomMillis
