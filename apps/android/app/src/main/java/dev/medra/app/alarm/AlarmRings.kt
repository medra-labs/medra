package dev.medra.app.alarm

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.medra.app.data.Connection
import dev.medra.app.settings.AlarmsSettings
import java.time.ZonedDateTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.builtins.ListSerializer

/**
 * The Despertador's alarms ringing on the phone (`GET /alarms/rings`). Each planned ring is an alarm clock of its own
 * (exact, through Doze, shown by the system as the next alarm), set through [AlarmFallback]'s one way of setting alarms.
 * An alarm with only a time rings as any phone alarm, without asking anyone; one that waits for the house asks the server
 * when it fires and stays silent only when the house confirmed ([fireOf]). The rings and the time-only alarms are kept, so
 * they are set again after a restart, and a fixed-time alarm still rings when the server cannot be reached ([localRings]).
 */
object AlarmRings {
  private const val PREFS = "medra_alarm_rings"
  private const val KEY_RINGS = "rings"
  private const val KEY_ALARMS = "alarms"
  private const val KEY_GRACE = "grace"
  private const val KEY_FIRED = "fired"
  const val ACTION_FIRE = "dev.medra.app.alarm.ALARM_FIRE"
  const val EXTRA_NIGHT = "night"
  /** A ring's night as the ring service knows it, apart from the fallback's and a routine's. */
  const val PREFIX = "alarm:"
  private const val CODE_BASE = 7200
  private const val CODES = 400

  val settings = AlarmsSettings()
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val ringsSerializer = ListSerializer(PlannedRing.serializer())
  private val alarmsSerializer = ListSerializer(Alarm.serializer())

  private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

  fun kept(context: Context): List<PlannedRing> =
    prefs(context).getString(KEY_RINGS, null)?.let { runCatching { alarmsJson.decodeFromString(ringsSerializer, it) }.getOrNull() }.orEmpty()

  private fun keptAlarms(context: Context): List<Alarm> =
    prefs(context).getString(KEY_ALARMS, null)?.let { runCatching { alarmsJson.decodeFromString(alarmsSerializer, it) }.getOrNull() }.orEmpty()

  private fun grace(context: Context): Long = prefs(context).getLong(KEY_GRACE, 0)

  /** The alarms as the screen last read them: what the phone works fixed-time alarms out from without the server. */
  fun keepAlarms(context: Context, alarms: List<Alarm>) {
    prefs(context).edit().putString(KEY_ALARMS, alarmsJson.encodeToString(alarmsSerializer, alarms)).apply()
  }

  fun refreshSoon(context: Context) {
    val app = context.applicationContext
    scope.launch { refresh(app) }
  }

  /** Reads the rings from the server and sets them; without an answer, the fixed-time alarms kept are set from the phone. */
  suspend fun refresh(context: Context) {
    val list = ask(8)
    if (list != null) apply(context, list) else apply(context, RingList(localRings(keptAlarms(context), ZonedDateTime.now(), settings.localDaysAhead), grace(context)))
  }

  /** Asks the server for the rings within [timeoutSeconds]; null with no live answer. */
  suspend fun ask(timeoutSeconds: Int): RingList? {
    val millis = timeoutSeconds.coerceIn(1, 8) * 1000
    val connection = runCatching { Connection.shared() }.getOrNull() ?: return null
    return withTimeoutOrNull(millis.toLong()) {
      val reply = connection.request("GET", "${AlarmsClient.PATH}/rings", null, millis, millis)
      if (reply == null || reply.keptAt != null || reply.code != 200) null else AlarmsClient.parseRings(reply.body)
    }
  }

  /** Sets every ring of [list] still ahead and cancels the ones set before that are no longer in it. */
  fun apply(context: Context, list: RingList, nowMillis: Long = System.currentTimeMillis()) {
    val before = kept(context)
    val now = ringsToSet(list, nowMillis)
    before.filter { b -> now.none { it.first.nightId == b.nightId } }.forEach { cancel(context, it.nightId) }
    prefs(context).edit().putString(KEY_RINGS, alarmsJson.encodeToString(ringsSerializer, now.map { it.first })).putLong(KEY_GRACE, list.graceSeconds).apply()
    now.forEach { (ring, at) -> AlarmFallback.setAt(context, at, code(ring.nightId), ACTION_FIRE, ring.nightId, receiver = AlarmRingsReceiver::class.java) }
  }

  /** Sets again every ring still ahead, from what is kept (after a restart, a clock change, an update). */
  fun rearmAll(context: Context, nowMillis: Long = System.currentTimeMillis()) {
    ringsToSet(RingList(kept(context), grace(context)), nowMillis).forEach { (ring, at) ->
      AlarmFallback.setAt(context, at, code(ring.nightId), ACTION_FIRE, ring.nightId, receiver = AlarmRingsReceiver::class.java)
    }
  }

  /** The ring that fired last, kept for what happens when it is dismissed. */
  fun lastFired(context: Context): PlannedRing? =
    prefs(context).getString(KEY_FIRED, null)?.let { runCatching { alarmsJson.decodeFromString(PlannedRing.serializer(), it) }.getOrNull() }

  private fun cancel(context: Context, night: String) = AlarmFallback.cancelAt(context, code(night), ACTION_FIRE, AlarmRingsReceiver::class.java)

  /** One request code per night, so each ring is its own alarm. */
  fun code(night: String): Int = CODE_BASE + Math.floorMod(night.hashCode(), CODES)

  /** A planned ring fired: it rings, unless it waits for the house and the server says the house confirmed. */
  suspend fun fired(context: Context, night: String) {
    val ring = kept(context).firstOrNull { it.nightId == night } ?: localRings(keptAlarms(context), ZonedDateTime.now().minusMinutes(2), settings.localDaysAhead).firstOrNull { it.nightId == night }
    // Kept until the next ring fires: Parar asks for its "Buenos días" after the rings were read again.
    ring?.let { prefs(context).edit().putString(KEY_FIRED, alarmsJson.encodeToString(PlannedRing.serializer(), it)).apply() }
    val kind = ringKindOf(ring?.ring ?: "always")
    val answer = if (kind == RingKind.UnlessConfirmed) ask(settings.pollTimeoutSeconds)?.let { l -> RingAnswer.Got(l.rings.firstOrNull { it.nightId == night }?.state) } ?: RingAnswer.NoAnswer else RingAnswer.NoAnswer
    if (fireOf(kind, answer) == Fire.Ring) {
      AlarmRing.start(context, PREFIX + night, ring?.name, musicOf(ring?.music), ring?.vibrate ?: true)
    }
    // The next ring of the same alarm comes from the server, or from the phone when it cannot be reached.
    refresh(context)
  }
}

/** A planned ring of the Despertador's alarms. Only Medra's own alarms reach it. */
class AlarmRingsReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    if (intent.action != AlarmRings.ACTION_FIRE) return
    val night = intent.getStringExtra(AlarmRings.EXTRA_NIGHT) ?: return
    val held = goAsync()
    CoroutineScope(Dispatchers.IO).launch {
      try {
        AlarmRings.fired(context.applicationContext, night)
      } finally {
        held.finish()
      }
    }
  }
}

internal fun ringPending(context: Context, code: Int, action: String, night: String?, receiver: Class<out BroadcastReceiver>): PendingIntent =
  PendingIntent.getBroadcast(
    context,
    code,
    Intent(context, receiver).setAction(action).apply { night?.let { putExtra(AlarmRings.EXTRA_NIGHT, it) } },
    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
  )
