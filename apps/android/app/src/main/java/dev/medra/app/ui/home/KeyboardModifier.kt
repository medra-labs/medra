package dev.medra.app.ui.home

import androidx.compose.foundation.layout.imePadding
import androidx.compose.ui.Modifier

/**
 * The one way a screen or layer with a field of its own takes the room of the keyboard. Nothing else reads the keyboard's
 * inset (`KeyboardRulesTest` fails if something does), so the rule for how a keyboard moves things lives here and in
 * [keyboardStep], and a new screen that does not ask for room stays still.
 */
fun Modifier.keyboardRoom(): Modifier = imePadding()
