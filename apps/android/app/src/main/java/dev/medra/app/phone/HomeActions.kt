package dev.medra.app.phone

import android.content.Context
import dev.medra.app.ui.home.GenericPieces
import dev.medra.app.ui.home.HomeItem
import dev.medra.app.ui.home.HomeLayout
import dev.medra.app.ui.home.JsonHomeStore
import dev.medra.app.ui.home.addItem
import dev.medra.app.ui.home.allItems
import dev.medra.app.ui.home.find
import dev.medra.app.ui.home.firstFree
import dev.medra.app.ui.home.moveTo
import dev.medra.app.ui.home.pageOf
import dev.medra.app.ui.home.widgetsGoneIn
import dev.medra.app.widgets.MedraWidgetHost
import dev.medra.app.ui.home.remove
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import java.util.UUID
import dev.medra.app.settings.HomeSettings

/** What a change to the home is, for [applyHomeAction]: the one rule behind every way an agent puts a piece on, moves it or takes it off. */
enum class HomeKind { Add, Remove, Move, AddImage }

/**
 * What on the home an agent may name, with the name it goes by: a note's words, a counter's or a picture's name, `clock` for a
 * clock, and another app's widget as "App: Widget" ([widgetName], which only the phone can say). Apps, folders, Medra's own
 * pieces and a picture the person chose themselves (it has no name) are never listed.
 */
fun namedOnHome(layout: HomeLayout, widgetName: (HomeItem.Widget) -> String?): List<Pair<HomeItem, String>> = layout.allItems().mapNotNull { item ->
  when (item) {
    is HomeItem.Generic -> when {
      item.kind == GenericPieces.CLOCK -> item to "clock"
      (item.kind in agentPieces || item.kind == GenericPieces.IMAGE) && !item.values["text"].isNullOrBlank() -> item to item.values["text"]!!
      else -> null
    }
    is HomeItem.Widget -> widgetName(item)?.takeIf { it.isNotBlank() }?.let { item to it }
    else -> null
  }
}

/**
 * The one rule for which thing a name means: a whole name wins; then the widget's own name after "App: "; then an app's name
 * when it has one widget on the home. Names are matched ignoring case, and two things with the same name are not guessed.
 */
fun matchOnHome(named: List<Pair<HomeItem, String>>, words: String): HomeItem? {
  val w = words.trim().lowercase()
  if (w.isEmpty()) return null
  named.filter { it.second.lowercase() == w }.let { if (it.size == 1) return it.single().first }
  named.filter { it.second.substringAfter(": ").lowercase() == w }.let { if (it.size == 1) return it.single().first }
  named.filter { it.second.contains(": ") && it.second.substringBefore(": ").lowercase() == w }.let { if (it.size == 1) return it.single().first }
  return null
}

/** Why a home action did not change anything, as the server tells the model. */
object HomeWhy {
  const val NO_ROOM = "no_room"
  const val NO_MATCH = "no_match"
  const val INVALID = "invalid"
}

/** The pieces an agent may put on the home: the generic kinds that need nothing the agent does not have. */
val agentPieces: Set<String> = setOf(GenericPieces.CLOCK, GenericPieces.TEXT, GenericPieces.COUNTER)

/**
 * The one rule for what a home action does to a layout: the new layout and what to tell the agent. An add goes at the first
 * free place (no room is said, not forced); a remove takes the first note or counter whose words or name match, or the first
 * clock when it is called `clock`. Apps, widgets, folders and the person's images are never touched.
 */
fun HomeLayout.applyHomeAction(
  kind: HomeKind,
  piece: String?,
  name: String,
  key: String,
  page: Int? = null,
  row: Int? = null,
  col: Int? = null,
  file: String? = null,
  widgetName: (HomeItem.Widget) -> String? = { null },
): Pair<HomeLayout, PhoneResult> {
  val words = name.trim()
  fun named(): HomeItem? = namedOnHome(this, widgetName).let { pairs -> matchOnHome(pairs, words) }
  return when (kind) {
    HomeKind.Add -> {
      if (piece !in agentPieces) return this to PhoneResult(false, HomeWhy.INVALID, error = "unknown piece $piece")
      if (piece == GenericPieces.TEXT && words.isEmpty()) return this to PhoneResult(false, HomeWhy.INVALID, error = "a note needs its words")
      val item = HomeItem.Generic(piece!!, key, if (words.isEmpty()) emptyMap() else mapOf("text" to words))
      val added = addItem(item, 0, size = GenericPieces.size(piece))
      if (added.placed) added.layout to PhoneResult(true) else this to PhoneResult(false, HomeWhy.NO_ROOM, error = "no free place on any page")
    }
    HomeKind.AddImage -> {
      if (file.isNullOrBlank()) return this to PhoneResult(false, HomeWhy.INVALID, error = "no picture came with it")
      // The words are what an image can be found by later; a picture the person chose themselves has none, so is never taken.
      val item = HomeItem.Generic(GenericPieces.IMAGE, key, buildMap { put("file", file); if (words.isNotEmpty()) put("text", words) })
      val added = addItem(item, 0, size = GenericPieces.size(GenericPieces.IMAGE))
      if (added.placed) added.layout to PhoneResult(true) else this to PhoneResult(false, HomeWhy.NO_ROOM, error = "no free place on any page")
    }
    HomeKind.Remove -> {
      val match = named() ?: return this to PhoneResult(false, HomeWhy.NO_MATCH, name = words, candidates = namedOnHome(this, widgetName).map { it.second })
      remove(match.id) to PhoneResult(true)
    }
    HomeKind.Move -> {
      val match = named() ?: return this to PhoneResult(false, HomeWhy.NO_MATCH, name = words, candidates = namedOnHome(this, widgetName).map { it.second })
      val from = pageOf(match.id)
      val at = find(match.id) ?: return this to PhoneResult(false, HomeWhy.NO_MATCH, name = words)
      val to = ((page ?: (from + 1)) - 1)
      if (to !in pages.indices) return this to PhoneResult(false, HomeWhy.INVALID, error = "there is no page ${to + 1}")
      // Without a cell the piece goes to the first free place of the page, the way a new one does.
      val cell = if (row != null && col != null) (row - 1).coerceIn(0, rows - 1) to (col - 1).coerceIn(0, columns - 1)
        else firstFree(pages[to], at.width, at.height, except = match.id)
      if (cell == null) return this to PhoneResult(false, HomeWhy.NO_ROOM, error = "no free place on page ${to + 1}")
      val moved = moveTo(match.id, to, cell.first, cell.second)
      val now = moved.find(match.id)
      if (moved == this || now == null) this to PhoneResult(false, HomeWhy.NO_ROOM, error = "it did not move")
      else moved to PhoneResult(true)
    }
  }
}

/** Something that can change the home that is on screen: the home's view model, while there is one. */
fun interface HomeEditor {
  /** Applies [change] to the layout in memory and returns it afterwards, or null when no layout is loaded yet. */
  suspend fun edit(change: (HomeLayout) -> HomeLayout): HomeLayout?
}

/**
 * The one door through which an agent changes the home. With the home on screen the change goes through the view model like
 * a person's (so the view does not overwrite it later); without one, it reads and writes the home's file, which the view model
 * loads next time. Pictures no piece uses afterwards are deleted. One change at a time.
 */
object HomeActions {
  @Volatile private var editor: HomeEditor? = null
  private val lock = Mutex()

  fun attach(e: HomeEditor) { editor = e }
  fun detach(e: HomeEditor) { if (editor === e) editor = null }

  private fun files(l: HomeLayout) = l.allItems().mapNotNull { (it as? HomeItem.Generic)?.values?.get("file") }

  /** Applies [change] and returns the layout as it is afterwards (what is really there), or null when there is no home. */
  suspend fun edit(context: Context, change: (HomeLayout) -> HomeLayout): HomeLayout? = lock.withLock {
    fun tidy(l: HomeLayout): HomeLayout {
      val next = change(l)
      val kept = files(next).toSet()
      files(l).filter { it !in kept }.forEach { AgentPictures.drop(context.applicationContext, it) }
      return next
    }
    val live = editor
    if (live != null) live.edit { tidy(it) }
    else withContext(Dispatchers.IO) {
      JsonHomeStore(context.applicationContext).let { store ->
        // With no view model the system is told too, so a widget taken off does not keep its id.
        store.load()?.let { l -> tidy(l).also { next -> l.widgetsGoneIn(next).forEach { runCatching { MedraWidgetHost.release(it.widgetId) } }; store.save(next) } }
      }
    }
  }

  /** The home as it is now, without changing it. */
  suspend fun current(context: Context): HomeLayout? = edit(context) { it }
}

/** Pictures an agent puts on the home: fetched from an https address, kept smaller than the screen like the person's own. */
object AgentPictures {
  private fun folder(context: Context) = java.io.File(context.filesDir, "home/pieces").apply { mkdirs() }

  fun drop(context: Context, name: String) { runCatching { java.io.File(folder(context), name).takeIf { it.parentFile == folder(context) }?.delete() } }

  /** Whether an address may be fetched: a plain https address with a host, nothing else. */
  fun allowed(url: String): Boolean = runCatching {
    val u = java.net.URI(url)
    u.scheme.equals("https", ignoreCase = true) && !u.host.isNullOrBlank() && u.userInfo == null
  }.getOrDefault(false)

  /** Downloads [url] and keeps it as a picture of the home; the file's name, or null when it is not an https address, not an image or too big. */
  suspend fun fetch(context: Context, url: String, settings: dev.medra.app.settings.AgentImageSettings = HomeSettings().agentImage): String? = withContext(Dispatchers.IO) {
    if (!allowed(url)) return@withContext null
    runCatching {
      val connection = (java.net.URL(url).openConnection() as java.net.HttpURLConnection).apply {
        connectTimeout = settings.timeoutMillis
        readTimeout = settings.timeoutMillis
        instanceFollowRedirects = true
        setRequestProperty("Accept", "image/*")
      }
      try {
        if (connection.responseCode !in 200..299) return@runCatching null
        if (connection.contentType?.startsWith("image/", ignoreCase = true) != true) return@runCatching null
        val bytes = connection.inputStream.use { input ->
          val out = java.io.ByteArrayOutputStream()
          val buffer = ByteArray(16 * 1024)
          while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            out.write(buffer, 0, n)
            if (out.size() > settings.maxBytes) return@runCatching null
          }
          out.toByteArray()
        }
        GenericPieces.keepBytes(context, bytes, settings.maxSide)
      } finally { connection.disconnect() }
    }.getOrNull()
  }
}
