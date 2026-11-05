package dev.medra.app.ui.home

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.Modifier

/**
 * The one way a screen or layer with a field of its own takes the room of the keyboard. Nothing else reads the keyboard's
 * inset (`KeyboardRulesTest` fails if something does), so the rule for how a keyboard moves things lives here and in
 * [keyboardStep], and a new screen that does not ask for room stays still.
 */
fun Modifier.keyboardRoom(): Modifier = imePadding()

/** The keyboard's height now, in pixels: the one reading of it, for a screen that scrolls its field into view. */
@Composable
fun keyboardHeight(): Int = WindowInsets.ime.getBottom(LocalDensity.current)

/** Whether a keyboard is up, as [keyboardHeight] reads it. */
@Composable
fun keyboardIsUp(): Boolean = keyboardHeight() > 0

/** The keyboard's inset as insets, for a layer that decides where it stops (the chat over the screen) or a rule that consumes it. */
@Composable
fun keyboardInsets(): WindowInsets = WindowInsets.ime

/**
 * The room a screen leaves for the system bars and the camera cut-out, and nothing for the keyboard. It is what
 * `safeDrawingPadding` gave, minus the keyboard, for the screens that show no text field: a keyboard that is up for
 * anything else does not move them. A screen with a field keeps `safeDrawingPadding` or adds [keyboardRoom].
 */
@Composable
fun Modifier.screenInsets(): Modifier =
  windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout))
