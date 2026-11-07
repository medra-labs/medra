package dev.medra.app.ui.home

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The home's look as values the free-form pieces can read, so a piece drawn in a WebView can follow what the person chose
 * for the home (docs/plans/open-home.md). They are only offered: nothing in the stylesheet reads them, so no piece changes
 * until one is written to use them. The tint is left out when the person has none.
 */
fun HomeLook.sharedCss(): String {
  val props = buildList {
    add("--medra-icon-style: ${iconStyle.name.lowercase()}")
    tint?.let { add("--medra-icon-tint: #%06x".format(it and 0xFFFFFF)) }
    add("--medra-labels: ${if (labels) 1 else 0}")
    add("--medra-large-icons: ${if (largeIcons) 1 else 0}")
    add("--medra-wallpaper: ${wallpaper.name.lowercase()}")
  }
  return "\n:where(:root, :root[data-theme=\"dark\"]) { ${props.joinToString("; ")}; }"
}

/** The look the home has now, as the CSS [sharedCss] makes of it; empty until the home has loaded. */
object SharedLook {
  private val _css = MutableStateFlow("")
  val css: StateFlow<String> = _css.asStateFlow()

  fun set(look: HomeLook) { _css.value = look.sharedCss() }
}
