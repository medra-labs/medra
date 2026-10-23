package dev.medra.app.ui.render.sandbox

import android.content.Context
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * What the person has typed in an app's free-form part and not saved yet, kept with the app on the phone (docs/SANDBOX.md,
 * "Back and drafts"): leaving the app, or going back from its form, never loses it, and the part puts it back in the same
 * field when it opens again. The part lets it go when it saves (medra.add). Only text values are kept, up to [maxChars].
 */
class SandboxDrafts(private val read: (String) -> String?, private val write: (String, String?) -> Unit, private val maxChars: Int = 20_000) {
  constructor(context: Context, maxChars: Int = 20_000) : this(
    { key -> context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(key, null) },
    { key, value -> context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().apply { if (value == null) remove(key) else putString(key, value) }.apply() },
    maxChars,
  )

  /** The draft of [app], field to text. */
  fun load(app: String): JsonObject = read(app)?.let { runCatching { Json.parseToJsonElement(it) as? JsonObject }.getOrNull() } ?: JsonObject(emptyMap())

  /** Keeps [fields] as the draft of [app]: only text values, none empty, and nothing when it is too long or empty. */
  fun save(app: String, fields: JsonObject?) {
    val texts = fields.orEmpty().filterValues { (it as? JsonPrimitive)?.isString == true && it.content.isNotEmpty() }
    val text = JsonObject(texts).toString()
    write(app, if (texts.isEmpty() || text.length > maxChars) null else text)
  }

  companion object {
    private const val PREFS = "medra_sandbox_drafts"
  }
}
