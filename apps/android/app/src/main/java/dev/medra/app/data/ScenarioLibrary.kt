package dev.medra.app.data

import android.content.Context
import dev.medra.app.contract.Contract
import dev.medra.app.contract.Scenario
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The scenarios of the shared contract, read from the app's assets. The same files the web demo plays. */
object ScenarioLibrary {
  private var cache: List<Scenario>? = null

  suspend fun all(context: Context): List<Scenario> =
    cache ?: withContext(Dispatchers.IO) {
      val assets = context.assets
      (assets.list("scenarios") ?: emptyArray())
        .filter { it.endsWith(".json") }
        .map { name -> Contract.parse(assets.open("scenarios/$name").bufferedReader().use { it.readText() }) }
        .sortedBy { it.title }
        .also { cache = it }
    }
}
