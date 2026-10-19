package dev.medra.app.data

import java.net.URLEncoder
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/** An agent as the memory names it: who read a note, or who changed it. */
@Serializable
data class MemoryAgent(val id: String, val name: String = id, val icon: String = "bot")

/** An agent that read or wrote a note, and the last time it did. */
@Serializable
data class NoteUser(val id: String, val name: String = id, val icon: String = "bot", val at: String = "")

/** The last change to a note: when and who, `person`, `agent` (with [agent]) or `outside` (by hand on the server); null when unknown. */
@Serializable
data class NoteChange(val at: String, val by: String? = null, val agent: MemoryAgent? = null)

/** One change in a note's log: what ([op]: `add`, `edit`, `delete`, `made`), which line (from 0), its text and what it said before. */
@Serializable
data class NoteLogEntry(
  val at: String,
  val by: String,
  val op: String,
  val line: Int? = null,
  val text: String? = null,
  val was: String? = null,
  val agent: MemoryAgent? = null,
)

/** A note as the listing shows it. */
@Serializable
data class NoteRow(
  val name: String,
  val group: String,
  @SerialName("first_line") val firstLine: String = "",
  val count: Int = 0,
  val changed: NoteChange? = null,
  @SerialName("used_by") val usedBy: List<NoteUser> = emptyList(),
)

@Serializable
data class MemoryGroup(val id: String, val title: String, val icon: String = "notebook-text", val notes: List<NoteRow> = emptyList())

/** What Medra knows about the person, by group; with [agent], only what that agent used. */
@Serializable
data class MemoryListing(val groups: List<MemoryGroup> = emptyList(), val agent: MemoryAgent? = null) {
  val empty: Boolean get() = groups.all { it.notes.isEmpty() }
}

/** One note: its lines as they are on the server, who used it, and its log, newest first. */
@Serializable
data class MemoryNote(
  val name: String,
  val group: String,
  @SerialName("first_line") val firstLine: String = "",
  val count: Int = 0,
  val changed: NoteChange? = null,
  @SerialName("used_by") val usedBy: List<NoteUser> = emptyList(),
  val lines: List<String> = emptyList(),
  val log: List<NoteLogEntry> = emptyList(),
)

/** One change the person makes to a line. [was] is the line as it was shown, so a note changed meanwhile is not overwritten. */
sealed interface LineChange {
  data class Edit(val at: Int, val text: String, val was: String) : LineChange
  data class Delete(val at: Int, val was: String) : LineChange
  data class Add(val text: String, val at: Int? = null) : LineChange

  fun body(): String =
    buildJsonObject {
      when (this@LineChange) {
        is Edit -> { put("op", "edit"); put("at", at); put("text", text); put("was", was) }
        is Delete -> { put("op", "delete"); put("at", at); put("was", was) }
        is Add -> { put("op", "add"); put("text", text); at?.let { put("at", it) } }
      }
    }.toString()
}

/** What came of a change: saved, refused because the note changed meanwhile (with it as it is now), refused, or no server. */
sealed interface NoteResult {
  data class Saved(val note: MemoryNote) : NoteResult
  data class Conflict(val note: MemoryNote) : NoteResult
  data class Refused(val why: String) : NoteResult
  data object Unreachable : NoteResult
}

/** Reads and changes what Medra knows about the person (services/README.md, "Memory"). */
class MemoryClient(private val connection: Connection = Connection.shared()) {
  suspend fun listing(agent: String? = null, lang: String? = null): MemoryListing? {
    val query = listOfNotNull(agent?.let { "agent=" + encode(it) }, lang?.let { "lang=" + encode(it) }).joinToString("&")
    return get("/memory" + if (query.isEmpty()) "" else "?$query")?.let { runCatching { parseListing(it) }.getOrNull() }
  }

  suspend fun note(name: String): MemoryNote? = get(path(name))?.let { runCatching { parseNote(it) }.getOrNull() }

  suspend fun change(name: String, change: LineChange): NoteResult = result(connection.request("POST", path(name) + "/lines", change.body()))

  private suspend fun get(path: String): String? = connection.request("GET", path)?.takeIf { it.code == 200 }?.body

  companion object {
    val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    fun encode(text: String): String = URLEncoder.encode(text, "UTF-8").replace("+", "%20")

    fun path(name: String): String = "/memory/notes/" + encode(name)

    fun parseListing(text: String): MemoryListing = json.decodeFromString(text)

    fun parseNote(text: String): MemoryNote = json.decodeFromString(text)

    /** A change's answer: the note, a 409 with the note as it is now, or the server's words. */
    fun result(reply: Reply?): NoteResult =
      when {
        reply == null -> NoteResult.Unreachable
        reply.code in 200..299 -> runCatching { NoteResult.Saved(parseNote(reply.body)) }.getOrDefault(NoteResult.Unreachable)
        reply.code == 409 -> runCatching {
          val detail = Json.parseToJsonElement(reply.body).jsonObject["detail"]
          val now = (detail as? JsonObject)?.get("note")
          if (now != null) NoteResult.Conflict(json.decodeFromJsonElement(MemoryNote.serializer(), now)) else NoteResult.Refused(((detail as? JsonPrimitive)?.content).orEmpty())
        }.getOrDefault(NoteResult.Refused(RoutinesClient.detailOf(reply.body)))
        else -> NoteResult.Refused(RoutinesClient.detailOf(reply.body))
      }
  }
}
