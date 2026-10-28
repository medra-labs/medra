package dev.medra.app.ui.home

import android.content.Context
import dev.medra.app.settings.HomeSettings
import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive

/** Where the home's layout is kept between runs. */
interface HomeStore {
  /** The saved layout, or null when there is none yet or it cannot be read (the home then starts over, it does not crash). */
  fun load(): HomeLayout?

  fun save(layout: HomeLayout)

  /** The home as it was before it was moved to a newer shape (the copy [load] kept), or null when there is none. */
  fun backup(): HomeLayout? = null
}

/** Nothing is kept. */
object NoHomeStore : HomeStore {
  override fun load(): HomeLayout? = null

  override fun save(layout: HomeLayout) = Unit
}

private val homeJson = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = true }

/**
 * Reads a layout file of any version: this one as it is, and the first version's (pages as lists of items, with no
 * "version") brought over by [migrate], so nothing the person placed is lost. Null when it cannot be read at all.
 */
fun decodeLayout(text: String, settings: HomeSettings): HomeLayout? = runCatching {
  val root = homeJson.parseToJsonElement(text) as? JsonObject ?: return null
  if (isLegacy(root)) migrate(homeJson.decodeFromJsonElement(LegacyHomeLayout.serializer(), root), settings)
  else homeJson.decodeFromJsonElement(HomeLayout.serializer(), root)
}.getOrNull()

private fun isLegacy(root: JsonObject): Boolean {
  val version = root["version"]?.jsonPrimitive?.intOrNull ?: 1
  return version < BLOCKS_VERSION || (root["pages"] as? JsonArray)?.firstOrNull() is JsonArray
}

private fun isLegacy(text: String): Boolean = runCatching { (homeJson.parseToJsonElement(text) as? JsonObject)?.let(::isLegacy) == true }.getOrDefault(false)

fun encodeLayout(layout: HomeLayout): String = homeJson.encodeToString(HomeLayout.serializer(), layout)

/**
 * The layout as one small JSON file in the app's private storage, written whole and moved into place so a crash never leaves
 * half of it. A file of the first version is read and brought over; it is written in the new shape at the next change.
 */
class JsonHomeStore(private val file: File, private val settings: HomeSettings = HomeSettings()) : HomeStore {
  constructor(context: Context, settings: HomeSettings = HomeSettings()) : this(File(context.filesDir, "home/layout.json"), settings)

  override fun load(): HomeLayout? {
    if (!file.exists()) return null
    val text = file.readText()
    val layout = decodeLayout(text, settings) ?: return null
    // The first version's file is kept beside the new one, once, in case the person wants it back; so is a home whose
    // blocks are about to become widgets (movedToWidgets), as it was before.
    if (isLegacy(text)) runCatching { File(file.parentFile, "layout.v1.json").takeIf { !it.exists() }?.writeText(text) }
    else if (layout.version == BLOCKS_VERSION && layout.blocks().any { !it.drawnByHome }) runCatching { File(file.parentFile, "layout.v2.json").takeIf { !it.exists() }?.writeText(text) }
    return layout
  }

  /** The copy kept before blocks became widgets (`layout.v2.json`), or else before the first version was brought over. */
  override fun backup(): HomeLayout? =
    listOf("layout.v2.json", "layout.v1.json").firstNotNullOfOrNull { name ->
      runCatching { File(file.parentFile, name).takeIf { it.exists() }?.readText()?.let { decodeLayout(it, settings) } }.getOrNull()
    }

  override fun save(layout: HomeLayout) {
    file.parentFile?.mkdirs()
    val tmp = File(file.parentFile, file.name + ".tmp")
    tmp.writeText(encodeLayout(layout))
    if (!tmp.renameTo(file)) { file.writeText(tmp.readText()); tmp.delete() }
  }
}
