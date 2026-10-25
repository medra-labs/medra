package dev.medra.app.learning

import dev.medra.app.features.FeatureStates
import dev.medra.app.features.PhonePiece
import dev.medra.app.features.pieceOn

/**
 * What the phone must be granted to collect a kind of signal, by the server's names (services/README.md, "Learning from
 * the person": `GET /signals` gives each kind's `permission`, and `GET /offers` each offer's `permissions`).
 */
enum class PhonePermission(val id: String) {
  UsageAccess("usage_access"),
  NotificationAccess("notification_access"),
  ReadCalendar("read_calendar"),
  BackgroundLocation("background_location"),
  /** A Bluetooth device's name, for a routine that starts when the phone connects to it (routines/RoutineWatch.kt). */
  NearbyDevices("nearby_devices"),
  /** Nothing from Android: what is collected inside Medra's own screens, behind its switch only. */
  None("none");

  companion object {
    fun of(id: String): PhonePermission? = entries.firstOrNull { it.id == id }
  }
}

/** Every kind of signal the phone collects, by the server's name, with the permission it needs. */
enum class SignalKind(val id: String, val permission: PhonePermission) {
  Screen("screen", PhonePermission.UsageAccess),
  AppUse("app_use", PhonePermission.UsageAccess),
  Notifications("notifications", PhonePermission.NotificationAccess),
  Calendar("calendar", PhonePermission.ReadCalendar),
  Location("location", PhonePermission.BackgroundLocation),
  Points("points", PhonePermission.BackgroundLocation),
  /** How the person reads in Medra (learning/Reading.kt): answers read or left, screens opened or skipped, rephrasings asked. */
  Reading("reading", PhonePermission.None);

  companion object {
    fun of(id: String): SignalKind? = entries.firstOrNull { it.id == id }
  }
}

/** What the server said of the signals the last time it was asked (`GET /signals`): whether it takes any, and which kinds are on. */
data class ServerSignals(val enabled: Boolean = false, val on: Set<String> = emptySet())

/**
 * The one rule for every kind (docs/DECISIONS.md, "Learning through permissions, on the phone"): a collector runs only while
 * the server takes signals, the person turned that kind on there, and Android granted its permission. When any of the three
 * goes, it stops and nothing it gathered waits to be sent. A kind whose feature the server lists as off ([features],
 * `GET /features`) does not run either, whatever `GET /signals` said last.
 */
fun mayCollect(kind: SignalKind, server: ServerSignals, granted: Set<PhonePermission>, features: FeatureStates = FeatureStates.Unknown): Boolean =
  server.enabled && kind.id in server.on && kind.permission in granted && pieceOn(PhonePiece.of(kind), features)

/** The kinds that may run now, by [mayCollect]. */
fun collecting(server: ServerSignals, granted: Set<PhonePermission>, features: FeatureStates = FeatureStates.Unknown): Set<SignalKind> =
  SignalKind.entries.filter { mayCollect(it, server, granted, features) }.toSet()

/** The permissions [ids] (the server's names) that are not granted yet, in order; a name the phone does not know is left out. */
fun missing(ids: List<String>, granted: Set<PhonePermission>): List<PhonePermission> =
  ids.mapNotNull { PhonePermission.of(it) }.distinct().filterNot { it in granted }
