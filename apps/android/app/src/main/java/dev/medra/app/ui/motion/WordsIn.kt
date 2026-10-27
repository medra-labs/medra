package dev.medra.app.ui.motion

import android.os.SystemClock
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import dev.medra.app.ui.selection.LocalWordTap
import dev.medra.app.ui.selection.wordTap
import androidx.compose.ui.text.buildAnnotatedString
import kotlin.math.max

/** The span of every word of [text], a word being a run without spaces. Spaces and line breaks stay as they are. */
internal fun wordRanges(text: String): List<IntRange> = Regex("\\S+").findAll(text).map { it.range }.toList()

/**
 * When each word starts to fade in. A word waits for the one before it, [wordMillis] behind, and never starts before it
 * arrived: text that comes in a burst is spread out, and text that comes slowly is not held back.
 */
internal fun wordStarts(arrived: List<Long>, wordMillis: Int): LongArray {
  val starts = LongArray(arrived.size)
  arrived.forEachIndexed { i, at -> starts[i] = if (i == 0) at else max(at, starts[i - 1] + wordMillis) }
  return starts
}

/** How much of a word shows [now], from 0 before its start to 1 once [fadeMillis] have passed, on the shared curve. */
internal fun wordAlpha(now: Long, start: Long, fadeMillis: Int): Float =
  if (fadeMillis <= 0) (if (now >= start) 1f else 0f) else MedraEase.transform(((now - start).toFloat() / fadeMillis).coerceIn(0f, 1f))

/** Remembers when each word of a growing text first arrived. */
internal class WordClock {
  private val arrived = ArrayList<Long>()

  fun see(count: Int, now: Long) {
    while (arrived.size > count) arrived.removeAt(arrived.lastIndex)
    while (arrived.size < count) arrived.add(now)
  }

  fun starts(wordMillis: Int) = wordStarts(arrived, wordMillis)
}

/**
 * Text that arrives a word at a time, each word fading in, as on the web demo. With [animate] off it is plain text,
 * which is what an earlier answer and a person who asks for less motion get.
 */
@Composable
fun WordsIn(text: String, style: TextStyle, modifier: Modifier = Modifier, animate: Boolean = true) {
  val motion = LocalMotion.current
  // Inside text that can be explained, a tap on a word opens its glance (ui/selection/MedraSelection.kt).
  val tap = LocalWordTap.current
  var laid by remember { mutableStateOf<TextLayoutResult?>(null) }
  val tapped = if (tap == null) modifier else modifier.wordTap(tap, text) { laid }
  if (!animate || motion.reduced) Text(text, tapped, style = style, onTextLayout = { laid = it }) else Arriving(text, style, tapped) { laid = it }
}

@Composable
private fun Arriving(text: String, style: TextStyle, modifier: Modifier, onLayout: (TextLayoutResult) -> Unit) {
  val motion = LocalMotion.current
  val fade = LocalConversationMotion.current.wordFadeMillis
  val clock = remember { WordClock() }
  var now by remember { mutableLongStateOf(0L) }
  val words = wordRanges(text)
  // A word counts from when its text arrived, not from the last frame, which can be long ago.
  clock.see(words.size, SystemClock.uptimeMillis())
  val starts = clock.starts(motion.wordMillis)
  LaunchedEffect(text) {
    while (starts.isNotEmpty() && now < starts.last() + fade) withFrameNanos { now = SystemClock.uptimeMillis() }
  }
  val base: Color = style.color.takeOrElse { LocalContentColor.current }
  val shown = buildAnnotatedString {
    append(text)
    words.forEachIndexed { i, range ->
      val alpha = wordAlpha(now, starts[i], fade)
      if (alpha < 1f) addStyle(SpanStyle(color = base.copy(alpha = base.alpha * alpha)), range.first, range.last + 1)
    }
  }
  BasicText(shown, modifier, style = style.copy(color = base), onTextLayout = onLayout)
}
