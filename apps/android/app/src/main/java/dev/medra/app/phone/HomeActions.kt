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
import dev.medra.app.ui.home.remove
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import java.util.UUID

/**
 * The actions an agent can send to change the person's home, as the server's tools name them (services/src/medra/tools/phone.py,
 * `phone_home_add`, `phone_home_remove`). Only the generic pieces that need no file are offered: a clock, a note, a counter.
 */
enum class HomeKind(val wire: String) {
  Add("home_add"),
  Remove("home_remove"),
  Move("home_move");

  companion object {
    fun of(wire: String): HomeKind? = entries.firstOrNull { it.wire == wire }
  }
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
fun HomeLayout.applyHomeAction(kind: HomeKind, piece: String?, name: String, key: String, page: Int? = null, row: Int? = null, col: Int? = null): Pair<HomeLayout, PhoneResult> {
  val words = name.trim()
  fun named(): HomeItem.Generic? = allItems().filterIsInstance<HomeItem.Generic>().firstOrNull { g ->
    g.kind in agentPieces && (g.values["text"].equals(words, ignoreCase = true) || (g.kind == GenericPieces.CLOCK && words.equals("clock", ignoreCase = true)))
  }
  return when (kind) {
    HomeKind.Add -> {
      if (piece !in agentPieces) return this to PhoneResult(false, HomeWhy.INVALID, error = "unknown piece $piece")
      if (piece == GenericPieces.TEXT && words.isEmpty()) return this to PhoneResult(false, HomeWhy.INVALID, error = "a note needs its words")
      val item = HomeItem.Generic(piece!!, key, if (words.isEmpty()) emptyMap() else mapOf("text" to words))
      val added = addItem(item, 0, size = GenericPieces.size(piece))
      if (added.placed) added.layout to PhoneResult(true) else this to PhoneResult(false, HomeWhy.NO_ROOM, error = "no free place on any page")
    }
    HomeKind.Remove -> {
      val match = named() ?: return this to PhoneResult(false, HomeWhy.NO_MATCH, name = words)
      remove(match.id) to PhoneResult(true)
    }
    HomeKind.Move -> {
      val match = named() ?: return this to PhoneResult(false, HomeWhy.NO_MATCH, name = words)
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
 * Does an agent's home action. With the home on screen it goes through the view model like a person's change (so the view
 * does not overwrite it later); without one, it reads and writes the home's file, which the view model loads next time. The
 * answer is given after the layout is read back, so the agent is told what is really there.
 */
object HomeActions {
  @Volatile private var editor: HomeEditor? = null
  private val lock = Mutex()

  fun attach(e: HomeEditor) { editor = e }
  fun detach(e: HomeEditor) { if (editor === e) editor = null }

  suspend fun perform(context: Context, action: PhoneAction): PhoneResult {
    val kind = HomeKind.of(action.kind) ?: return PhoneResult(false, PhoneResult.FAILED, error = "unknown action ${action.kind}")
    val piece = (action.params["piece"] as? JsonPrimitive)?.contentOrNull
    val name = (action.params["name"] as? JsonPrimitive)?.contentOrNull.orEmpty()
    val page = (action.params["page"] as? JsonPrimitive)?.intOrNull
    val row = (action.params["row"] as? JsonPrimitive)?.intOrNull
    val col = (action.params["col"] as? JsonPrimitive)?.intOrNull
    return lock.withLock {
      var result = PhoneResult(false, PhoneResult.FAILED, error = "no home")
      val key = UUID.randomUUID().toString().take(8)
      val live = editor
      val after = if (live != null) {
        live.edit { l -> l.applyHomeAction(kind, piece, name, key, page, row, col).also { result = it.second }.first }
      } else withContext(Dispatchers.IO) {
        val store = JsonHomeStore(context.applicationContext)
        store.load()?.let { l -> l.applyHomeAction(kind, piece, name, key, page, row, col).also { result = it.second }.also { store.save(it.first) }.first }
      }
      // Told as done only when the layout read back has (or, for a remove, no longer has) the piece.
      if (after == null) PhoneResult(false, PhoneResult.FAILED, error = "no home")
      else if (result.done && kind == HomeKind.Add && after.allItems().none { it is HomeItem.Generic && it.key == key }) PhoneResult(false, PhoneResult.FAILED, error = "not on the home")
      else result
    }
  }
}
