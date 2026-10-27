package dev.medra.app.ui.home

import android.content.Context

/** Whether the quiet line that teaches holding Home was shown already: once, then never again. */
object HoldHintStore {
  private const val PREFS = "medra-hints"
  private const val SHOWN = "hold_home_shown"

  fun shown(context: Context): Boolean = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(SHOWN, false)

  fun markShown(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(SHOWN, true).apply()
}
