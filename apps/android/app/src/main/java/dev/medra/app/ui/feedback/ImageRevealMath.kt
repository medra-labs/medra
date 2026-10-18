package dev.medra.app.ui.feedback

import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/** The grid of grains that will make the picture: one per cell of [grain] pixels, covering [width] by [height]. */
internal data class GrainGrid(val cols: Int, val rows: Int, val grain: Float) {
  val count get() = cols * rows

  /** The centre of the cell a grain is for. */
  fun targetX(i: Int) = (i % cols + 0.5f) * grain
  fun targetY(i: Int) = (i / cols + 0.5f) * grain
}

internal fun grainGrid(width: Float, height: Float, grain: Float): GrainGrid =
  GrainGrid(ceil(width / grain).toInt().coerceAtLeast(1), ceil(height / grain).toInt().coerceAtLeast(1), grain)

/** Where a grain starts (anywhere in the box, so they cross on their way), when it sets off and how far it curves. */
internal data class GrainSeed(val x: Float, val y: Float, val delay: Float, val swirl: Float, val tone: Float)

internal fun grainSeeds(grid: GrainGrid, width: Float, height: Float, look: FeedbackMotion, random: Random): List<GrainSeed> =
  List(grid.count) {
    GrainSeed(
      x = random.nextFloat() * width,
      y = random.nextFloat() * height,
      delay = random.nextFloat() * look.imageDelayMillis,
      swirl = (random.nextFloat() - 0.5f) * look.imageSwirl,
      tone = random.nextFloat(),
    )
  }

/** An ease-in-out cubic, the grains' journey. */
internal fun easeInOutCubic(p: Float): Float = if (p < 0.5f) 4f * p * p * p else 1f - (-2f * p + 2f).pow(3) / 2f

/** Where a grain is [since] ms after the picture arrived, its size and how visible it is, and how far along its journey (0 to 1). */
internal data class GrainFrame(val x: Float, val y: Float, val side: Float, val alpha: Float, val progress: Float)

/**
 * Forming: each grain comes out of the light where it is ([FeedbackMotion.imageEmergeMillis]), then goes to its cell on a
 * slight curve, taking the picture's colour and growing to meet its neighbours.
 */
internal fun grainFrame(seed: GrainSeed, tx: Float, ty: Float, grain: Float, since: Float, look: FeedbackMotion): GrainFrame {
  val emerge = (since / look.imageEmergeMillis).coerceIn(0f, 1f)
  val p = easeInOutCubic(((since - look.imageEmergeMillis * 0.6f - seed.delay) / look.imageTravelMillis).coerceIn(0f, 1f))
  val bend = sin(PI.toFloat() * p) * seed.swirl
  return GrainFrame(
    x = seed.x + (tx - seed.x) * p + bend,
    y = seed.y + (ty - seed.y) * p - bend * 0.5f,
    side = 1.6f + (grain + 0.6f - 1.6f) * p,
    alpha = emerge * (0.6f + 0.4f * p),
    progress = p,
  )
}

/** The part of a picture of [width] by [height] that covers a box of [cols] by [rows]: the largest centred crop of its shape. */
internal data class CoverCrop(val x: Int, val y: Int, val width: Int, val height: Int)

internal fun coverCrop(width: Int, height: Int, cols: Int, rows: Int): CoverCrop {
  val scale = max(cols.toFloat() / width, rows.toFloat() / height)
  val w = min(width, (cols / scale).toInt().coerceAtLeast(1))
  val h = min(height, (rows / scale).toInt().coerceAtLeast(1))
  return CoverCrop((width - w) / 2, (height - h) / 2, w, h)
}

/** Whether the grains are still being drawn [since] ms after the picture arrived: until the picture has come into focus over them. */
internal fun grainsDrawn(since: Float, look: FeedbackMotion): Boolean = since < look.imageFocusMillis + 800f
