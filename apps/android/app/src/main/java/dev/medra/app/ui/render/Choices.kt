package dev.medra.app.ui.render

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import dev.medra.app.contract.Piece
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.open

/**
 * What the person chose in a screen that answered back: a tap on an option, a button, a row or a chip that the model was told
 * about. A choice belongs to a group (the options of one piece, or the buttons and rows of one container), and is the label
 * of the element tapped. The chosen one takes the chosen tone and the others in its group step back; the choices are kept
 * in the conversation's log (`chose`), so the screen looks the same when the conversation opens again.
 */
class Choices(
  /** The label chosen in each group. */
  val chosen: Map<String, String>,
  /** Runs [act] (the tap that tells the model) as a choice of [label] in [group], so it is kept if it answered back. */
  val press: (group: String, label: String, act: () -> Unit) -> Unit = { _, _, act -> act() },
)

/** How an element of a group looks once something in it was chosen. */
enum class ChoiceLook { Plain, Chosen, SteppedBack }

/** Whether [label] of [group] is the one chosen, one that stepped back, or in a group where nothing was chosen. */
fun choiceLook(chosen: Map<String, String>, group: String, label: String): ChoiceLook {
  val picked = chosen[group] ?: return ChoiceLook.Plain
  return if (picked == label) ChoiceLook.Chosen else ChoiceLook.SteppedBack
}

/** The group of a piece's own options: its labels, in order. */
fun optionsGroup(labels: List<String>): String = "o:" + labels.joinToString("|")

/** What a tap on [piece] would say when it answers back: a button's label or a row's title. Null for anything else. */
fun replyLabel(piece: Piece): String? = when (piece) {
  is Piece.Button -> piece.label
  is Piece.Row -> piece.title
  else -> null
}

/**
 * The group of the buttons and rows inside a container: its statement (which stays the same when the model changes the
 * screen), or else the labels of the ones that answer back.
 */
fun containerGroup(id: String?, children: List<Piece>): String = "g:" + (id ?: children.mapNotNull(::replyLabel).joinToString("|"))

/** The choices of the screen being drawn. Null outside a conversation: a scenario keeps nothing. */
val LocalChoices = compositionLocalOf<Choices?> { null }

/** The group the buttons and rows being drawn belong to. */
val LocalChoiceGroup = compositionLocalOf { "g:" }

@Composable
fun ProvideChoices(choices: Choices?, content: @Composable () -> Unit) = CompositionLocalProvider(LocalChoices provides choices, content = content)

/** The buttons and rows drawn in [content] belong to the group of the container [id] holding [children]. */
@Composable
fun ChoiceGroup(id: String?, children: List<Piece>, content: @Composable () -> Unit) {
  val group = remember(id, children) { containerGroup(id, children) }
  CompositionLocalProvider(LocalChoiceGroup provides group, content = content)
}

/** How [label] of [group] looks in the screen being drawn. */
@Composable
fun rememberChoice(group: String, label: String): ChoiceLook = choiceLook(LocalChoices.current?.chosen.orEmpty(), group, label)

/** The index of the option chosen in [group], or null when none of [labels] was. */
@Composable
fun chosenIndex(group: String, labels: List<String>): Int? = LocalChoices.current?.chosen?.get(group)?.let { labels.indexOf(it) }?.takeIf { it >= 0 }

/** What a tap that answers back does, kept as a choice of [label] in [group]. */
@Composable
fun rememberPress(): (String, String, () -> Unit) -> Unit {
  val choices = LocalChoices.current
  return choices?.press ?: { _, _, act -> act() }
}

/** An element that was not chosen steps back to [steppedBackAlpha], on the opening curve, and at once with less motion. */
@Composable
fun Modifier.stepsBack(look: ChoiceLook, steppedBackAlpha: Float): Modifier {
  val alpha by animateFloatAsState(if (look == ChoiceLook.SteppedBack) steppedBackAlpha else 1f, LocalMotion.current.open(), label = "steps back")
  return alpha(alpha)
}
