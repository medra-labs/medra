package dev.medra.app.data

import android.content.Context
import dev.medra.app.settings.ThemeMode
import dev.medra.app.settings.ThemeSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The light or dark look the person picked, kept in shared preferences. There is one for the whole app, so every screen and
 * every activity follows a change at once. Before any choice it is [ThemeSettings.mode].
 */
class ThemeStore private constructor(context: Context, settings: ThemeSettings) {
  private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
  private val state = MutableStateFlow(parse(prefs.getString(KEY, null)) ?: settings.mode)

  val mode: StateFlow<ThemeMode> = state.asStateFlow()

  fun set(mode: ThemeMode) {
    prefs.edit().putString(KEY, mode.name).apply()
    state.value = mode
  }

  companion object {
    private const val PREFS = "medra-theme"
    private const val KEY = "mode"

    @Volatile private var one: ThemeStore? = null

    fun get(context: Context, settings: ThemeSettings = ThemeSettings()): ThemeStore =
      one ?: synchronized(this) { one ?: ThemeStore(context.applicationContext, settings).also { one = it } }

    /** A stored name back to a mode; anything else (an older or a broken value) is no choice. */
    internal fun parse(name: String?): ThemeMode? = ThemeMode.entries.firstOrNull { it.name == name }
  }
}
