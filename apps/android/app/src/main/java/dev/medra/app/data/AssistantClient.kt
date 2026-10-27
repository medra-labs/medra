package dev.medra.app.data

import dev.medra.app.settings.AssistantSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.intOrNull

/** What the backend says while it writes a screen (services/README.md). */
sealed interface AssistantEvent {
  data class Delta(val text: String) : AssistantEvent
  /** The text so far is discarded and other text follows, for [cause]. What it showed stays until the new text replaces it (data/Held.kt). */
  data class Retry(val cause: RetryCause = RetryCause.Unknown) : AssistantEvent
  /** A line saying what the assistant is doing while it works, such as looking at the weather. */
  /**
   * [nested] is a step of a sub-agent's run inside this turn (the app maker, which the agent handed a job to): the
   * backend sets the event's `parent`, and the phone shows it under the step that started it.
   */
  data class Status(val text: String, val nested: Boolean = false, val run: String? = null) : AssistantEvent
  /**
   * Another of the person's agents starts on a task the turn's agent (or one working for it) handed over: its run [run],
   * nested under [parent], with who it is. Its steps follow as nested statuses of [run] (services/src/medra/harness/delegation.py).
   * [title] is what the person reads above its work: the short title the caller gave the task (a log from before titles has the task).
   */
  data class WorkStart(val run: String, val parent: String?, val helper: Helper, val title: String = "") : AssistantEvent
  /**
   * One of the app maker's roles (planner, builder) starts its run [run] inside the call of [parent] that made or changes
   * an app (services/src/medra/maker/agent.py, role_started). [title] is that call's status line. Its steps, questions and
   * end follow with the same run, so they hang on the call by id wherever the log is read from.
   */
  data class RoleStart(val run: String, val parent: String?, val role: String, val title: String = "") : AssistantEvent
  /**
   * A nested run ended: [ok] when it gave an answer, and its first line ([said]). The app maker's roles end the same way,
   * with their [role] and, when the builder delivered nothing, [why] ("steps", "timeout", "error", "not_delivered").
   */
  data class WorkEnd(val run: String, val ok: Boolean, val said: String = "", val role: String? = null, val why: String? = null) : AssistantEvent
  /**
   * A call the agent makes before its words, as the server names it (`step`): [line] says what this call does in the
   * person's words ("Leer tu nota Compra"). [nested] is a call of a sub-agent's run, which its own block shows.
   */
  data class Step(val id: String, val tool: String, val title: String, val line: String, val nested: Boolean = false) : AssistantEvent
  /** The person wrote [text] while the turn worked: it waits, as [id], until an agent reads it at its next step. */
  data class Steer(val text: String, val id: String? = null) : AssistantEvent
  /** An agent read the waiting lines [ids]. */
  data class SteerRead(val ids: List<String>) : AssistantEvent
  /** The person took back the waiting line [id] before any agent read it. */
  data class SteerRemoved(val id: String) : AssistantEvent
  /** Directions the working agent offers, for the person to steer it with a tap. */
  data class Nudges(val options: List<String>) : AssistantEvent
  /**
   * The assistant wants to use something that needs the person's yes, and waits for it. [effect] (read, write or external)
   * and [undoable] say what the call does to the world when the backend tells; a question that does not say asks once.
   */
  data class Ask(
    val id: String,
    val title: String,
    val detail: String,
    val effect: String? = null,
    val undoable: Boolean? = null,
    /** A question with answers of its own (a question card or a plan), asked by a tool while it runs; null for a permission. */
    val card: AskCard? = null,
    /** The words of the answer that keeps the yes for what the call reaches ("Siempre en Agua"), when it can be kept. */
    val always: String? = null,
    /** The words of the answer that keeps the no ("Nunca"), when it can be kept: the first time a phone action comes up. */
    val never: String? = null,
  ) : AssistantEvent
  /** The agent offers something at the end of its answer, just before [Done]: today an app made from a template. */
  data class Offer(val offer: AppOffer) : AssistantEvent
  /**
   * An app was made ([changed] false) or changed by a tool in this turn, as soon as it was: the conversation shows its card.
   * [logged] is an entry logged in it or taken out.
   */
  data class App(val app: MedraApp, val changed: Boolean = false, val logged: Boolean = false) : AssistantEvent
  /** Something else a tool did in this turn (a note written, a reminder set, a search), as soon as it did. */
  data class Card(val card: ChatCard) : AssistantEvent
  data class Done(val text: String) : AssistantEvent
  /** What the person said, as the server's log has it: it starts a turn. */
  data class Message(val text: String) : AssistantEvent
  /**
   * The person's answer to the question [id], once the server has it (or the wait ran out: a no). [answer] is the answer to
   * a card ([Ask.card]) as the server has it, read against its card by [AskCards.answer].
   */
  data class Answered(
    val id: String,
    val allow: Boolean,
    val answer: JsonObject? = null,
    val always: Boolean = false,
    /** The no was kept: the person chose "Nunca". */
    val never: Boolean = false,
    /** A phone action the phone did later, from the server's queue, after the turn had moved on. */
    val late: Boolean = false,
    /** No answer came in time: the wait ran out, or a queued action's time passed before the phone could do it. */
    val expired: Boolean = false,
  ) : AssistantEvent
  /** The turn was stopped on request. */
  data object Stopped : AssistantEvent
  /**
   * An agent's run on the phone screen stopped on its own (services/src/medra/tools/screen.py): [why] is a code the phone
   * words (`checker`, `not_granted`, `excluded`, `never`, `steps`), with the app in front ([pkg]) and the field the checker
   * found wrong ([field]) when there are.
   */
  data class ScreenStop(val why: String, val pkg: String? = null, val field: String? = null) : AssistantEvent
  /** The person made the offer [id] on the phone; [app] is what it became. Kept in the log so it is drawn again as made. */
  data class OfferMade(val id: String, val app: MedraApp?) : AssistantEvent
  /** The person turned the offer [id] down. */
  data class OfferDeclined(val id: String) : AssistantEvent
  /** The person chose [label] in [group] of the screen of the conversation's turn [turn] (0 is the first), which asked the agent. */
  data class Chose(val turn: Int, val group: String, val label: String) : AssistantEvent
  /** The person opened the page [page], titled [title], from the screen of the conversation's turn [turn] (0 is the first). */
  data class Opened(val turn: Int, val page: String, val title: String) : AssistantEvent
  /** The screen of turn [turn] as the model changed it after a choice: its whole text. Only in logs from before a tap answered as a new message; nothing writes it now. */
  data class Edited(val turn: Int, val text: String) : AssistantEvent
  /**
   * The conversation's title, as the server named it or as the person did ([by]: model, fallback, app, plan or person). It
   * comes in the background, often after the answer, and a better one may replace it later.
   */
  data class Title(val title: String, val by: String) : AssistantEvent
  /** [message] is the backend's own, or null when the assistant could not be reached or did not answer. */
  /** The turn failed. [cause] is the server's reason (`interrupted`: a restart cut it); the person reads the phone's own words for it (turnFailedWords). */
  data class Failed(val message: String?, val cause: String? = null) : AssistantEvent
  /** The agent cannot answer: it is paused (409) or it is no longer the person's (404). */
  data class Unavailable(val paused: Boolean) : AssistantEvent
  /** The person attached a file to the conversation: its name, kind and size, never its text. */
  data class Attachment(val file: ChatFile) : AssistantEvent
  /** A file was taken out of the conversation. */
  data class AttachmentRemoved(val id: String) : AssistantEvent
}

data class Turn(val role: String, val content: String)

/** Another of the person's agents working inside a turn: who it is, as its block shows it. */
data class Helper(val id: String, val name: String, val icon: String?)

/** A turn started on the server: its conversation, and the number of the log's event just before the person's message. */
data class Started(val conversation: String, val run: String, val after: Long)

/** What starting a turn came to: started, refused because the agent is paused or gone, or not reached. */
sealed interface Start {
  data class Ok(val started: Started) : Start
  data class Unavailable(val paused: Boolean) : Start
  data object Failed : Start
}

/** One event of a conversation's log on the server, with its number. */
data class Logged(val seq: Long, val event: AssistantEvent)

/** Asks the backend and gives back its server-sent events as they arrive. */
class AssistantClient(private val connection: Connection = Connection.shared(), private val settings: AssistantSettings = AssistantSettings()) {
  /** One answer streamed outside a conversation's log, from [history]. Conversations run on the server (start, follow). */
  fun chat(message: String, history: List<Turn>, agent: String = settings.agent): Flow<AssistantEvent> =
    flow {
      val body = JsonObject(
        mapOf(
          "message" to JsonPrimitive(message),
          "agent" to JsonPrimitive(agent),
          // The phone's language only breaks a tie: the assistant follows the language of each message.
          "locale" to JsonPrimitive(java.util.Locale.getDefault().toLanguageTag()),
          "history" to JsonArray(history.map { JsonObject(mapOf("role" to JsonPrimitive(it.role), "content" to JsonPrimitive(it.content))) }),
        ),
      ).toString()
      val call = connection.open("/chat", "POST", readTimeoutMillis = settings.chatReadTimeoutMillis)
      if (call == null) {
        emit(AssistantEvent.Failed(null))
        return@flow
      }
      call.doOutput = true
      call.setRequestProperty("content-type", "application/json")
      call.setRequestProperty("accept", "text/event-stream")
      try {
        call.outputStream.use { it.write(body.toByteArray()) }
        // Stopping the answer closes the connection, which ends the read that waits for the next line.
        currentCoroutineContext()[Job]?.invokeOnCompletion { call.disconnect() }
        val code = connection.status(call)
        if (code != 200) {
          emit(if (code == 409 || code == 404) AssistantEvent.Unavailable(paused = code == 409) else AssistantEvent.Failed(null))
          return@flow
        }
        call.inputStream.bufferedReader().useLines { lines ->
          for (line in lines) event(line)?.let { emit(it) }
        }
      } catch (e: java.io.IOException) {
        connection.failed()
        emit(AssistantEvent.Failed(null))
      } finally {
        call.disconnect()
      }
    }.flowOn(Dispatchers.IO)

  /**
   * Starts a turn on the server (docs/DECISIONS.md, turns run on the server). [conversation] is null for a new one, which the
   * server names. [seed] is the history of a conversation the server does not have yet, sent once. [app] is the app the
   * conversation is opened from (Medra inside an app): the agent gets it in context and the server marks the conversation.
   */
  suspend fun start(message: String, conversation: String?, seed: List<Turn>, agent: String = settings.agent, app: String? = null, incognito: Boolean = false): Start {
    val body = JsonObject(
      buildMap {
        put("message", JsonPrimitive(message))
        put("agent", JsonPrimitive(agent))
        put("locale", JsonPrimitive(java.util.Locale.getDefault().toLanguageTag()))
        conversation?.let { put("conversation", JsonPrimitive(it)) }
        app?.let { put("app", JsonPrimitive(it)) }
        if (incognito) put("incognito", JsonPrimitive(true))
        if (seed.isNotEmpty()) put("history", JsonArray(seed.map { JsonObject(mapOf("role" to JsonPrimitive(it.role), "content" to JsonPrimitive(it.content))) }))
      },
    ).toString()
    val reply = connection.request("POST", "/runs", body) ?: return Start.Failed
    return when (reply.code) {
      200 -> runCatching { Json.parseToJsonElement(reply.body).jsonObject }.getOrNull()?.let { o ->
        Start.Ok(Started(o.getValue("conversation").jsonPrimitive.content, o["run"]?.jsonPrimitive?.contentOrNull.orEmpty(), o["after"]?.jsonPrimitive?.longOrNull ?: 0))
      } ?: Start.Failed
      404 -> Start.Unavailable(paused = false)
      409 -> Start.Unavailable(paused = reply.body.contains("paused"))
      else -> Start.Failed
    }
  }

  /**
   * The conversation's log after event [after], and then each new event while its turn runs. The flow ends when the server
   * has given everything and nothing runs; it throws [java.io.IOException] when the connection is lost, so the caller can
   * read on from the last number it saw.
   */
  fun follow(conversation: String, after: Long, keep: Boolean = true): Flow<Logged> =
    flow {
      // [keep] false reads what the log has now and stops, even while a turn runs.
      // An empty id names no conversation: there is no log to read, so nothing is asked.
      val path = conversationPath(conversation, "/events?after=$after" + if (keep) "" else "&follow=false") ?: return@flow
      val call = connection.open(path, "GET", readTimeoutMillis = settings.chatReadTimeoutMillis) ?: throw java.io.IOException("no server")
      call.setRequestProperty("accept", "text/event-stream")
      try {
        currentCoroutineContext()[Job]?.invokeOnCompletion { call.disconnect() }
        val code = connection.status(call)
        if (code == 404) return@flow
        if (code != 200) throw java.io.IOException("status $code")
        call.inputStream.bufferedReader().useLines { lines -> for (line in lines) logged(line)?.let { emit(it) } }
      } catch (e: java.io.IOException) {
        connection.failed()
        throw e
      } finally {
        call.disconnect()
      }
    }.flowOn(Dispatchers.IO)

  /** Keeps in the conversation's log what the person decided on the phone about something a turn showed. */
  suspend fun record(conversation: String, type: String, data: JsonObject): Boolean =
    connection.request("POST", conversationPath(conversation, "/events") ?: return false, JsonObject(mapOf("type" to JsonPrimitive(type), "data" to data)).toString())?.code == 200

  /** The conversations the server keeps, newest first, or null when it could not be asked. */
  suspend fun conversations(): List<ServerConversation>? {
    val reply = connection.request("GET", "/conversations") ?: return null
    if (reply.code != 200) return null
    val rows = runCatching { Json.parseToJsonElement(reply.body).jsonObject["conversations"] as? JsonArray }.getOrNull() ?: return null
    return rows.mapNotNull { row -> (row as? JsonObject)?.let(::serverConversation) }
  }

  /** The titles of the conversations the server keeps, or null when it could not be asked. */
  suspend fun titles(): List<ServerTitle>? = conversations()?.mapNotNull { c -> c.title?.let { ServerTitle(c.id, it, c.by) } }

  /**
   * The person names the conversation: their name wins over any the server gives it, now and later. The title as the
   * server kept it, or null when it could not.
   */
  /** Deletes an incognito conversation on the server, as it closes. True when the server took it. */
  suspend fun forget(conversation: String): Boolean = connection.request("DELETE", conversationPath(conversation) ?: return false)?.code == 200

  /**
   * The person deleted the conversation on the phone: the server forgets what memory made of it (its summaries and the
   * note proposals from them) and keeps its log. True only when the server said it did.
   */
  suspend fun forgetMemory(conversation: String): Boolean {
    val reply = connection.request("DELETE", conversationPath(conversation, "/memory") ?: return false) ?: return false
    return reply.code == 200 && runCatching { (Json.parseToJsonElement(reply.body).jsonObject["ok"] as? JsonPrimitive)?.content == "true" }.getOrDefault(false)
  }

  /** A few requests an empty conversation with [agent] offers, in the phone's language; null when the server was not reached. */
  suspend fun examples(agent: String): List<Example>? {
    val lang = java.util.Locale.getDefault().toLanguageTag()
    val reply = connection.request("GET", "/examples?agent=" + java.net.URLEncoder.encode(agent, "UTF-8") + "&lang=" + java.net.URLEncoder.encode(lang, "UTF-8")) ?: return null
    if (reply.code != 200) return null
    return runCatching { examplesOf(reply.body) }.getOrNull()
  }

  suspend fun rename(conversation: String, title: String): ServerTitle? {
    val reply = connection.request("POST", conversationPath(conversation, "/title") ?: return null, JsonObject(mapOf("title" to JsonPrimitive(title))).toString()) ?: return null
    if (reply.code != 200) return null
    return runCatching { Json.parseToJsonElement(reply.body).jsonObject }.getOrNull()?.let(::serverTitle)
  }

  private fun serverConversation(o: JsonObject): ServerConversation? {
    val id = o["id"]?.jsonPrimitive?.contentOrNull ?: return null
    return ServerConversation(
      id,
      o["title"]?.jsonPrimitive?.contentOrNull,
      o["by"]?.jsonPrimitive?.contentOrNull.orEmpty(),
      o["updated"]?.jsonPrimitive?.longOrNull ?: 0L,
      o["agent"]?.jsonPrimitive?.contentOrNull,
      o["app"]?.jsonPrimitive?.contentOrNull,
    )
  }

  private fun serverTitle(o: JsonObject): ServerTitle? {
    val id = o["id"]?.jsonPrimitive?.contentOrNull ?: return null
    val title = o["title"]?.jsonPrimitive?.contentOrNull ?: return null
    return ServerTitle(id, title, o["by"]?.jsonPrimitive?.contentOrNull.orEmpty())
  }

  /**
   * Gives the conversation's running turn [text], written while it works: the server keeps it in the log and the agent
   * reads it at its next step. Its id on the server, or null when it was not taken (nothing runs any more, or the turn
   * took as many as it may): then it waits on the phone for the next message.
   */
  suspend fun steer(conversation: String, text: String): String? =
    connection.request("POST", conversationPath(conversation, "/steer") ?: return null, JsonObject(mapOf("text" to JsonPrimitive(text))).toString())
      ?.takeIf { it.code == 200 }?.let { runCatching { Json.parseToJsonElement(it.body).jsonObject["id"]?.jsonPrimitive?.contentOrNull }.getOrNull() }

  /** Takes back a waiting line. True when it was taken back; false when an agent had already read it, or the server was not reached. */
  suspend fun unsteer(conversation: String, id: String): Boolean =
    connection.request("DELETE", conversationPath(conversation, "/steer/$id") ?: return false)?.code == 200

  /** Asks the server to stop the conversation's turn. Leaving the screen does not stop it. */
  suspend fun stop(conversation: String): Boolean = connection.request("POST", conversationPath(conversation, "/stop") ?: return false, "{}")?.code == 200

  /** The person's answer to a card ([AssistantEvent.Ask.card]): what they chose, or what they said to a plan. */
  suspend fun answer(id: String, answer: CardAnswer): Boolean =
    connection.request("POST", "/approve", JsonObject(mapOf("id" to JsonPrimitive(id), "answer" to AskCards.json(answer))).toString())?.code == 200

  /**
   * Whether a turn still waits on the question [id]: asked before the phone performs an action ([AskCard.Phone]), so one
   * read again from the log, already done or given up, is never done twice. Null when the server could not be asked.
   */
  suspend fun waiting(id: String): Boolean? {
    val reply = connection.request("GET", "/approve/" + java.net.URLEncoder.encode(id, "UTF-8")) ?: return null
    if (reply.code != 200) return null
    return runCatching { Json.parseToJsonElement(reply.body).jsonObject["waiting"]?.jsonPrimitive?.booleanOrNull }.getOrNull()
  }

  /**
   * The phone actions that wait for the phone on the server (`GET /phone/actions`), oldest first; null when the server
   * could not be asked. A row this phone cannot read is left out.
   */
  suspend fun phoneActions(): List<dev.medra.app.phone.QueuedAction>? {
    val reply = connection.request("GET", "/phone/actions") ?: return null
    if (reply.code != 200) return null
    return runCatching { queuedActions(reply.body) }.getOrNull()
  }

  /** The person's answer to an [AssistantEvent.Ask] ([AskReply]). True when the server took it. */
  suspend fun answer(id: String, reply: AskReply): Boolean =
    // When it does not arrive, the turn waiting for the answer times out and counts it as a no.
    connection.request("POST", "/approve", approveBody(id, reply))?.code == 200

  companion object {
    /**
     * The path of conversation [id], followed by [rest]; null for an empty id, which names no conversation (the server's
     * away list gives "" for a routine's run that has none, services/src/medra/wake/away.py). Every request about one
     * conversation goes through here, so none is ever sent to `/conversations//...`.
     */
    fun conversationPath(id: String, rest: String = ""): String? = if (id.isBlank()) null else "/conversations/$id$rest"

    /** The body of `POST /approve` for every answer a question can get: a yes or a no, kept or not. */
    fun approveBody(id: String, reply: AskReply): String =
      JsonObject(
        buildMap {
          put("id", JsonPrimitive(id))
          put("allow", JsonPrimitive(reply.allow))
          if (reply == AskReply.Always) put("always", JsonPrimitive(true))
          if (reply == AskReply.Never) put("never", JsonPrimitive(true))
        },
      ).toString()

    /** The rows of `GET /phone/actions`, each read by the same reader as an `ask` of a phone action. */
    fun queuedActions(body: String): List<dev.medra.app.phone.QueuedAction> =
      ((Json.parseToJsonElement(body).jsonObject["actions"]) as? JsonArray).orEmpty().mapNotNull { row ->
        val o = row as? JsonObject ?: return@mapNotNull null
        val id = o["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        dev.medra.app.phone.PhoneAction.of(o)?.let { dev.medra.app.phone.QueuedAction(id, o["conversation"]?.jsonPrimitive?.contentOrNull.orEmpty(), it) }
      }

    /** One line of a conversation's log: an event with its number. A ping, or an event this phone does not know, is null. */
    fun logged(line: String): Logged? {
      if (!line.startsWith("data: ")) return null
      val seq = runCatching { Json.parseToJsonElement(line.removePrefix("data: ")).jsonObject["seq"]?.jsonPrimitive?.longOrNull }.getOrNull() ?: return null
      return event(line)?.let { Logged(seq, it) }
    }

    /**
     * One line of the stream: a `data:` line holds an event, anything else is a blank separator. An event of a kind this
     * phone does not know, or one it cannot read, is null, so a newer server never breaks the conversation.
     */
    fun event(line: String): AssistantEvent? {
      if (!line.startsWith("data: ")) return null
      return runCatching { read(line) }.getOrNull()
    }

    private fun read(line: String): AssistantEvent? {
      val o = Json.parseToJsonElement(line.removePrefix("data: ")).jsonObject
      val text = o["text"]?.jsonPrimitive?.contentOrNull.orEmpty()
      return when (o["type"]?.jsonPrimitive?.content) {
        "delta" -> AssistantEvent.Delta(text)
        "retry" -> AssistantEvent.Retry(RetryCause.of(text))
        "status" -> {
          val parent = o["parent"]?.jsonPrimitive?.contentOrNull
          AssistantEvent.Status(text, nested = parent != null, run = if (parent != null) o["run"]?.jsonPrimitive?.contentOrNull else null)
        }
        "work_start" -> runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull()?.let { d ->
          val run = o["run"]?.jsonPrimitive?.contentOrNull
          val id = d["agent"]?.jsonPrimitive?.contentOrNull
          val role = d["role"]?.jsonPrimitive?.contentOrNull
          if (run == null) null
          else if (id == null && role != null) AssistantEvent.RoleStart(run, o["parent"]?.jsonPrimitive?.contentOrNull, role, d["title"]?.jsonPrimitive?.contentOrNull.orEmpty())
          else if (id == null) null
          else AssistantEvent.WorkStart(
            run,
            o["parent"]?.jsonPrimitive?.contentOrNull,
            Helper(id, d["name"]?.jsonPrimitive?.contentOrNull ?: id, d["icon"]?.jsonPrimitive?.contentOrNull),
            (d["title"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: d["task"]?.jsonPrimitive?.contentOrNull).orEmpty(),
          )
        }
        "work_end" -> o["run"]?.jsonPrimitive?.contentOrNull?.let { run ->
          val d = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull()
          AssistantEvent.WorkEnd(
            run,
            d?.get("ok")?.jsonPrimitive?.booleanOrNull ?: false,
            d?.get("said")?.jsonPrimitive?.contentOrNull.orEmpty(),
            d?.get("role")?.jsonPrimitive?.contentOrNull,
            d?.get("why")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() },
          )
        }
        "step" -> runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull()?.let { d ->
          val line = d["line"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: d["title"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
          line?.let { AssistantEvent.Step(d["id"]?.jsonPrimitive?.contentOrNull.orEmpty(), d["tool"]?.jsonPrimitive?.contentOrNull.orEmpty(), d["title"]?.jsonPrimitive?.contentOrNull.orEmpty(), it, nested = o["parent"] != null) }
        }
        "steer" -> runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull()?.let { d ->
          d["text"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let { AssistantEvent.Steer(it, d["id"]?.jsonPrimitive?.contentOrNull) }
        }
        "steer_read" -> runCatching { Json.parseToJsonElement(text).jsonObject["ids"] as? JsonArray }.getOrNull()
          ?.mapNotNull { it.jsonPrimitive.contentOrNull }?.let { AssistantEvent.SteerRead(it) }
        "steer_removed" -> runCatching { Json.parseToJsonElement(text).jsonObject["id"]?.jsonPrimitive?.contentOrNull }.getOrNull()?.let { AssistantEvent.SteerRemoved(it) }
        "nudges" -> runCatching { Json.parseToJsonElement(text).jsonObject["options"] as? JsonArray }.getOrNull()
          ?.mapNotNull { it.jsonPrimitive.contentOrNull?.takeIf(String::isNotBlank) }?.let { AssistantEvent.Nudges(it) }
        "ask" -> Json.parseToJsonElement(text).jsonObject.let {
          AssistantEvent.Ask(
            it.getValue("id").jsonPrimitive.content,
            it["title"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            it["detail"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            it["effect"]?.jsonPrimitive?.contentOrNull,
            it["undoable"]?.jsonPrimitive?.booleanOrNull,
            AskCards.card(it),
            it["always"]?.jsonPrimitive?.contentOrNull?.takeIf { a -> a.isNotBlank() },
            it["never"]?.jsonPrimitive?.contentOrNull?.takeIf { a -> a.isNotBlank() },
          )
        }
        "screen_stop" -> runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull()?.let { d ->
          d["why"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let {
            AssistantEvent.ScreenStop(it, d["package"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank), d["field"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank))
          }
        }
        "offer" -> MedraAppsClient.offer(text)?.let { AssistantEvent.Offer(it) }
        "app" -> runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull()?.takeIf { it["id"] != null }?.let {
          val action = it["action"]?.jsonPrimitive?.contentOrNull
          AssistantEvent.App(MedraAppsClient.app(it), changed = action == "changed" || action == "logged", logged = action == "logged")
        }
        "card" -> runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull()?.let(ChatCards::of)?.let { AssistantEvent.Card(it) }
        "done" -> AssistantEvent.Done(text)
        "message" -> AssistantEvent.Message(text)
        "stopped" -> AssistantEvent.Stopped
        "offer_made" -> runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull()?.let { o ->
          AssistantEvent.OfferMade(o["id"]?.jsonPrimitive?.contentOrNull.orEmpty(), (o["app"] as? JsonObject)?.takeIf { it["id"] != null }?.let { MedraAppsClient.app(it) })
        }
        "offer_declined" -> runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull()?.let { AssistantEvent.OfferDeclined(it["id"]?.jsonPrimitive?.contentOrNull.orEmpty()) }
        "chose" -> runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull()?.let { o ->
          val turn = o["turn"]?.jsonPrimitive?.intOrNull
          val group = o["group"]?.jsonPrimitive?.contentOrNull
          val label = o["label"]?.jsonPrimitive?.contentOrNull
          if (turn == null || group == null || label == null) null else AssistantEvent.Chose(turn, group, label)
        }
        "opened" -> runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull()?.let { o ->
          val turn = o["turn"]?.jsonPrimitive?.intOrNull
          val page = o["page"]?.jsonPrimitive?.contentOrNull
          val title = o["title"]?.jsonPrimitive?.contentOrNull
          if (turn == null || page == null || title.isNullOrBlank()) null else AssistantEvent.Opened(turn, page, title)
        }
        "edited" -> runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull()?.let { o ->
          val turn = o["turn"]?.jsonPrimitive?.intOrNull
          val edited = o["text"]?.jsonPrimitive?.contentOrNull
          if (turn == null || edited == null) null else AssistantEvent.Edited(turn, edited)
        }
        "title" -> runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull()?.let { o ->
          val title = o["title"]?.jsonPrimitive?.contentOrNull
          if (title.isNullOrBlank()) null else AssistantEvent.Title(title, o["by"]?.jsonPrimitive?.contentOrNull.orEmpty())
        }
        "answered" -> runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull()?.let {
          AssistantEvent.Answered(
            it["id"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            it["allow"]?.jsonPrimitive?.booleanOrNull ?: false,
            it["answer"] as? JsonObject,
            it["always"]?.jsonPrimitive?.booleanOrNull ?: false,
            it["never"]?.jsonPrimitive?.booleanOrNull ?: false,
            it["late"]?.jsonPrimitive?.booleanOrNull ?: false,
            // `expired` is a word on the server ("expired", "restart"); any of them means no answer came.
            (it["expired"] as? JsonPrimitive)?.let { e -> e.booleanOrNull ?: e.contentOrNull?.isNotBlank() } ?: false,
          )
        }
        "error" -> AssistantEvent.Failed(text, o["cause"]?.jsonPrimitive?.contentOrNull)
        "attachment" -> ChatFile.of(Json.parseToJsonElement(text).jsonObject)?.let { AssistantEvent.Attachment(it) }
        "attachment_removed" -> Json.parseToJsonElement(text).jsonObject["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let { AssistantEvent.AttachmentRemoved(it) }
        else -> null
      }
    }
  }
}
