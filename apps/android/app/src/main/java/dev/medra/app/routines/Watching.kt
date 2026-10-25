package dev.medra.app.routines

import dev.medra.app.learning.PhonePermission
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** A place a routine starts on, as the server gives it: its id, its name, its centre and the radius that counts as being there. */
@Serializable
data class WatchedPlace(val id: String, val name: String = "", val lat: Double, val lon: Double, @SerialName("radius_m") val radiusM: Double = 150.0)

/**
 * What the phone watches for the routines (`GET /routines/watch`, services/src/medra/wake/watch.py): the places, the Wi-Fi
 * networks and Bluetooth devices by name, the phone's states (`charging`, `unlock`), the apps whose notifications go at
 * once, and whether a notification's title and text may go with it ([text]). Nothing else is registered.
 */
@Serializable
data class WatchList(
  val places: List<WatchedPlace> = emptyList(),
  val wifi: List<String> = emptyList(),
  val bluetooth: List<String> = emptyList(),
  val states: List<String> = emptyList(),
  val apps: List<String> = emptyList(),
  val text: Boolean = false,
  val version: String = "",
)

/** One change the phone heard. Each is sent only when the watch list asks for it ([firedOf]). */
sealed interface Heard {
  data class Place(val id: String, val arrived: Boolean) : Heard
  data class Charging(val on: Boolean) : Heard
  /** The first unlock of the day ([firstUnlockToday]). */
  data object Unlock : Heard
  data class Wifi(val name: String, val joined: Boolean) : Heard
  data class Bluetooth(val name: String, val connected: Boolean) : Heard
  data class Notice(val app: String, val label: String, val title: String? = null, val text: String? = null) : Heard
}

private fun fold(value: String?) = value?.trim()?.lowercase().orEmpty()

private fun List<String>.hasFolded(value: String?) = fold(value).isNotEmpty() && any { fold(it) == fold(value) }

/**
 * The one rule for every kind the phone notices: whether [heard] is something [watch] asks for, and if so the body of
 * `POST /routines/fired` ([id] is the phone's own, the same when it is sent again; [at] when it was heard). Null when it was
 * not asked for, so nothing goes. A notification's title and text go only when the list says text may, clipped.
 */
fun firedOf(heard: Heard, watch: WatchList, id: String, at: String, titleMax: Int = 200, textMax: Int = 4000): JsonObject? {
  val body = mutableMapOf<String, JsonPrimitive>("id" to JsonPrimitive(id), "at" to JsonPrimitive(at))
  when (heard) {
    is Heard.Place -> {
      if (watch.places.none { it.id == heard.id }) return null
      body += mapOf("kind" to JsonPrimitive("place"), "place" to JsonPrimitive(heard.id), "edge" to JsonPrimitive(if (heard.arrived) "arrive" else "leave"))
    }
    is Heard.Charging -> {
      if ("charging" !in watch.states) return null
      body += mapOf("kind" to JsonPrimitive("phone"), "state" to JsonPrimitive("charging"), "edge" to JsonPrimitive(if (heard.on) "start" else "end"))
    }
    Heard.Unlock -> {
      if ("unlock" !in watch.states) return null
      body += mapOf("kind" to JsonPrimitive("phone"), "state" to JsonPrimitive("unlock"), "edge" to JsonPrimitive("start"))
    }
    is Heard.Wifi -> {
      if (!watch.wifi.hasFolded(heard.name)) return null
      body += mapOf("kind" to JsonPrimitive("phone"), "wifi" to JsonPrimitive(heard.name.trim()), "edge" to JsonPrimitive(if (heard.joined) "start" else "end"))
    }
    is Heard.Bluetooth -> {
      if (!watch.bluetooth.hasFolded(heard.name)) return null
      body += mapOf("kind" to JsonPrimitive("phone"), "bluetooth" to JsonPrimitive(heard.name.trim()), "edge" to JsonPrimitive(if (heard.connected) "start" else "end"))
    }
    is Heard.Notice -> {
      if (!watch.apps.hasFolded(heard.app) && !watch.apps.hasFolded(heard.label)) return null
      body += mapOf("kind" to JsonPrimitive("notification"), "app" to JsonPrimitive(heard.app), "label" to JsonPrimitive(heard.label.take(titleMax)))
      if (watch.text) {
        heard.title?.takeIf { it.isNotBlank() }?.let { body["title"] = JsonPrimitive(it.take(titleMax)) }
        heard.text?.takeIf { it.isNotBlank() }?.let { body["text"] = JsonPrimitive(it.take(textMax)) }
      }
    }
  }
  return JsonObject(body)
}

/**
 * What the phone registers for [watch], given what Android [granted]: the geofences (location all the time), the charging
 * and unlock receivers (nothing to grant), the Wi-Fi callback (a network's name is location data, so location all the
 * time), the Bluetooth receiver (nearby devices) and whether the notification listener sends at once (notification
 * access). What is not asked, or not granted, is not registered.
 */
data class Registrations(
  val geofences: List<WatchedPlace> = emptyList(),
  val charging: Boolean = false,
  val unlock: Boolean = false,
  val wifi: Boolean = false,
  val bluetooth: Boolean = false,
  val notifications: Boolean = false,
) {
  /** Whether any broadcast receiver is needed. */
  val receiver: Boolean get() = charging || unlock || bluetooth
}

fun registrationsOf(watch: WatchList, granted: Set<PhonePermission>): Registrations {
  val location = PhonePermission.BackgroundLocation in granted
  return Registrations(
    geofences = if (location) watch.places else emptyList(),
    charging = "charging" in watch.states,
    unlock = "unlock" in watch.states,
    wifi = location && watch.wifi.isNotEmpty(),
    bluetooth = PhonePermission.NearbyDevices in granted && watch.bluetooth.isNotEmpty(),
    notifications = PhonePermission.NotificationAccess in granted && watch.apps.isNotEmpty(),
  )
}

/** A Wi-Fi network's name as Android gives it (quoted, or `<unknown ssid>` without location), or null when it has none. */
fun ssidOf(raw: String?): String? {
  val name = raw?.trim()?.removeSurrounding("\"")?.trim() ?: return null
  return name.takeUnless { it.isEmpty() || it == "<unknown ssid>" }
}

/** The changes between the network the phone was on ([before]) and the one it is on now ([after]): leaving one, joining another. */
fun wifiChanges(before: String?, after: String?): List<Heard.Wifi> {
  if (fold(before) == fold(after)) return emptyList()
  return listOfNotNull(before?.let { Heard.Wifi(it, joined = false) }, after?.let { Heard.Wifi(it, joined = true) })
}

/** Whether an unlock on [today] (a local date, `2026-10-26`) is the first of the day, given the day of the last one heard. */
fun firstUnlockToday(lastDay: String?, today: String): Boolean = lastDay != today

/** The changes waiting to be sent, with [added] at the end and only the newest [max] kept. */
fun queued(waiting: List<JsonObject>, added: JsonObject, max: Int): List<JsonObject> = (waiting + added).takeLast(max.coerceAtLeast(1))
