package dev.medra.app.routines

import dev.medra.app.learning.PhonePermission
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the phone sends and registers for the routines (Watching.kt), over the whole table of kinds it notices. */
class WatchingTest {
  private val gym = WatchedPlace("p1", "Gimnasio", 43.37, -8.40, 150.0)
  private val watch = WatchList(places = listOf(gym), wifi = listOf("Casa"), bluetooth = listOf("Coche"), states = listOf("charging", "unlock"), apps = listOf("Renfe"))
  private val at = "2026-10-26T18:00:00+01:00"

  private fun body(vararg pairs: Pair<String, String>) = JsonObject((listOf("id" to "c1", "at" to at) + pairs).associate { it.first to JsonPrimitive(it.second) })

  // Every kind the phone hears, with what goes to the server when it is watched (the server's shape, wake/watch.py Fired).
  private val table: List<Pair<Heard, JsonObject?>> = listOf(
    Heard.Place("p1", arrived = true) to body("kind" to "place", "place" to "p1", "edge" to "arrive"),
    Heard.Place("p1", arrived = false) to body("kind" to "place", "place" to "p1", "edge" to "leave"),
    Heard.Place("p9", arrived = true) to null,
    Heard.Charging(true) to body("kind" to "phone", "state" to "charging", "edge" to "start"),
    Heard.Charging(false) to body("kind" to "phone", "state" to "charging", "edge" to "end"),
    Heard.Unlock to body("kind" to "phone", "state" to "unlock", "edge" to "start"),
    Heard.Wifi("casa", joined = true) to body("kind" to "phone", "wifi" to "casa", "edge" to "start"),
    Heard.Wifi("Casa", joined = false) to body("kind" to "phone", "wifi" to "Casa", "edge" to "end"),
    Heard.Wifi("Bar", joined = true) to null,
    Heard.Bluetooth("Coche", connected = true) to body("kind" to "phone", "bluetooth" to "Coche", "edge" to "start"),
    Heard.Bluetooth("Coche", connected = false) to body("kind" to "phone", "bluetooth" to "Coche", "edge" to "end"),
    Heard.Bluetooth("Auriculares", connected = true) to null,
    Heard.Notice("com.renfe.app", "Renfe", "Tren 123", "Lleva retraso") to body("kind" to "notification", "app" to "com.renfe.app", "label" to "Renfe"),
    Heard.Notice("org.telegram", "Telegram", "Hola", "Qué tal") to null,
  )

  @Test
  fun `every kind goes only when it is watched, in the server's shape`() {
    // Exhaustive: a new kind of Heard does not compile here until the table has it.
    fun kindOf(heard: Heard): String = when (heard) {
      is Heard.Place -> "place"
      is Heard.Charging -> "charging"
      Heard.Unlock -> "unlock"
      is Heard.Wifi -> "wifi"
      is Heard.Bluetooth -> "bluetooth"
      is Heard.Notice -> "notification"
    }
    assertEquals("the table covers every kind", setOf("place", "charging", "unlock", "wifi", "bluetooth", "notification"), table.map { kindOf(it.first) }.toSet())
    for ((heard, want) in table) assertEquals(heard.toString(), want, firedOf(heard, watch, "c1", at))
  }

  @Test
  fun `nothing goes for what the list does not ask`() {
    val empty = WatchList()
    for ((heard, _) in table) assertNull(heard.toString(), firedOf(heard, empty, "c1", at))
    assertNull(firedOf(Heard.Unlock, watch.copy(states = listOf("charging")), "c1", at))
  }

  @Test
  fun `a notification's title and text go only when the server lets text go, clipped`() {
    val notice = Heard.Notice("com.renfe.app", "Renfe", "Tren 123", "Lleva retraso")
    val off = firedOf(notice, watch, "c1", at)!!
    assertFalse("title" in off || "text" in off)
    val on = firedOf(notice, watch.copy(text = true), "c1", at, titleMax = 4, textMax = 5)!!
    assertEquals(JsonPrimitive("Tren"), on["title"])
    assertEquals(JsonPrimitive("Lleva"), on["text"])
    // An app named by its package fits as well as by its name.
    assertTrue(firedOf(notice, watch.copy(apps = listOf("com.renfe.app")), "c1", at) != null)
  }

  @Test
  fun `the phone registers only what is asked and granted`() {
    val all = PhonePermission.entries.toSet()
    assertEquals(Registrations(listOf(gym), charging = true, unlock = true, wifi = true, bluetooth = true, notifications = true), registrationsOf(watch, all))
    assertEquals(Registrations(), registrationsOf(WatchList(), all))
    // Without location all the time: no geofences and no Wi-Fi name; without nearby devices: no Bluetooth; without access: no notifications.
    val none = registrationsOf(watch, emptySet())
    assertEquals(Registrations(charging = true, unlock = true), none)
    assertTrue(none.receiver)
    val noLocation = registrationsOf(watch, all - PhonePermission.BackgroundLocation)
    assertTrue(noLocation.geofences.isEmpty() && !noLocation.wifi && noLocation.bluetooth)
    assertFalse(registrationsOf(watch.copy(states = emptyList()), setOf(PhonePermission.BackgroundLocation)).receiver)
  }

  @Test
  fun `wifi names and changes`() {
    assertEquals("Casa", ssidOf("\"Casa\""))
    assertNull(ssidOf("<unknown ssid>"))
    assertNull(ssidOf(null))
    assertEquals(listOf(Heard.Wifi("Casa", true)), wifiChanges(null, "Casa"))
    assertEquals(listOf(Heard.Wifi("Casa", false), Heard.Wifi("Bar", true)), wifiChanges("Casa", "Bar"))
    assertEquals(listOf(Heard.Wifi("Casa", false)), wifiChanges("Casa", null))
    assertEquals(emptyList<Heard.Wifi>(), wifiChanges("Casa", "casa"))
  }

  @Test
  fun `the first unlock of the day, and the queue keeps the newest`() {
    assertTrue(firstUnlockToday(null, "2026-10-26"))
    assertTrue(firstUnlockToday("2026-10-25", "2026-10-26"))
    assertFalse(firstUnlockToday("2026-10-26", "2026-10-26"))
    val a = body("kind" to "a")
    val b = body("kind" to "b")
    val c = body("kind" to "c")
    assertEquals(listOf(b, c), queued(listOf(a, b), c, 2))
  }

  @Test
  fun `the list reads the server's answer`() {
    val text = """{"places":[{"id":"p1","name":"Gimnasio","lat":43.37,"lon":-8.4,"radius_m":150.0}],"wifi":["Casa"],"bluetooth":[],"states":["charging"],"apps":[],"text":false,"unknown_places":[],"left_out":{},"version":"abc"}"""
    val list = Json { ignoreUnknownKeys = true }.decodeFromString(WatchList.serializer(), text)
    assertEquals(listOf(gym), list.places)
    assertEquals("abc", list.version)
  }
}
