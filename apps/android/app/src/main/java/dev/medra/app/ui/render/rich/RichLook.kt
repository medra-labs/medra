package dev.medra.app.ui.render.rich

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** What the rich pieces need on top of the shared motion: how glass, dimmed cards, rings and dots look. All of it is a setting with a default. */
data class RichLook(
  /** How opaque the glass under a caption over a photo is. The picture shows through the rest. */
  val glassVeil: Float = 0.74f,
  /** The cards of a carousel that were not chosen, once one was. */
  val dimmedAlpha: Float = 0.55f,
  /** A slot or a day that is taken: still there, but dimmed. */
  val takenAlpha: Float = 0.38f,
  /** The ring around an agent that is working. */
  val ringWidth: Dp = 2.5.dp,
  val ringGap: Dp = 2.dp,
  val dotSize: Dp = 6.dp,
  /** The dot of the card in view stretches to this many dots wide. */
  val dotActiveStretch: Float = 2.6f,
  val dotGap: Dp = 6.dp,
  /** One fall of a rain drop in a hero, and how faint drops and stars are. */
  val rainMillis: Int = 2400,
  val sceneAlpha: Float = 0.16f,
  val starAlpha: Float = 0.22f,
)

val LocalRichLook = staticCompositionLocalOf { RichLook() }

/** The dot to light for a row of [count] cards: the first one in view, or the last once the row cannot go further. */
internal fun activeDot(firstVisible: Int, canScrollForward: Boolean, count: Int): Int =
  if (count <= 0) 0 else if (!canScrollForward) count - 1 else firstVisible.coerceIn(0, count - 1)

/** The alpha of a card: dimmed when something was chosen and it is not that one. */
internal fun cardAlpha(index: Int, chosen: Int, dimmed: Float): Float = if (chosen >= 0 && index != chosen) dimmed else 1f

/** The alpha of the "making this page" line: whole while the shape opens, gone by the time [share] of the content has arrived, and never shown on the way out. */
fun sheetStatusAlpha(reveal: Float, leaving: Boolean, share: Float = 0.4f): Float = if (leaving) 0f else (1f - reveal / share).coerceIn(0f, 1f)
