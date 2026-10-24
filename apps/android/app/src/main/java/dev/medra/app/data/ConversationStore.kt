package dev.medra.app.data

import android.content.Context
import java.io.File
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.SetSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * What is kept of a turn: the person's words, the text the assistant wrote and the apps it made or changed, so their
 * cards come back with the conversation. The screen is read again from the text.
 */
@Serializable
data class StoredTurn(
  val said: String,
  val text: String,
  val apps: List<StoredApp> = emptyList(),
  /** False for a turn that was still running on the server when this was kept: its events are read again from the log. */
  val done: Boolean = true,
  /** What else the agent did in the turn: a note written, a reminder set, a search. */
  val cards: List<ChatCard> = emptyList(),
  /** What the person chose in the turn's screen, by group. */
  val chosen: Map<String, String> = emptyMap(),
)

/** An app card of a turn: enough to draw it and open the app, which is read afresh when it opens. */
@Serializable data class StoredApp(val id: String, val name: String, val icon: String, val templateName: String = "", val changed: Boolean = false, val logged: Boolean = false)

@Serializable
data class Conversation(
  val id: String,
  val title: String,
  val updated: Long,
  val agent: String,
  val icon: String,
  val turns: List<StoredTurn>,
  /** The id of the agent of this conversation. Files saved before agents existed have none, and belong to the general one. */
  val agentId: String = "general",
  /**
   * The number of the last event of the server's log these turns hold (docs/DECISIONS.md, turns run on the server). 0 for
   * a conversation the server does not have yet: its first turn there brings the earlier ones.
   */
  val seq: Long = 0,
  /**
   * Who named the conversation on the server (docs/DECISIONS.md, titles): `model`, `fallback`, `app`, `plan` or `person`.
   * Empty while the server has not named it: [title] is then only the start of the first message, kept by this phone.
   */
  val titleBy: String = "",
  /** The app the conversation was opened from (Medra inside an app), and its name as it was then. Empty for any other. */
  val app: String = "",
  val appName: String = "",
)

/** A conversation's title as the server has it, and who set it. */
data class ServerTitle(val id: String, val title: String, val by: String)

/**
 * How a conversation is named on every screen: its title from the server (the titler's summary, an app's name, the
 * person's own name), or until there is one, the first [words] words of its first message. Null for a conversation that
 * has said nothing yet. The conversation's header, its list and the home's Recent block all go through this.
 */
fun titleFor(title: String?, firstSaid: String?, words: Int): String? =
  title?.takeIf { it.isNotBlank() } ?: firstSaid?.takeIf { it.isNotBlank() }?.let { firstWordsOf(it, words) }

fun Conversation.shownTitle(words: Int): String =
  titleFor(title.takeIf { titleBy.isNotEmpty() }, turns.firstOrNull()?.said?.takeIf { it.isNotBlank() } ?: title, words).orEmpty()

/** The first [words] words of [text], with "…" when there were more. */
fun firstWordsOf(text: String, words: Int): String {
  val parts = text.trim().split(Regex("\\s+"))
  return if (parts.size <= words) parts.joinToString(" ") else parts.take(words.coerceAtLeast(1)).joinToString(" ") + "…"
}

/** The kept conversations whose title the server has changed, each with the server's title. */
fun titlesChanged(local: List<Conversation>, server: List<ServerTitle>): List<Conversation> {
  val byId = server.associateBy { it.id }
  return local.mapNotNull { c ->
    byId[c.id]?.takeIf { it.title.isNotBlank() && it.by.isNotBlank() && (it.title != c.title || it.by != c.titleBy) }?.let { c.copy(title = it.title, titleBy = it.by) }
  }
}

/** Conversations as one JSON file each in the app's private storage, so they survive closing the app. */
class ConversationStore(private val dir: File) {
  constructor(context: Context) : this(File(context.filesDir, "conversations"))

  private val json = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true }

  fun save(conversation: Conversation) {
    dir.mkdirs()
    File(dir, "${conversation.id}.json").writeText(json.encodeToString(Conversation.serializer(), conversation))
  }

  fun load(id: String): Conversation? = File(dir, "$id.json").takeIf { it.exists() }?.let { runCatching { json.decodeFromString(Conversation.serializer(), it.readText()) }.getOrNull() }

  /** Newest first. A file that cannot be read is left out, not a reason to lose the others. */
  fun all(): List<Conversation> =
    (dir.listFiles { f -> f.extension == "json" }.orEmpty())
      .mapNotNull { runCatching { json.decodeFromString(Conversation.serializer(), it.readText()) }.getOrNull() }
      .sortedByDescending { it.updated }

  /**
   * Takes the conversation off this phone. The server keeps its log, so it is remembered as deleted here and the list does
   * not bring it back from the server.
   */
  @Synchronized
  fun delete(id: String) {
    File(dir, "$id.json").delete()
    dir.mkdirs()
    File(dir, DELETED).writeText(json.encodeToString(idSet, deleted() + id))
    // What memory made of it on the server (its summaries, the note proposals from them) is owed until the server forgets it.
    File(dir, MEMORY_OWED).writeText(json.encodeToString(idSet, memoryOwed() + id))
  }

  /** The conversations deleted on this phone. */
  fun deleted(): Set<String> = ids(DELETED)

  /** The conversations deleted on this phone whose memory the server has not forgotten yet ([forgetDeletedMemory]). */
  fun memoryOwed(): Set<String> = ids(MEMORY_OWED)

  /** The server forgot what memory made of [id]. */
  @Synchronized
  fun memoryForgotten(id: String) {
    val left = memoryOwed() - id
    dir.mkdirs()
    File(dir, MEMORY_OWED).writeText(json.encodeToString(idSet, left))
  }

  private fun ids(name: String): Set<String> =
    File(dir, name).takeIf { it.exists() }?.let { runCatching { json.decodeFromString(idSet, it.readText()) }.getOrNull() }.orEmpty()

  /**
   * Takes the server's titles into the kept conversations, each read again just before it is written, so a turn kept in
   * the meantime is not lost. True when any changed.
   */
  @Synchronized
  fun retitle(server: List<ServerTitle>): Boolean {
    val changed = titlesChanged(all(), server)
    changed.forEach { c -> load(c.id)?.let { save(it.copy(title = c.title, titleBy = c.titleBy)) } }
    return changed.isNotEmpty()
  }

  /**
   * The list every screen shows (the conversations screen, the home's Recent block): what this phone keeps, with the
   * server's titles, and every conversation only the server has (started on another phone, by a routine, or before a
   * reinstall). Without the server, what is kept here.
   */
  fun listed(server: List<ServerConversation>?): List<Conversation> {
    if (server != null) retitle(server.map { it.title() })
    return mergedConversations(all(), server, deleted())
  }

  private companion object {
    const val DELETED = "deleted.list"
    const val MEMORY_OWED = "memory_owed.list"
    val idSet = SetSerializer(String.serializer())
  }
}

/**
 * Asks the server to forget what memory made of every conversation deleted on this phone whose Undo is over
 * (`DELETE /conversations/{id}/memory`): its summaries and the note proposals made from them, never the log. One that the
 * server did not take stays owed and is asked again the next time. Returns the ids the server forgot.
 */
suspend fun forgetDeletedMemory(store: ConversationStore, forget: suspend (String) -> Boolean): List<String> =
  store.memoryOwed().filter { id -> runCatching { forget(id) }.getOrDefault(false).also { if (it) store.memoryForgotten(id) } }

/** A conversation as the server lists it (GET /conversations): [agent] and [app] are null when the server does not know them. */
data class ServerConversation(val id: String, val title: String?, val by: String, val updated: Long, val agent: String? = null, val app: String? = null) {
  fun title() = ServerTitle(id, title.orEmpty(), by)
}

/**
 * The conversations kept on this phone together with those only the server has, newest first. A kept one stays as it is
 * kept; one only the server has comes with no turns, and its screen draws it from the server's log when it opens. One
 * deleted on this phone ([deleted]) is left out.
 */
fun mergedConversations(local: List<Conversation>, server: List<ServerConversation>?, deleted: Set<String> = emptySet()): List<Conversation> {
  val kept = local.associateBy { it.id }
  val only = server.orEmpty().filter { it.id !in kept && it.id !in deleted }.map { row ->
    Conversation(
      id = row.id,
      title = row.title.orEmpty(),
      updated = row.updated,
      agent = "",
      icon = "",
      turns = emptyList(),
      agentId = row.agent ?: "general",
      titleBy = if (row.title.isNullOrBlank()) "" else row.by.ifBlank { "fallback" },
      app = row.app.orEmpty(),
    )
  }
  val updated = server.orEmpty().associate { it.id to it.updated }
  return (local.map { c -> updated[c.id]?.let { c.copy(updated = maxOf(c.updated, it)) } ?: c } + only).sortedByDescending { it.updated }
}
