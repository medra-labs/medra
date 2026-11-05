package dev.medra.app.ui.home

import dev.medra.app.data.AppEntry

/** Where the person is, as far as the dock cares. */
enum class Place { Home, Conversation, Elsewhere }

/** What the dock does on a screen: on show, folded away with a handle to bring it back, or not there at all. */
enum class DockMode { Shown, Folded, Gone }

fun dockModeFor(place: Place, hideInConversation: Boolean): DockMode =
  when (place) {
    Place.Home -> DockMode.Shown
    Place.Conversation -> if (hideInConversation) DockMode.Folded else DockMode.Shown
    Place.Elsewhere -> DockMode.Gone
  }

/** Whether the apps are out: always when shown, and when folded only after the handle was tapped. */
fun DockMode.isOpen(peeking: Boolean): Boolean = this == DockMode.Shown || (this == DockMode.Folded && peeking)

/** The handle is there whenever the dock can be brought back, and stays to send it away again. */
fun DockMode.hasHandle(): Boolean = this == DockMode.Folded

/** The first [size] apps go in the dock and the rest stay on the home screen. */
fun splitDock(apps: List<AppEntry>, size: Int): Pair<List<AppEntry>, List<AppEntry>> {
  val n = size.coerceIn(0, apps.size)
  return apps.take(n) to apps.drop(n)
}

/** The height the screens get: what the window has left once the dock, as tall as it is right now, has taken its part. */
fun screensHeight(total: Int, dock: Int): Int = (total - dock).coerceAtLeast(0)

/**
 * The height the home's pages are laid out in: what the window leaves once the dock and the bar have their whole room,
 * however folded they are now. The dock folds away on other screens and unfolds as the home comes back, and the bar steps
 * aside for a keyboard; the screens above the home follow that, but the home keeps one height, so nothing on it moves
 * while they settle. Null while a keyboard shapes the screens (the home then follows the room it has).
 */
fun homeRoom(total: Int, dockFull: Int, barFull: Int, keyboardShapes: Boolean): Int? =
  if (keyboardShapes) null else screensHeight(total, dockFull + barFull)

/** Where an item at grid cell [col], [row] (fractions while it slides) sits, in pixels, for cells of the size they are now. */
fun gridSlot(col: Float, row: Float, cellW: Float, cellH: Float): androidx.compose.ui.unit.IntOffset =
  androidx.compose.ui.unit.IntOffset(kotlin.math.round(cellW * col).toInt(), kotlin.math.round(cellH * row).toInt())

/**
 * What can be shown over the home and the screens and raise a keyboard of its own: the drawer's search, the chat over the
 * screen, the glance at a selection, Open apps and a folder's name. Each tells [OverHome] while it shows.
 */
enum class Layer { Drawer, Talk, Glance, OpenApps, Folder }

/**
 * The layers shown right now, as each one says (a [CompositionLocal][LocalOverHome] reaches those drawn inside the home,
 * such as a folder). Read by [KeyboardRoom].
 */
class OverHome {
  private val shown = androidx.compose.runtime.mutableStateMapOf<Layer, Boolean>()

  fun set(layer: Layer, on: Boolean) { if (on) shown[layer] = true else shown.remove(layer) }

  val layers: Set<Layer> get() = shown.keys.toSet()
}

val LocalOverHome = androidx.compose.runtime.staticCompositionLocalOf<OverHome?> { null }

/** Says [layer] is over the home while [shown] is true, and no longer once it leaves. */
@androidx.compose.runtime.Composable
fun OverHomeLayer(layer: Layer, shown: Boolean) {
  val over = LocalOverHome.current ?: return
  androidx.compose.runtime.LaunchedEffect(over, layer, shown) { over.set(layer, shown) }
  androidx.compose.runtime.DisposableEffect(over, layer) { onDispose { over.set(layer, false) } }
}

/**
 * Whether the keyboard takes room from the screens, the dock and Medra's bar. One rule for every layer: a keyboard raised
 * while anything is shown over the home ([Layer]) is that layer's, from the moment the layer shows until that keyboard is
 * down again, and the home, the dock and the bar behind keep their room so nothing on them moves. Only a keyboard of a
 * screen's own field (the home's, a conversation's) reshapes it. A new screen in front ends the layer's claim, so the
 * keyboard of a conversation opened from a layer takes its room at once.
 */
class KeyboardRoom {
  private var claim = KeyboardClaim()

  /** Called with what is true now, each time any of it changes; says whether the keyboard reshapes what is behind. */
  fun shapesScreens(keyboardUp: Boolean, over: Set<Layer>, front: Any? = null): Boolean {
    val step = keyboardStep(claim, keyboardUp, over, front)
    claim = step.claim
    return step.shapesScreens
  }
}

/** What [keyboardStep] remembers between two moments: whether a layer holds the keyboard, and the screen in front then. */
data class KeyboardClaim(val layers: Boolean = false, val screen: Any? = null)

/** The result of one [keyboardStep]: the claim to carry on with, and whether the keyboard reshapes what is behind. */
data class KeyboardStep(val claim: KeyboardClaim, val shapesScreens: Boolean)

/** The whole rule of [KeyboardRoom] as a pure function, so a table of cases can run it with no state to set up. */
fun keyboardStep(prev: KeyboardClaim, keyboardUp: Boolean, over: Set<Layer>, front: Any?): KeyboardStep {
  val moved = front != prev.screen
  val layers = over.isNotEmpty() || (prev.layers && keyboardUp && !moved)
  return KeyboardStep(KeyboardClaim(layers, front), keyboardUp && !layers)
}

/**
 * Whether a keyboard may reshape the screen in front. The home shows no text field of its own (the drawer's search and a
 * folder's name are layers), so no keyboard reshapes it, whoever raised it: that includes the one that is still up when
 * the person comes back from an app. Every other screen keeps following the keyboard as before. See
 * `docs/plans/keyboard-ownership.md`.
 */
fun screenReshapedByKeyboard(front: Any?): Boolean = front !is dev.medra.app.Home

/**
 * The system bars' bottom inset the screens behind keep when the keyboard does not reshape them. While Medra's own bar is
 * on, the system's navigation bar is hidden and takes no room, even when a keyboard over the home (or a swipe) brings it
 * back for a moment: taking it then would lift the dock and the pages by its height.
 */
fun bottomBehind(systemBottom: Int, barOn: Boolean): Int = if (barOn) 0 else systemBottom

/** Whether Medra's bar takes its room at the bottom: whenever it is on, unless a keyboard that reshapes the screens hides it. */
fun barTakesRoom(barOn: Boolean, keyboardShapes: Boolean, hideWithKeyboard: Boolean): Boolean = barOn && !(keyboardShapes && hideWithKeyboard)
