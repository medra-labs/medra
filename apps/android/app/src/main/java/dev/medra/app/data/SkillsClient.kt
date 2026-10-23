package dev.medra.app.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.text.Normalizer
import java.util.Locale

/**
 * A skill as the server's change book lists it (services/src/medra/adapt/book.py): its [name], what it does
 * ([description]) and, read one by one, its guide ([body]). [shipped] ships with the server; [own] is in the person's own
 * folder, which is theirs or their copy of a shipped one. [agents] are the ids of the agents that have it.
 */
data class Skill(
  val name: String,
  val description: String,
  val archived: Boolean = false,
  val own: Boolean = false,
  val shipped: Boolean = false,
  val agents: List<String> = emptyList(),
  val versions: Int = 0,
  val body: String? = null,
  /** The words a skill that ships with Medra has in the person's language ("Creador de apps"); null for any other. */
  val title: String? = null,
) {
  /** What the screen calls it: its own title, or its name as words. */
  val shownTitle: String get() = title?.takeIf { it.isNotBlank() } ?: SkillsClient.title(name)

  /** A shipped skill the person changed: their copy is used instead of it. */
  val edited: Boolean get() = shipped && own
}

/** What came of writing a skill: the skill as the server read it back, or why it was not kept. */
sealed interface SkillAnswer {
  data class Kept(val skill: Skill) : SkillAnswer

  /** The server said what to correct (a name it does not take, a guide that is too long, nothing changed). */
  data class Refused(val why: String?) : SkillAnswer

  data object Unreachable : SkillAnswer
}

/** Reads the person's skills and writes them, through the same change book an agent's change goes through. */
class SkillsClient(private val connection: Connection = Connection.shared()) {
  /** Every skill, archived ones included; null when the server cannot be reached. */
  suspend fun list(): List<Skill>? =
    connection.request("GET", "/skills?lang=${Locale.getDefault().language}")?.takeIf { it.code == 200 }?.let { runCatching { skills(it.body) }.getOrNull() }

  /** One skill with its guide; null when it is not there or the server cannot be reached. */
  suspend fun get(name: String): Skill? =
    connection.request("GET", "/skills/$name?lang=${Locale.getDefault().language}")?.takeIf { it.code == 200 }?.let { runCatching { skill(Json.parseToJsonElement(it.body).jsonObject) }.getOrNull() }

  /** Writes a new skill or a new version of one; a shipped one gets the person's own copy. */
  suspend fun write(name: String, description: String, body: String, agents: List<String> = emptyList()): SkillAnswer {
    val reply = connection.request("POST", "/skills?lang=${Locale.getDefault().language}", writeBody(name, description, body, agents)) ?: return SkillAnswer.Unreachable
    if (reply.code == 200) return runCatching { SkillAnswer.Kept(skill(Json.parseToJsonElement(reply.body).jsonObject)) }.getOrDefault(SkillAnswer.Refused(null))
    return SkillAnswer.Refused(runCatching { Json.parseToJsonElement(reply.body).jsonObject["detail"]?.jsonPrimitive?.contentOrNull }.getOrNull())
  }

  /** Archives it: no agent sees it any more and it is kept with its history. True once the server did it. */
  suspend fun archive(name: String): Boolean = connection.request("POST", "/skills/$name/archive", "{}")?.code == 200

  companion object {
    private val marks = Regex("\\p{Mn}+")

    /**
     * The name a skill is kept by, from what the person typed: lower case, without accents, words joined by dashes, as the
     * server takes it ("Entrevistas de trabajo" is `entrevistas-de-trabajo`).
     */
    fun nameOf(typed: String): String =
      marks.replace(Normalizer.normalize(typed.lowercase(Locale.ROOT), Normalizer.Form.NFD), "")
        .replace(Regex("[^a-z0-9]+"), "-").trim('-').take(64).trim('-')

    /** A skill's name as words for the screen: `job-interviews` reads "Job interviews". */
    fun title(name: String): String = name.replace('-', ' ').replaceFirstChar { it.titlecase(Locale.getDefault()) }

    fun writeBody(name: String, description: String, body: String, agents: List<String>): String =
      JsonObject(
        buildMap {
          put("name", JsonPrimitive(name))
          put("description", JsonPrimitive(description))
          put("body", JsonPrimitive(body))
          if (agents.isNotEmpty()) put("agents", JsonArray(agents.map(::JsonPrimitive)))
        },
      ).toString()

    fun skills(text: String): List<Skill> = Json.parseToJsonElement(text).jsonObject.getValue("skills").jsonArray.map { skill(it.jsonObject) }

    fun skill(o: JsonObject): Skill =
      Skill(
        name = o.getValue("name").jsonPrimitive.content,
        description = o["description"]?.jsonPrimitive?.contentOrNull.orEmpty(),
        archived = o["archived"]?.jsonPrimitive?.booleanOrNull ?: false,
        own = o["own"]?.jsonPrimitive?.booleanOrNull ?: false,
        shipped = o["shipped"]?.jsonPrimitive?.booleanOrNull ?: false,
        agents = (o["agents"] as? JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty(),
        versions = o["versions"]?.jsonPrimitive?.intOrNull ?: 0,
        body = o["body"]?.jsonPrimitive?.contentOrNull,
        title = (o["title"] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull,
      )
  }
}
