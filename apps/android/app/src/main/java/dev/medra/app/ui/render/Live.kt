package dev.medra.app.ui.render

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import dev.medra.app.data.LiveHandle

/**
 * Where a screen written by a model keeps its `$variables`. A piece with an id that the person changes writes the new
 * value here; if the screen bound a variable there it changes and the pieces that read it are drawn again, and if not,
 * the piece does what it did before variables existed. Scenarios leave it unset.
 */
val LocalLive = compositionLocalOf<LiveHandle?> { null }

@Composable
fun ProvideLive(live: LiveHandle?, content: @Composable () -> Unit) = CompositionLocalProvider(LocalLive provides live, content = content)

/** Which option of a piece is picked, and what picking one does. */
class Picked(val index: Int, private val choose: (Int) -> Unit, private val write: (Int) -> Boolean) {
  /** Picks [i] here only. */
  fun set(i: Int) = choose(i)

  /** Writes [i] to the variable the piece is bound to and picks it here; false, with nothing done, when there is none. */
  fun bind(i: Int): Boolean = write(i).also { if (it) choose(i) }
}

/**
 * The pick of a piece with options. It starts from the variable's value ([bound]) or else from what the piece says
 * ([initial]), shows a tap at once, and follows the variable when something else changes it.
 */
@Composable
fun rememberPicked(id: String?, bound: Int?, initial: Int): Picked {
  val live = LocalLive.current
  var index by remember(bound) { mutableIntStateOf(bound ?: initial) }
  return Picked(index, { index = it }) { i -> id != null && live?.write(id, "selected", i.toDouble()) == true }
}
