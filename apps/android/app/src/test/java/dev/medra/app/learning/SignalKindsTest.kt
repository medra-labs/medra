package dev.medra.app.learning

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SignalKindsTest {
  // Every kind, with its server name and the permission the server names for it (services/src/medra/learning/kinds.py).
  private val table = mapOf(
    SignalKind.Screen to ("screen" to "usage_access"),
    SignalKind.AppUse to ("app_use" to "usage_access"),
    SignalKind.Notifications to ("notifications" to "notification_access"),
    SignalKind.Calendar to ("calendar" to "read_calendar"),
    SignalKind.Location to ("location" to "background_location"),
    SignalKind.Points to ("points" to "background_location"),
    SignalKind.Reading to ("reading" to "none"),
  )

  @Test
  fun `the table names every kind with the server's names`() {
    assertEquals(SignalKind.entries.toSet(), table.keys)
    table.forEach { (kind, names) ->
      assertEquals(names.first, kind.id)
      assertEquals(names.second, kind.permission.id)
      assertEquals(kind, SignalKind.of(names.first))
    }
  }

  @Test
  fun `a collector runs only while the server takes signals, its kind is on there and Android granted its permission`() {
    for (kind in SignalKind.entries) {
      for (enabled in listOf(true, false)) for (on in listOf(true, false)) for (granted in listOf(true, false)) {
        val server = ServerSignals(enabled, if (on) setOf(kind.id) else emptySet())
        val perms = if (granted) setOf(kind.permission) else PhonePermission.entries.toSet() - kind.permission
        assertEquals("$kind enabled=$enabled on=$on granted=$granted", enabled && on && granted, mayCollect(kind, server, perms))
      }
    }
  }

  @Test
  fun `one kind on does not let another run, even with every permission`() {
    val all = PhonePermission.entries.toSet()
    for (kind in SignalKind.entries) {
      assertEquals(setOf(kind), collecting(ServerSignals(true, setOf(kind.id)), all))
    }
    // Screen and app use share usage access: granting it runs only the ones that are on.
    assertEquals(setOf(SignalKind.AppUse), collecting(ServerSignals(true, setOf("app_use", "calendar")), setOf(PhonePermission.UsageAccess)))
  }

  @Test
  fun `what is missing is said in order, once, by the phone's names`() {
    val missing = missing(listOf("usage_access", "read_calendar", "usage_access", "made_up"), setOf(PhonePermission.ReadCalendar))
    assertEquals(listOf(PhonePermission.UsageAccess), missing)
    assertTrue(missing(listOf("read_calendar"), setOf(PhonePermission.ReadCalendar)).isEmpty())
  }
}
