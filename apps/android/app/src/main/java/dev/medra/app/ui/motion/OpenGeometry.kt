package dev.medra.app.ui.motion

import androidx.compose.ui.geometry.Rect

// The arithmetic of opening in place, apart from any drawing so it can be tested on the JVM.

fun lerpFloat(from: Float, to: Float, t: Float): Float = from + (to - from) * t.coerceIn(0f, 1f)

/** The bounds of the shape at [t]: [from] is where it sits closed, [to] is where it ends open. */
fun lerpRect(from: Rect, to: Rect, t: Float): Rect =
  Rect(lerpFloat(from.left, to.left, t), lerpFloat(from.top, to.top, t), lerpFloat(from.right, to.right, t), lerpFloat(from.bottom, to.bottom, t))

/**
 * How far along block [index] of [count] is when the whole content is at [reveal]. Each block has its own window of
 * the timeline and a window overlaps the next by [overlap], so the blocks come in one after another and not together.
 */
fun staggered(reveal: Float, index: Int, count: Int, overlap: Float): Float {
  if (count <= 1) return reveal.coerceIn(0f, 1f)
  val width = 1f / (1f + (count - 1) * (1f - overlap))
  val start = index * width * (1f - overlap)
  return ((reveal - start) / width).coerceIn(0f, 1f)
}

/** Where the soft edge of a wipe is, from the top of a block of [height] at [progress]: 0 shows nothing, 1 shows all. */
fun wipeFront(progress: Float, height: Float, edge: Float): Float = progress.coerceIn(0f, 1f) * (height + edge)
