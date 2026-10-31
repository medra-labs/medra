package dev.medra.app.alarm

import dev.medra.app.data.Connection
import dev.medra.app.data.Reply
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/** What came of a write: what the server read back, or why not in its words, or that it could not be reached. */
sealed interface AlarmAnswer<out T> {
  data class Done<T>(val value: T) : AlarmAnswer<T>
  data class Refused(val message: String) : AlarmAnswer<Nothing>
  data object Unreached : AlarmAnswer<Nothing>
}

/** The Despertador's alarms on the person's server (services/src/medra/alarms.py), through the one connection. */
class AlarmsClient(private val connection: Connection = Connection.shared()) {
  suspend fun list(): AlarmList? = connection.request("GET", PATH)?.takeIf { it.code == 200 }?.let { parseList(it.body) }

  suspend fun actions(): ActionCatalogue? =
    connection.request("GET", "$PATH/actions")?.takeIf { it.code == 200 }?.let { runCatching { alarmsJson.decodeFromString(ActionCatalogue.serializer(), it.body) }.getOrNull() }

  suspend fun create(alarm: Alarm): AlarmAnswer<Alarm> = answer(connection.request("POST", PATH, body(alarm))) { parseAlarm(it) }

  suspend fun save(alarm: Alarm): AlarmAnswer<Alarm> =
    if (alarm.id.isEmpty()) create(alarm) else answer(connection.request("PUT", "$PATH/${alarm.id}", body(alarm))) { parseAlarm(it) }

  suspend fun delete(id: String): AlarmAnswer<String> = answer(connection.request("DELETE", "$PATH/$id")) { id }

  suspend fun skip(id: String, undo: Boolean): AlarmAnswer<Alarm> =
    answer(connection.request("POST", "$PATH/$id/skip", JsonObject(mapOf("undo" to JsonPrimitive(undo))).toString())) { parseAlarm(it) }

  /** Asks the Despertador's agent for a change of norms; it can take a while, since a model writes it. */
  suspend fun talk(id: String, ask: String): AlarmAnswer<Proposal> =
    answer(connection.request("POST", "$PATH/$id/talk", JsonObject(mapOf("ask" to JsonPrimitive(ask))).toString(), readTimeoutMillis = 90_000)) {
      alarmsJson.decodeFromString(Proposal.serializer(), it)
    }

  suspend fun apply(id: String, proposal: String): AlarmAnswer<Alarm> = answer(connection.request("POST", "$PATH/$id/talk/$proposal/apply")) { parseAlarm(it) }

  /** The voices "Buenos días" is said with, in the order they are tried. */
  suspend fun voices(): SpeechVoices? =
    connection.request("GET", "$PATH/speech/voices")?.takeIf { it.code == 200 && it.keptAt == null }?.let { runCatching { alarmsJson.decodeFromString(SpeechVoices.serializer(), it.body) }.getOrNull() }

  /** "Buenos días" written now, to hear it: the same words a dismissed alarm gets, without a night. */
  suspend fun trySpeech(id: String): AlarmAnswer<SpeechReply> =
    answer(connection.request("POST", "$PATH/$id/speech/try", "{}", readTimeoutMillis = 90_000)) { alarmsJson.decodeFromString(SpeechReply.serializer(), it) }

  /** The alarm's ring was dismissed on this phone: the server writes "Buenos días" and says where it is said. */
  suspend fun dismissed(id: String, night: String): AlarmAnswer<SpeechReply> {
    val body = JsonObject(mapOf("night_id" to JsonPrimitive(night), "where" to JsonPrimitive("phone"))).toString()
    return answer(connection.request("POST", "$PATH/$id/dismissed", body, readTimeoutMillis = 90_000)) { alarmsJson.decodeFromString(SpeechReply.serializer(), it) }
  }

  companion object {
    const val PATH = "/alarms"

    fun body(alarm: Alarm): String = alarmsJson.encodeToString(AlarmIn.serializer(), alarm.toIn())

    fun parseList(text: String): AlarmList? = runCatching { alarmsJson.decodeFromString(AlarmList.serializer(), text) }.getOrNull()

    fun parseAlarm(text: String): Alarm = alarmsJson.decodeFromString(Alarm.serializer(), text)

    fun parseRings(text: String): RingList? = runCatching { alarmsJson.decodeFromString(RingList.serializer(), text) }.getOrNull()

    /** A reply as an answer: 2xx read with [read], anything else the server's words (FastAPI's `detail`). */
    fun <T> answer(reply: Reply?, read: (String) -> T): AlarmAnswer<T> {
      reply ?: return AlarmAnswer.Unreached
      if (reply.keptAt != null) return AlarmAnswer.Unreached
      if (reply.code in 200..299) return runCatching { AlarmAnswer.Done(read(reply.body)) }.getOrElse { AlarmAnswer.Refused("") }
      val detail = runCatching { alarmsJson.parseToJsonElement(reply.body).jsonObject["detail"] }.getOrNull()
      val message = (detail as? JsonPrimitive)?.contentOrNull ?: ((detail as? JsonObject)?.get("message") as? JsonPrimitive)?.contentOrNull.orEmpty()
      return AlarmAnswer.Refused(message)
    }
  }
}
