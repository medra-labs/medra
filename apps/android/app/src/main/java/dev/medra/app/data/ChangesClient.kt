package dev.medra.app.data

import java.util.Locale
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** The kinds of change the system may make to its own pieces (services/src/medra/adapt), in the order Ajustes lists them. */
val CHANGE_KINDS = listOf("new_agent", "agent_instructions", "new_skill", "skill_edit", "routine_edit")

/** Who may change a kind of piece: only the person, the system proposing, or the system changing it and saying so. */
val WHO_CHOICES = listOf("fixed", "propose", "adapt")

/** One kind with who may change it now ([who]), the server's default ([base]) and whether the person chose it ([source]). */
@Serializable
data class AdaptingKind(val kind: String, val who: String, val base: String = "propose", val source: String = "default")

@Serializable
private data class AdaptingKinds(val kinds: List<AdaptingKind> = emptyList())

/** What a change takes out and puts in, line by line, and how many more lines it changes. */
@Serializable
data class ChangeDiff(val removed: List<String> = emptyList(), val added: List<String> = emptyList(), val more: Int = 0)

/**
 * A change an agent proposed or made to an agent or a skill, as `GET /changes/{id}` has it: its [kind], what it is about
 * ([name]), why in the person's words, the diff, its [state] (proposed, applied, declined, undone) and what can be done with
 * it now ([actions]: approve and decline, or undo).
 */
@Serializable
data class PieceChange(
  val id: String,
  val kind: String,
  val subject: String = "",
  val name: String? = null,
  val title: String = "",
  val why: String = "",
  val diff: ChangeDiff = ChangeDiff(),
  val state: String = "proposed",
  val actions: List<String> = emptyList(),
  @SerialName("by_name") val byName: String? = null,
  val conversation: String? = null,
)

/** Where the changes are read and decided, so the screens can be tested without a server. */
interface ChangesSource {
  suspend fun kinds(): List<AdaptingKind>?

  /** The person's choice for [kind]; null [who] gives it back to the default. Answers with the kind as read back. */
  suspend fun choose(kind: String, who: String?): AdaptingKind?

  suspend fun change(id: String): PieceChange?

  /** approve, decline or undo. Answers with the change as it is kept now; null when the server did not take it. */
  suspend fun act(id: String, action: String): PieceChange?
}

class ChangesClient(private val connection: Connection = Connection.shared(), private val language: () -> String = { Locale.getDefault().language }) : ChangesSource {
  override suspend fun kinds(): List<AdaptingKind>? =
    connection.request("GET", "/adapting")?.takeIf { it.code == 200 }?.let { runCatching { json.decodeFromString<AdaptingKinds>(it.body).kinds }.getOrNull() }

  override suspend fun choose(kind: String, who: String?): AdaptingKind? =
    connection.request("POST", "/adapting", chooseBody(kind, who))?.takeIf { it.code == 200 }?.let { runCatching { json.decodeFromString<AdaptingKind>(it.body) }.getOrNull() }

  override suspend fun change(id: String): PieceChange? =
    connection.request("GET", "/changes/$id?lang=${language()}")?.takeIf { it.code == 200 }?.let { parse(it.body) }

  override suspend fun act(id: String, action: String): PieceChange? =
    connection.request("POST", "/changes/$id/$action?lang=${language()}")?.takeIf { it.code == 200 }?.let { parse(it.body) }

  companion object {
    val json = RoutinesClient.json

    fun parse(text: String): PieceChange? = runCatching { json.decodeFromString<PieceChange>(text) }.getOrNull()

    fun chooseBody(kind: String, who: String?): String = JsonObject(mapOf("kind" to JsonPrimitive(kind), "who" to (who?.let { JsonPrimitive(it) } ?: JsonNull))).toString()
  }
}
