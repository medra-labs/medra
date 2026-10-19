package dev.medra.app.data

import android.content.Context
import java.io.File
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * What is kept of a turn: the person's words, the text the assistant wrote and the apps it made or changed, so their
 * cards come back with the conversation. The screen is read again from the text.
 */
@Serializable data class StoredTurn(val said: String, val text: String, val apps: List<StoredApp> = emptyList())

/** An app card of a turn: enough to draw it and open the app, which is read afresh when it opens. */
@Serializable data class StoredApp(val id: String, val name: String, val icon: String, val templateName: String = "", val changed: Boolean = false)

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
