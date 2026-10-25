package dev.medra.app.routines

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject

/**
 * A routine's step on the phone, as the server sends it (`GET /routines/phone-steps`, services/src/medra/wake/phone_steps.py
 * PHONE_STEPS): Do not disturb, the ringer, a stream's volume, a notice with up to two buttons, ringing as an alarm until
 * stopped, saying a text aloud, and [Restore], a setting put back when a routine that lasts ends. The phone does each,
 * reads it back and answers with [done] or [failed]; the server takes `done` only when the reading is what was asked.
 */
sealed interface PhoneStep {
  val id: String

  data class Dnd(override val id: String, val on: Boolean) : PhoneStep
  data class Ringer(override val id: String, val mode: String) : PhoneStep
  data class Volume(override val id: String, val stream: String, val level: Int) : PhoneStep
  data class Notice(override val id: String, val title: String?, val text: String, val buttons: List<NoticeButton>) : PhoneStep
  data class Ring(override val id: String, val label: String?) : PhoneStep
  data class Speak(override val id: String, val text: String, val language: String?) : PhoneStep
  /** Put [setting] back to [to], only while it still reads [unless]: anything else, the person changed it by hand. */
  data class Restore(override val id: String, val setting: String, val to: JsonPrimitive, val unless: JsonPrimitive) : PhoneStep
}

/** A notice's button: «Hecho» answers the run ([opens] null), any other opens one of the person's apps by its package. */
data class NoticeButton(val label: String, val opens: String?)

val STREAMS = listOf("alarm", "music", "ring", "notification")
val RINGER_MODES = listOf("normal", "vibrate", "silent")

/** Do not disturb's filters by the server's name, as Android numbers them (NotificationManager.INTERRUPTION_FILTER_*). */
val DND_FILTERS: Map<String, Int> = mapOf("all" to 1, "priority" to 2, "none" to 3, "alarms" to 4)

/** The ringer's modes by the server's name, as Android numbers them (AudioManager.RINGER_MODE_*). */
val RINGER: Map<String, Int> = mapOf("silent" to 0, "vibrate" to 1, "normal" to 2)

private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

/** One step as the server sent it, or null when it is not one the phone knows. */
fun phoneStepOf(row: JsonElement): PhoneStep? {
  val obj = row as? JsonObject ?: return null
  val id = obj.text("id") ?: return null
  val args = (obj["args"] as? JsonObject) ?: JsonObject(emptyMap())
  return when (obj.text("action")) {
    "dnd" -> (args["on"] as? JsonPrimitive)?.booleanOrNull?.let { PhoneStep.Dnd(id, it) }
    "ringer" -> args.text("mode")?.takeIf { it in RINGER_MODES }?.let { PhoneStep.Ringer(id, it) }
    "volume" -> {
      val stream = args.text("stream")?.takeIf { it in STREAMS } ?: return null
      val level = (args["level"] as? JsonPrimitive)?.intOrNull?.takeIf { it in 0..100 } ?: return null
      PhoneStep.Volume(id, stream, level)
    }
    "notice" -> {
      val text = args.text("text") ?: return null
      val buttons = (args["buttons"] as? JsonArray).orEmpty().mapNotNull { b ->
        val button = runCatching { b.jsonObject }.getOrNull() ?: return@mapNotNull null
        val label = button.text("label") ?: return@mapNotNull null
        when (button.text("does")) {
          "done" -> NoticeButton(label, null)
          "open" -> button.text("app")?.let { NoticeButton(label, it) }
          else -> null
        }
      }
      PhoneStep.Notice(id, args.text("title"), text, buttons)
    }
    "ring" -> PhoneStep.Ring(id, args.text("label"))
    "speak" -> args.text("text")?.let { PhoneStep.Speak(id, it, args.text("language")) }
    "restore" -> {
      val setting = args.text("setting")?.takeIf { settingKnown(it) } ?: return null
      val to = args["to"] as? JsonPrimitive ?: return null
      val unless = args["unless"] as? JsonPrimitive ?: return null
      PhoneStep.Restore(id, setting, to, unless)
    }
    else -> null
  }
}

/** Whether [setting] is one the phone steps change: Do not disturb, the ringer, or one stream's volume. */
fun settingKnown(setting: String): Boolean = setting == "dnd" || setting == "ringer" || setting.removePrefix("volume.").let { it != setting && it in STREAMS }

/** A level in percent as the stream's own step, out of [max], halves rounded up: the server does the same (index_of). */
fun indexOf(level: Int, max: Int): Int = (level.coerceIn(0, 100) * max * 2 + 100) / 200

/** The name of Do not disturb's filter [filter] as the server reads it; an unknown filter reads as on. */
fun filterName(filter: Int): String = DND_FILTERS.entries.firstOrNull { it.value == filter }?.key ?: "priority"

/** The filter that turns Do not disturb on (priority only) or off. */
fun filterFor(on: Boolean): Int = if (on) DND_FILTERS.getValue("priority") else DND_FILTERS.getValue("all")

fun ringerName(mode: Int): String = RINGER.entries.firstOrNull { it.value == mode }?.key ?: "normal"

/** Whether a setting that goes back as it was still reads what Medra set ([unless]): only then is it put back. */
fun stillAsSet(current: JsonPrimitive, unless: JsonPrimitive): Boolean =
  if (current.isString || unless.isString) current.contentOrNull == unless.contentOrNull else current.intOrNull != null && current.intOrNull == unless.intOrNull

/** The answer for a step done and read back. */
fun done(read: Map<String, JsonElement>): JsonObject = JsonObject(mapOf("done" to JsonPrimitive(true), "read" to JsonObject(read)))

/** The answer for a step the phone could not do, with why, in the server's log's words. */
fun failed(why: String, read: Map<String, JsonElement>? = null): JsonObject =
  JsonObject(buildMap { put("done", JsonPrimitive(false)); put("why", JsonPrimitive(why)); read?.let { put("read", JsonObject(it)) } })

/**
 * What a phone step needs from Android that the phone tells the server it has (`POST /routines/grants`, admit reads it),
 * by the server's name for each: Do not disturb access, exact alarms, full screen, notifications, and being exempt from
 * battery optimisation.
 */
fun stepGrants(dnd: Boolean, exactAlarms: Boolean, fullScreen: Boolean, notifications: Boolean, batteryExempt: Boolean): List<String> = buildList {
  if (dnd) add("dnd_access")
  if (exactAlarms) add("exact_alarms")
  if (fullScreen) add("full_screen")
  if (notifications) add("post_notifications")
  if (batteryExempt) add("battery_exempt")
}

/** The answers that could not go yet, without the one for [id] once it went; at most [max], the oldest dropped first. */
fun keptAnswers(before: Map<String, JsonObject>, id: String, answer: JsonObject?, max: Int): Map<String, JsonObject> {
  val next = LinkedHashMap(before)
  if (answer == null) next.remove(id) else next[id] = answer
  while (next.size > max) next.remove(next.keys.first())
  return next
}
