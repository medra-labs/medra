package dev.medra.app.phone

import android.content.Context
import dev.medra.app.data.AssistantClient
import dev.medra.app.data.CardAnswer
import dev.medra.app.settings.PhoneActionSettings
import java.time.OffsetDateTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** A phone action that waits for the phone on the server (`GET /phone/actions`): its question's id, and the action. */
data class QueuedAction(val id: String, val conversation: String, val action: PhoneAction)

/** What the phone asks the server about phone actions, so the queue can be tried without one. */
interface PhoneActionsApi {
  /** What waits for the phone, oldest first; null when the server could not be asked. */
  suspend fun pending(): List<QueuedAction>?

  /** Whether the question [id] still waits (`GET /approve/{id}`); null when the server could not be asked. */
  suspend fun waiting(id: String): Boolean?

  /** What came of the action asked under [id] (`POST /approve {id, answer}`). */
  suspend fun answer(id: String, result: PhoneResult): Boolean

  companion object {
    fun of(client: AssistantClient = AssistantClient()): PhoneActionsApi = object : PhoneActionsApi {
      override suspend fun pending() = client.phoneActions()
      override suspend fun waiting(id: String) = client.waiting(id)
      override suspend fun answer(id: String, result: PhoneResult) = client.answer(id, CardAnswer.Phone(result))
    }
  }
}

/**
 * The phone actions this process has taken on, by question id, so none is done twice whichever way it came (the open
 * conversation, or the queue read at start, on coming back to the front or from a notification), and what came of each one
 * done, for the conversation that shows its card.
 */
class PhoneClaims {
  private val taken = HashSet<String>()
  private val _results = MutableSharedFlow<Pair<String, PhoneResult>>(extraBufferCapacity = 16)

  /** Each action done here, with what came of it, as soon as it is known. */
  val results: SharedFlow<Pair<String, PhoneResult>> = _results

  /** Takes [id] on. False when it was already taken. */
  @Synchronized fun claim(id: String): Boolean = taken.add(id)

  /** Gives [id] back, to be tried again later (the server could not be asked). */
  @Synchronized fun release(id: String) { taken.remove(id) }

  @Synchronized fun claimed(id: String): Boolean = id in taken

  internal fun tell(id: String, result: PhoneResult) { _results.tryEmit(id to result) }

  companion object {
    val shared = PhoneClaims()
  }
}

/** Whether an action's time has passed: its [until] is before [now]. An action that does not say, or says what cannot be read, has not. */
fun passed(until: String?, now: OffsetDateTime): Boolean =
  until?.let { runCatching { OffsetDateTime.parse(it) }.getOrNull() }?.isBefore(now) == true

/** What came of trying an action. */
sealed interface Attempt {
  /** It was done here now, and the server was told. */
  data class Done(val result: PhoneResult) : Attempt
  /** The server could not be asked whether it still waits: it is tried again later. */
  data object NotNow : Attempt
  /** Nothing to do: already taken on here, no longer waiting, or past its time. */
  data object Skipped : Attempt
}

/**
 * The one way every phone action is done, whether it came in the conversation on screen or waited in the queue: take it on
 * once ([PhoneClaims]), leave it when its time has passed, ask the server whether it still waits, do it ([PhoneActor]), and
 * tell the server what really showed. The caller makes sure Medra is in front, which Android needs to start another screen.
 */
class PhoneDoer(
  private val api: PhoneActionsApi,
  private val actor: PhoneActor,
  private val claims: PhoneClaims = PhoneClaims.shared,
  private val now: () -> OffsetDateTime = { OffsetDateTime.now() },
) {
  suspend fun attempt(id: String, action: PhoneAction): Attempt {
    if (!claims.claim(id)) return Attempt.Skipped
    if (passed(action.until, now())) return Attempt.Skipped
    when (api.waiting(id)) {
      null -> { claims.release(id); return Attempt.NotNow }
      false -> return Attempt.Skipped
      true -> Unit
    }
    val result = actor.perform(action)
    claims.tell(id, result)
    api.answer(id, result)
    return Attempt.Done(result)
  }

  /** Every action that waits on the server, oldest first, each through [attempt]. How many were done. */
  suspend fun drain(): Int {
    val waiting = api.pending() ?: return 0
    return waiting.count { attempt(it.id, it.action) is Attempt.Done }
  }
}

/**
 * The queue read when Medra can act (docs/DECISIONS.md, "The phone side of the 2026-10-23 answers"): at start, on coming
 * back to the front and when a notification about a phone action is tapped. One read at a time; it waits for a Medra
 * screen to be in front first, since Android starts another app's screen only from there.
 */
object PhoneQueue {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  private val lock = Mutex()

  fun soon(context: Context, settings: PhoneActionSettings = PhoneActionSettings()) {
    val app = context.applicationContext
    scope.launch {
      if (lock.isLocked) return@launch
      lock.withLock {
        if (!MedraForeground.inFront(settings.frontMillis)) return@withLock
        runCatching { PhoneDoer(PhoneActionsApi.of(), PhoneActor.of(app, settings)).drain() }
      }
    }
  }
}
