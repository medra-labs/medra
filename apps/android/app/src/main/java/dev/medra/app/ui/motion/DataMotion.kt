package dev.medra.app.ui.motion

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import dev.medra.app.settings.MotionSettings
import kotlinx.coroutines.delay

/** The gap between one bar, ring or lane and the next as they grow: a third of a piece's own stagger, so a long series stays quick. */
fun dataStaggerMillis(motion: MotionSettings): Int = motion.staggerMillis / 3

/**
 * True the first time this piece is on screen, false when a list brings it back after scrolling: a piece that already grew
 * does not grow again. The flag is saved with the list item, so it survives the item leaving and entering composition.
 */
@Composable
fun rememberFirstShow(): Boolean {
  var seen by rememberSaveable { mutableStateOf(false) }
  val first = remember { !seen }
  LaunchedEffect(Unit) { seen = true }
  return first
}

/**
 * A value that grows from zero to [target] on the one ease, [index] places behind the first, and eases to a new target
 * when the data changes. With reduced motion it is the target at once. Read it while drawing so only the draw redoes.
 * A target that is not a number (a piece still streaming in) grows to 0: an animation to NaN throws.
 */
@Composable
fun rememberGrown(target: Float, index: Int = 0): State<Float> = rememberGrownTo(if (target.isFinite()) target else 0f, index)

@Composable
private fun rememberGrownTo(target: Float, index: Int): State<Float> {
  val motion = LocalMotion.current
  val first = rememberFirstShow()
  val anim = remember { Animatable(if (first && !motion.reduced) 0f else target) }
  val started = remember { BooleanArray(1) }
  LaunchedEffect(target) {
    if (motion.reduced) {
      anim.snapTo(target)
      return@LaunchedEffect
    }
    if (!started[0]) {
      started[0] = true
      if (first) delay(index.toLong() * dataStaggerMillis(motion))
    }
    anim.animateTo(target, motion.open())
  }
  return anim.asState()
}

/**
 * A figure that counts to its text in place, and from the old figure to the new one when it changes: [to] with every number
 * in it moving by [fraction] of the way from the same number in [from] (zero when [from] is null). A text with no numbers, or
 * with a different count of them than [from], is simply [to]. The decimals and the width of a zero-padded number are kept
 * so the line does not change length as it counts.
 */
fun countedText(from: String?, to: String, fraction: Float): String {
  val ends = NUMBER.findAll(to).toList()
  if (ends.isEmpty()) return to
  val starts = from?.let { NUMBER.findAll(it).toList() }
  if (starts != null && starts.size != ends.size) return to
  val f = fraction.coerceIn(0f, 1f)
  val out = StringBuilder()
  var at = 0
  ends.forEachIndexed { i, end ->
    out.append(to, at, end.range.first)
    out.append(blend(starts?.get(i)?.value, end.value, f))
    at = end.range.last + 1
  }
  out.append(to, at, to.length)
  return out.toString()
}

private val NUMBER = Regex("""\d+(?:[.,]\d+)?""")

private fun blend(from: String?, to: String, f: Float): String {
  val sep = to.firstOrNull { it == '.' || it == ',' }
  val decimals = if (sep == null) 0 else to.length - to.indexOf(sep) - 1
  val target = to.replace(',', '.').toDouble()
  val start = from?.replace(',', '.')?.toDouble() ?: 0.0
  val value = start + (target - start) * f
  val text = if (decimals == 0) Math.round(value).toString() else String.format(java.util.Locale.ROOT, "%.${decimals}f", value)
  val padded = if (decimals == 0 && to.length > 1 && to.startsWith("0")) text.padStart(to.length, '0') else text
  return if (sep == ',') padded.replace('.', ',') else padded
}

/** [text] counting up to itself the first time and between old and new after that. Read it where it is drawn. */
@Composable
fun rememberCounted(text: String, index: Int = 0): State<String> {
  val motion = LocalMotion.current
  val first = rememberFirstShow()
  val shown = remember { mutableStateOf(if (first && !motion.reduced) countedText(null, text, 0f) else text) }
  val started = remember { BooleanArray(1) }
  LaunchedEffect(text) {
    if (motion.reduced) {
      shown.value = text
      return@LaunchedEffect
    }
    val from = shown.value
    if (!started[0]) {
      started[0] = true
      if (first) delay(index.toLong() * dataStaggerMillis(motion))
    }
    val f = Animatable(0f)
    f.animateTo(1f, motion.open()) { shown.value = countedText(from, text, value) }
    shown.value = text
  }
  return shown
}

/** The point of a series a touch at [x] is nearest to, for a chart [width] wide whose points are spread edge to edge. */
fun nearestIndex(x: Float, width: Float, count: Int): Int {
  if (count <= 1 || width <= 0f) return 0
  return Math.round((x / width).coerceIn(0f, 1f) * (count - 1))
}

/**
 * The slope at each point of a curve that passes through them and never overshoots between them (Fritsch-Carlson, the curve
 * behind a monotone line chart): a rising run never dips and a flat one stays flat.
 */
fun monotoneSlopes(xs: FloatArray, ys: FloatArray): FloatArray {
  val n = xs.size
  if (n < 2) return FloatArray(n)
  val d = FloatArray(n - 1) { (ys[it + 1] - ys[it]) / (xs[it + 1] - xs[it]) }
  val m = FloatArray(n)
  m[0] = d[0]
  m[n - 1] = d[n - 2]
  for (i in 1 until n - 1) m[i] = if (d[i - 1] * d[i] <= 0f) 0f else (d[i - 1] + d[i]) / 2f
  for (i in 0 until n - 1) {
    if (d[i] == 0f) {
      m[i] = 0f; m[i + 1] = 0f
      continue
    }
    val a = m[i] / d[i]; val b = m[i + 1] / d[i]
    val h = a * a + b * b
    if (h > 9f) {
      val t = 3f / Math.sqrt(h.toDouble()).toFloat()
      m[i] = t * a * d[i]; m[i + 1] = t * b * d[i]
    }
  }
  return m
}
