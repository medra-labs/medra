package dev.medra.app.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import dev.medra.app.ui.motion.EaseSoft
import dev.medra.app.ui.feedback.LocalFeedbackMotion
import dev.medra.app.ui.motion.LocalMotion

/**
 * One line that ends in a fading edge only when it runs past its room, never an ellipsis (elastic-ui's TruncatedText).
 * A line that fits keeps every letter. The edge comes and goes with the room the line has, so a label that is given
 * more room does not snap. This is the one way a long label is cut in the app: nothing uses [TextOverflow.Ellipsis].
 */
@Composable
fun FadingText(
  text: AnnotatedString,
  style: TextStyle,
  modifier: Modifier = Modifier,
  color: Color = Color.Unspecified,
  textAlign: TextAlign = TextAlign.Unspecified,
) {
  var cut by remember { mutableStateOf(false) }
  Text(
    text = text,
    style = style,
    color = color,
    // A centred line that runs past its room would be cut at both ends; once it runs past, it starts at the start and
    // fades at the end, so its first letters always show.
    textAlign = if (cut) TextAlign.Start else textAlign,
    maxLines = 1,
    softWrap = false,
    overflow = TextOverflow.Clip,
    // Runs past only when the words are wider than the room; a glyph's few pixels of overhang do not count, or a short
    // centred name would be pushed to the start.
    onTextLayout = { cut = it.multiParagraph.intrinsics.maxIntrinsicWidth > it.size.width + 1f },
    modifier = modifier.fillMaxWidth().fadingEnd(cut),
  )
}

/** The same line for plain text. */
@Composable
fun FadingText(
  text: String,
  modifier: Modifier = Modifier,
  style: TextStyle = LocalTextStyle.current,
  color: Color = Color.Unspecified,
  textAlign: TextAlign = TextAlign.Unspecified,
) = FadingText(AnnotatedString(text), style, modifier, if (color == Color.Unspecified) LocalContentColor.current else color, textAlign)

/**
 * Up to [maxLines] lines of [text]. When the words run past them, the last line ends in the same fading edge as
 * [FadingText], never an ellipsis; text that fits keeps every letter.
 */
@Composable
fun FadingLines(
  text: String,
  maxLines: Int,
  modifier: Modifier = Modifier,
  style: TextStyle = LocalTextStyle.current,
  color: Color = Color.Unspecified,
  textAlign: TextAlign = TextAlign.Unspecified,
) {
  // One line runs on past its room and fades there, instead of wrapping at a word and leaving the line short and whole.
  if (maxLines <= 1) return FadingText(text, modifier, style, color, textAlign)
  val look = LocalFeedbackMotion.current
  val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
  // Where the last line shown starts, while the text runs past it; null while it fits.
  var lastTop by remember { mutableStateOf<Float?>(null) }
  Text(
    text = text,
    style = style,
    color = if (color == Color.Unspecified) LocalContentColor.current else color,
    textAlign = textAlign,
    maxLines = maxLines.coerceAtLeast(1),
    overflow = TextOverflow.Clip,
    onTextLayout = { lastTop = if (it.hasVisualOverflow) it.getLineTop(it.lineCount - 1) else null },
    modifier = modifier.fillMaxWidth().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
      drawContent()
      val top = lastTop ?: return@drawWithContent
      val fade = look.fadeEdge.toPx().coerceAtMost(size.width)
      val brush =
        if (rtl) Brush.horizontalGradient(listOf(Color.Transparent, Color.Black), startX = 0f, endX = fade)
        else Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), startX = size.width - fade, endX = size.width)
      // Only the last line fades; the lines above it are whole.
      drawRect(brush, topLeft = Offset(0f, top), size = Size(size.width, size.height - top), blendMode = BlendMode.DstIn)
    },
  )
}

/**
 * Fades the end of whatever it draws while [cut] is true, for an element that already owns its text and cannot be
 * wrapped in [FadingText]. Only fades while the content really runs past: keep [cut] from a text layout's overflow.
 */
fun Modifier.fadingEnd(cut: Boolean): Modifier = composed { fadingEndModifier(cut) }

@Composable
private fun Modifier.fadingEndModifier(cut: Boolean): Modifier {
  val look = LocalFeedbackMotion.current
  val reduced = LocalMotion.current.reduced
  val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
  val strength by animateFloatAsState(if (cut) 1f else 0f, tween(if (reduced) 0 else look.fadeEdgeMillis, easing = EaseSoft), label = "fade-edge")
  return graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
    drawContent()
    if (strength > 0f) {
      val fade = look.fadeEdge.toPx().coerceAtMost(size.width)
      // The end of the line goes to transparent by [strength]; the rest of the line is whole.
      val end = Color.Black.copy(alpha = 1f - strength)
      val brush =
        if (rtl) Brush.horizontalGradient(listOf(end, Color.Black), startX = 0f, endX = fade)
        else Brush.horizontalGradient(listOf(Color.Black, end), startX = size.width - fade, endX = size.width)
      drawRect(brush = brush, blendMode = BlendMode.DstIn)
    }
  }
}
