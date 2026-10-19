package dev.medra.app.ui.apps

import dev.medra.app.data.MedraApp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update

/** What an app's own task asks of Medra's home, which lives in Medra's main task. */
sealed interface HomeAsk {
  data class Add(val app: MedraApp) : HomeAsk

  data class Remove(val id: String) : HomeAsk

  data class AddWidget(val app: MedraApp) : HomeAsk
}

/**
 * Between an app's own task and Medra's home: the app asks (put me on the home, take me off, add my widget) and the home
 * serves the asks when it is running, in the order they came; the home says which apps are on it, for the app's menu.
 * Both run in the same process, so nothing is written down.
 */
object AppHomeBridge {
  private val asks = MutableStateFlow<List<HomeAsk>>(emptyList())
  private val placed = MutableStateFlow<Set<String>?>(null)

  /** The ids of the apps on Medra's home, once the home has read its layout; null before. */
  val onHome: StateFlow<Set<String>?> = placed

  fun ask(ask: HomeAsk) {
    asks.update { it + ask }
    // The menu follows at once; the home says the same when it has done it.
    when (ask) {
      is HomeAsk.Add -> placed.update { it?.plus(ask.app.id) }
      is HomeAsk.Remove -> placed.update { it?.minus(ask.id) }
      is HomeAsk.AddWidget -> Unit
    }
  }

  fun publish(ids: Set<String>) { placed.value = ids }

  /** Hands every ask, as it comes, to the home. Runs while the home does. */
  suspend fun serve(handle: (HomeAsk) -> Unit) {
    asks.collect { if (it.isNotEmpty()) asks.getAndUpdate { emptyList() }.forEach(handle) }
  }
}
