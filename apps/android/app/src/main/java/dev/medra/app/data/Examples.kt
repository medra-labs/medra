package dev.medra.app.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * A request an empty conversation offers to send (services/src/medra/examples.py): its words in the person's language, its
 * icon, and what it is about (`app`, `connection`, `agent` or `general`).
 */
data class Example(val text: String, val icon: String, val kind: String = "general")

/** The examples in a reply of GET /examples. One without words is left out. */
fun examplesOf(body: String): List<Example> =
  ((Json.parseToJsonElement(body).jsonObject["examples"] as? JsonArray) ?: JsonArray(emptyList())).mapNotNull { item ->
    val o = item as? JsonObject ?: return@mapNotNull null
    val text = o["text"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
    Example(text, o["icon"]?.jsonPrimitive?.contentOrNull ?: "sparkles", o["kind"]?.jsonPrimitive?.contentOrNull ?: "general")
  }
