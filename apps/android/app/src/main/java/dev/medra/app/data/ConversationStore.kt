package dev.medra.app.data

import android.content.Context
import java.io.File
import kotlinx.serialization.Serializable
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
)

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

  fun delete(id: String) { File(dir, "$id.json").delete() }
}
