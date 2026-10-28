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
 * Whether the keyboard takes room from the screens, the dock and Medra's bar behind the drawer. The keyboard the drawer's
 * search raises is the drawer's: from the moment the drawer shows until that keyboard is down again, the home behind keeps
 * its size and nothing on it moves. Any other keyboard (a conversation's, a sheet's) takes its room as always.
 */
class KeyboardRoom {
  private var drawers = false

  /** Called with what is true now, each time either changes; says whether the keyboard reshapes what is behind. */
  fun shapesScreens(keyboardUp: Boolean, drawerShown: Boolean): Boolean {
    drawers = drawerShown || (drawers && keyboardUp)
    return keyboardUp && !drawers
  }
}

/** Whether Medra's bar takes its room at the bottom: whenever it is on, unless a keyboard that reshapes the screens hides it. */
fun barTakesRoom(barOn: Boolean, keyboardShapes: Boolean, hideWithKeyboard: Boolean): Boolean = barOn && !(keyboardShapes && hideWithKeyboard)
