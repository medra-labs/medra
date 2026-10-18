package dev.medra.app.ui.home

import android.content.Context
import java.io.File
import kotlinx.serialization.json.Json

/** Where the home's layout is kept between runs. */
interface HomeStore {
  /** The saved layout, or null when there is none yet or it cannot be read (the home then starts over, it does not crash). */
  fun load(): HomeLayout?

  fun save(layout: HomeLayout)
}

/** Nothing is kept. */
object NoHomeStore : HomeStore {
  override fun load(): HomeLayout? = null

  override fun save(layout: HomeLayout) = Unit
}

/** The layout as one small JSON file in the app's private storage, written whole and moved into place so a crash never leaves half of it. */
class JsonHomeStore(private val file: File) : HomeStore {
  constructor(context: Context) : this(File(context.filesDir, "home/layout.json"))

  private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = true }

  override fun load(): HomeLayout? =
    file.takeIf { it.exists() }?.let { runCatching { json.decodeFromString(HomeLayout.serializer(), it.readText()) }.getOrNull() }

  override fun save(layout: HomeLayout) {
    file.parentFile?.mkdirs()
    val tmp = File(file.parentFile, file.name + ".tmp")
    tmp.writeText(json.encodeToString(HomeLayout.serializer(), layout))
    if (!tmp.renameTo(file)) { file.writeText(tmp.readText()); tmp.delete() }
  }
}
