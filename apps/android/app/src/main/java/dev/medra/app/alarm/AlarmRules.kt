package dev.medra.app.alarm

import android.content.Intent
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Tonight's alarm as `GET /alarm-clock/tonight` gives it. The ring is an absolute moment, never a time of day. */
@Serializable
data class Tonight(
  @SerialName("ring_at_epoch") val ringAtEpoch: Long? = null,
  @SerialName("grace_seconds") val graceSeconds: Long = 0,
  val state: String = "off",
  @SerialName("night_id") val nightId: String? = null,
) {
  companion object {
    private val json = Json { ignoreUnknownKeys = true }

    fun parse(body: String): Tonight? = runCatching { json.decodeFromString(serializer(), body) }.getOrNull()?.takeIf { it.state in STATES }

    val STATES = setOf("armed", "disarmed", "verified", "off")
  }
}

/** What asking the server came to when the alarm fired. */
sealed interface ServerAnswer {
  data class Got(val tonight: Tonight) : ServerAnswer
  /** It answered, but with an error or something that is not tonight's alarm. */
  data object Error : ServerAnswer
  /** No answer within the poll timeout. */
  data object Timeout : ServerAnswer
  /** The server could not be reached, or only an answer kept from before was there. */
  data object NoNetwork : ServerAnswer
}

enum class Fire { Ring, Silent }

/** Where a sounding ring shows its Parar: its notification, or, when Medra may not post one, the ring screen itself. */
enum class RingFace { Notification, Screen }

/** The one rule for how the person can stop a ring: without a notification the ring screen opens, so Parar is always there. */
fun ringFace(canNotify: Boolean): RingFace = if (canNotify) RingFace.Notification else RingFace.Screen

/**
 * The one rule when the alarm fires for [night]: silent only when the server says so for this night (verified: the house
 * woke the person; disarmed: nobody rings tonight) or says there is no wake at all (off). Anything else rings, a server
 * that cannot be reached included: that is what a dead man's switch is for.
 */
fun onFire(night: String, answer: ServerAnswer): Fire =
  when (answer) {
    is ServerAnswer.Got ->
      when {
        answer.tonight.state == "off" -> Fire.Silent
        answer.tonight.state in setOf("verified", "disarmed") && answer.tonight.nightId == night -> Fire.Silent
        else -> Fire.Ring
      }
    else -> Fire.Ring
  }

/** What the phone does with its alarm. */
sealed interface Plan {
  /** Sets it at [atMillis] (absolute) for [night]. */
  data class Set(val atMillis: Long, val night: String) : Plan
  data object Cancel : Plan
}

/** What tonight's alarm from the server means for the phone's alarm, with the person's switch [on]. */
fun plan(tonight: Tonight, on: Boolean, nowMillis: Long): Plan {
  val ring = tonight.ringAtEpoch ?: return Plan.Cancel
  val night = tonight.nightId ?: return Plan.Cancel
  if (!on || tonight.state != "armed") return Plan.Cancel
  val at = (ring + tonight.graceSeconds.coerceAtLeast(0)) * 1000
  return if (at > nowMillis) Plan.Set(at, night) else Plan.Cancel
}

/** The alarm the phone keeps between restarts: the night's and, when the person put it off, the snooze. */
@Serializable
data class KeptAlarm(val night: String, val atMillis: Long, val snoozeAtMillis: Long? = null)

/** What is set again: the night's alarm and the snooze, each when it is still ahead. */
data class Rearm(val fire: Plan.Set?, val snooze: Plan.Set?)

/** What is set again after a restart, a clock or zone change or an update: whatever is still ahead and the switch allows. */
fun rearm(kept: KeptAlarm?, on: Boolean, nowMillis: Long): Rearm {
  if (kept == null || !on) return Rearm(null, null)
  return Rearm(
    Plan.Set(kept.atMillis, kept.night).takeIf { it.atMillis > nowMillis },
    kept.snoozeAtMillis?.let { Plan.Set(it, kept.night) }?.takeIf { it.atMillis > nowMillis },
  )
}

/** The broadcasts after which every alarm is set again: the system drops them on a restart and an update. */
val REARM_ACTIONS: Set<String> =
  setOf(
    Intent.ACTION_BOOT_COMPLETED,
    Intent.ACTION_TIME_CHANGED,
    Intent.ACTION_TIMEZONE_CHANGED,
    Intent.ACTION_MY_PACKAGE_REPLACED,
    "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED",
  )
