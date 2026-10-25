package dev.medra.app.ui.render.sandbox

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject

/** What came of a tool call an app's part made. */
sealed interface ToolAnswer {
  /** It ran: its answer as text, and the app's context now when the call changed the app. */
  data class Done(val result: String, val context: JsonObject? = null) : ToolAnswer

  /** The person has not said yet: [tool] is what to ask about ("network:api.open-meteo.com", "weather"). */
  /** [asks]: what this call does, in the words of a question ("despertarte a las 07:20 la próxima mañana"), when the tool has them. */
  data class Ask(val tool: String, val title: String, val effect: String, val detail: String? = null, val asks: String? = null) : ToolAnswer

  data object Denied : ToolAnswer

  data class Failed(val message: String) : ToolAnswer
}

/**
 * What a part's host gives it: the app's context and its tools. On a screen that is not an app (a chat answer) there is
 * no app, so [app] is null and every tool is refused.
 */
interface SandboxHost {
  /** `{app, params, data, words, reminder, grants}` as the backend sent them, or an empty object outside an app. */
  fun context(): JsonObject

  val app: String?

  suspend fun tools(): JsonElement

  suspend fun call(tool: String, args: JsonObject): ToolAnswer

  /** The person answered a question about [tool]: allow or deny, remembered with the app. */
  suspend fun grant(tool: String, allow: Boolean)

  /** The name of the person's app [id], for a question about reading its data; null when it is not known. */
  suspend fun appName(id: String): String? = null

  /**
   * What the server says of capability [id] for this app (its permission now and how the person set it), or null when the
   * app does not declare it or the server could not be asked: phone/Capabilities.kt reads null as denied.
   */
  suspend fun capability(id: String): dev.medra.app.phone.CapGrant? = null
}

/** The host for a part outside an app: it has the screen's variables and nothing else. */
object NoAppHost : SandboxHost {
  override fun context(): JsonObject = JsonObject(emptyMap())
  override val app: String? = null
  override suspend fun tools(): JsonElement = JsonArray(emptyList())
  override suspend fun call(tool: String, args: JsonObject): ToolAnswer = ToolAnswer.Failed("only an app's parts use tools")
  override suspend fun grant(tool: String, allow: Boolean) = Unit
}

/** One message from a part: `{id, op, args}`. */
data class BridgeCall(val id: Long, val op: String, val args: JsonElement)

object BridgeProtocol {
  private val json = Json { ignoreUnknownKeys = true }

  /** A message the part sent, or null when it is not one (a part may only send what bridge.js sends). */
  fun read(raw: String, maxChars: Int = 200_000): BridgeCall? {
    if (raw.length > maxChars) return null
    val o = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return null
    val id = (o["id"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull() ?: return null
    val op = (o["op"] as? JsonPrimitive)?.contentOrNull ?: return null
    return BridgeCall(id, op, o["args"] ?: JsonNull)
  }

  /**
   * The messages that answer a tool call [id] that was allowed. A call on the app's own data resolves with the app's
   * context, as it always has. A read of another app ([args] names an app that is not [ownApp]) resolves with that
   * app's figures, as the builder's guide promises (services/skills/app-maker/references/bridge.md). Any other tool
   * (medra.fetch, medra.send, medra.routines) resolves with its answer as text, which the bridge reads. The bridge
   * resolves with the context whenever there is one, so for those the app's context goes as a change of its own instead.
   */
  fun answered(id: Long, tool: String, args: JsonObject, ownApp: String?, result: String, context: JsonObject?): List<String> {
    val other = (args["app"] as? JsonPrimitive)?.contentOrNull?.takeIf { tool == "app_data" && it.isNotBlank() && it != ownApp }
    if (tool == "app_data" && other == null) return listOf(ok(id, value = JsonPrimitive(result), context = context))
    val value = if (other != null) runCatching { json.parseToJsonElement(result) }.getOrNull() ?: JsonPrimitive(result) else JsonPrimitive(result)
    return listOfNotNull(ok(id, value = value), context?.let(::pushContext))
  }

  fun ok(id: Long, value: JsonElement? = null, context: JsonObject? = null): String =
    JsonObject(buildMap {
      put("id", JsonPrimitive(id))
      put("ok", JsonPrimitive(true))
      value?.let { put("value", it) }
      context?.let { put("context", it) }
    }).toString()

  /** A call that cannot go on: [error] says why, and [code] (a capability's, phone/Capabilities.kt) is the rejection's `error.code`. */
  fun refused(id: Long, error: String, code: String? = null): String =
    JsonObject(buildMap {
      put("id", JsonPrimitive(id))
      put("ok", JsonPrimitive(false))
      put("error", JsonPrimitive(error))
      code?.let { put("code", JsonPrimitive(it)) }
    }).toString()

  fun pushContext(context: JsonObject): String = JsonObject(mapOf("event" to JsonPrimitive("context"), "context" to context)).toString()

  /** The whole context a part reads: what the host knows, the screen's variables and how the phone is set. */
  fun context(host: JsonObject, vars: Map<String, Any?>, dark: Boolean, reduced: Boolean, sound: Boolean, locale: String): JsonObject =
    JsonObject(host + mapOf(
      "vars" to JsonObject(vars.mapValues { toJson(it.value) }),
      "theme" to JsonPrimitive(if (dark) "dark" else "light"),
      "reducedMotion" to JsonPrimitive(reduced),
      "sound" to JsonPrimitive(sound),
      "locale" to JsonPrimitive(locale),
      "lang" to JsonPrimitive(locale.substringBefore('-')),
    ))

  /** A value of the screen's state as JSON. */
  fun toJson(v: Any?): JsonElement = when (v) {
    null -> JsonNull
    is String -> JsonPrimitive(v)
    is Boolean -> JsonPrimitive(v)
    is Double -> if (v == Math.floor(v) && Math.abs(v) < 1e15) JsonPrimitive(v.toLong()) else JsonPrimitive(v)
    is Number -> JsonPrimitive(v)
    is List<*> -> JsonArray(v.map(::toJson))
    is Map<*, *> -> JsonObject(v.entries.associate { it.key.toString() to toJson(it.value) })
    else -> JsonPrimitive(v.toString())
  }

  /** A JSON value as the screen's state holds it: numbers are doubles, as the OpenUI runtime keeps them. */
  fun fromJson(e: JsonElement?): Any? = when (e) {
    null, JsonNull -> null
    is JsonPrimitive -> if (e.isString) e.content else e.booleanOrNull ?: e.intOrNull?.toDouble() ?: e.doubleOrNull ?: e.content
    is JsonArray -> e.map(::fromJson)
    is JsonObject -> e.mapValues { fromJson(it.value) }
  }
}
