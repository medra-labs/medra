package dev.medra.app.phone.screen

import dev.medra.app.settings.ScreenDriverSettings
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.delay

/** Which way a swipe's finger moves: `up` brings what is below into view, as a person scrolls down a page. */
enum class SwipeDirection(val wire: String) {
  Up("up"), Down("down"), Left("left"), Right("right");

  companion object {
    fun of(wire: String?): SwipeDirection? = entries.firstOrNull { it.wire == wire }
  }
}

/** Why something done on the screen did not happen, as the phone answers an agent (`why`). */
object ScreenWhy {
  /** The screen id is not the last read's: the screen may have changed since, so nothing is done. */
  const val STALE = "stale_screen"
  /** No element has that index in the read. */
  const val NO_ELEMENT = "no_element"
  /** Text goes only into a field. */
  const val NOT_A_FIELD = "not_a_field"
  /** The text was put in but the field does not show it. */
  const val NOT_TYPED = "not_typed"
  /** The screen could not be read. */
  const val READ_FAILED = "read_failed"
  /** The phone refused or failed the action. */
  const val FAILED = "failed"
  /** The action's fields could not be read. */
  const val INVALID = "invalid"
}

/** What came of reading or acting: the screen as it is now, or why not. */
sealed interface ScreenOutcome {
  data class Done(val screen: Screen) : ScreenOutcome
  data class Failed(val why: String, val error: String) : ScreenOutcome
}

/** A small picture of the screen, as base64 JPEG, or why there is none. */
sealed interface ShotOutcome {
  data class Done(val jpegBase64: String) : ShotOutcome
  data class Failed(val why: String, val error: String) : ShotOutcome
}

/**
 * The phone's screen for an agent: read it as a list of elements, act on one of them by its index in the last read, and
 * look at it. Every action answers with a new read taken once the screen settled, so an index never outlives its read: an
 * action that names an older read's id fails as [ScreenWhy.STALE] and does nothing.
 */
interface ScreenDriver {
  suspend fun read(): ScreenOutcome
  suspend fun tap(screenId: String, index: Int): ScreenOutcome
  suspend fun type(screenId: String, index: Int, text: String): ScreenOutcome
  suspend fun swipe(direction: SwipeDirection): ScreenOutcome
  suspend fun back(): ScreenOutcome
  suspend fun home(): ScreenOutcome
  suspend fun shot(): ShotOutcome
}

/**
 * What can see and touch the screen with ADB's rights: Shizuku's screen service on the phone ([ShizukuScreenHost]), a
 * stand-in in tests. Each call fails with what went wrong.
 */
interface ScreenHost {
  /** The window in front as a dump ([UiDump] reads it). */
  suspend fun dump(): Result<String>

  /** Runs `input` with [args]: a tap, a key, a swipe. */
  suspend fun input(args: List<String>): Result<Unit>

  /** Puts [text] into the field under ([x], [y]), replacing what it held. */
  suspend fun setText(x: Int, y: Int, text: String): Result<Unit>

  /** A small JPEG of the screen. */
  suspend fun shot(maxSide: Int, quality: Int): Result<ByteArray>
}

/**
 * The one driver: it keeps the last read, refuses an index into any other, acts through a [ScreenHost], waits for the
 * screen to settle and reads it again. Shizuku gives it the host on the phone; tests give it saved dumps.
 */
class HostScreenDriver(
  private val host: ScreenHost,
  private val settings: ScreenDriverSettings = ScreenDriverSettings(),
  private val pause: suspend (Long) -> Unit = { delay(it) },
) : ScreenDriver {
  private val counter = AtomicLong(0)

  /** The last read: the only one whose indices an action may name. */
  @Volatile var last: Screen? = null
    private set

  /** One look at the screen, tried again when it comes back unreadable; the error when it never does. */
  private suspend fun look(): Pair<ParsedScreen?, String> {
    var error = "the screen could not be read"
    repeat(settings.readRetries.coerceAtLeast(0) + 1) { attempt ->
      if (attempt > 0) pause(settings.settleMillis)
      val dump = host.dump()
      val parsed = dump.getOrNull()?.let { UiDump.parse(it, settings) }
      if (parsed != null) return parsed to ""
      error = dump.exceptionOrNull()?.message ?: "the screen's dump could not be read"
    }
    return null to error
  }

  /** The read an action names: it gets an id and becomes the only one an action may name. */
  private fun named(parsed: ParsedScreen): ScreenOutcome.Done {
    val screen = Screen("s${counter.incrementAndGet()}", parsed.pkg, parsed.elements, parsed.width, parsed.height, parsed.cut)
    last = screen
    return ScreenOutcome.Done(screen)
  }

  private fun failedRead(error: String): ScreenOutcome.Failed {
    // A failed read leaves no screen to act on.
    last = null
    return ScreenOutcome.Failed(ScreenWhy.READ_FAILED, error)
  }

  override suspend fun read(): ScreenOutcome {
    val (parsed, error) = look()
    return parsed?.let(::named) ?: failedRead(error)
  }

  /**
   * The screen once it stopped changing: read until two reads [ScreenDriverSettings.stableMillis] apart are the same, at
   * most [ScreenDriverSettings.stableReads] times. A list still flinging after a swipe is not read half way.
   */
  private suspend fun settled(): ScreenOutcome {
    var (before, error) = look()
    repeat(settings.stableReads.coerceAtLeast(1) - 1) {
      if (before == null) return failedRead(error)
      pause(settings.stableMillis)
      val (now, nowError) = look()
      if (now == before) return named(now!!)
      before = now
      error = nowError
    }
    return before?.let(::named) ?: failedRead(error)
  }

  /** The element [index] of the read [screenId] when that read is the last one, or why not. */
  private fun element(screenId: String, index: Int): Pair<ScreenElement?, ScreenOutcome.Failed?> {
    val screen = last
    if (screen == null || screen.id != screenId) {
      val now = screen?.let { " (the last is ${it.id})" } ?: ""
      return null to ScreenOutcome.Failed(ScreenWhy.STALE, "screen $screenId is not the last one read$now; read the screen again")
    }
    val el = screen.elements.getOrNull(index) ?: return null to ScreenOutcome.Failed(ScreenWhy.NO_ELEMENT, "screen $screenId has no element $index")
    return el to null
  }

  /** Does [step], then waits for the screen to settle and reads it again. */
  private suspend fun then(step: Result<Unit>, what: String): ScreenOutcome {
    // Whatever was done, the read the agent had is no longer the screen.
    last = null
    step.exceptionOrNull()?.let { return ScreenOutcome.Failed(ScreenWhy.FAILED, it.message ?: "$what failed") }
    pause(settings.settleMillis)
    return settled()
  }

  override suspend fun tap(screenId: String, index: Int): ScreenOutcome {
    val (el, bad) = element(screenId, index)
    if (bad != null) return bad
    return then(host.input(listOf("tap", el!!.bounds.centerX.toString(), el.bounds.centerY.toString())), "tap")
  }

  override suspend fun type(screenId: String, index: Int, text: String): ScreenOutcome {
    val (el, bad) = element(screenId, index)
    if (bad != null) return bad
    if (el!!.role != ElementRole.Field) return ScreenOutcome.Failed(ScreenWhy.NOT_A_FIELD, "element $index is a ${el.role.wire}, not a field")
    val after = then(host.setText(el.bounds.centerX, el.bounds.centerY, text), "typing")
    if (after !is ScreenOutcome.Done) return after
    // Done only when a field now shows the text, unless the field hides what is typed in it.
    val shows = el.password || after.screen.elements.any { it.role == ElementRole.Field && sameTyped(it.text, text) }
    return if (shows) after else ScreenOutcome.Failed(ScreenWhy.NOT_TYPED, "the field does not show the text after typing")
  }

  override suspend fun swipe(direction: SwipeDirection): ScreenOutcome {
    val screen = last ?: (read() as? ScreenOutcome.Done)?.screen ?: return ScreenOutcome.Failed(ScreenWhy.READ_FAILED, "the screen's size is not known")
    val line = swipeLine(direction, screen.width, screen.height, settings.swipeShare)
    return then(host.input(listOf("swipe") + line.map { it.toString() } + settings.swipeMillis.toString()), "swipe")
  }

  override suspend fun back(): ScreenOutcome = then(host.input(listOf("keyevent", "KEYCODE_BACK")), "back")

  override suspend fun home(): ScreenOutcome = then(host.input(listOf("keyevent", "KEYCODE_HOME")), "home")

  override suspend fun shot(): ShotOutcome {
    val jpeg = host.shot(settings.shotMaxSide, settings.shotQuality.coerceIn(1, 100))
    return jpeg.fold(
      { ShotOutcome.Done(java.util.Base64.getEncoder().encodeToString(it)) },
      { ShotOutcome.Failed(ScreenWhy.FAILED, it.message ?: "the screenshot failed") },
    )
  }

  companion object {
    /**
     * Whether a field showing [shown] holds what was typed ([typed]): the same letters and digits in the same order, so a
     * field that formats as it goes ("600 12 34 56" for "600123456", "+34 600...") still counts.
     */
    fun sameTyped(shown: String, typed: String): Boolean {
      fun bare(s: String) = s.filter { it.isLetterOrDigit() }.lowercase()
      val want = bare(typed)
      return shown == typed || want.isNotEmpty() && bare(shown).contains(want)
    }

    /** Where a swipe starts and ends: through the middle of the screen, [share] of its side long. */
    fun swipeLine(direction: SwipeDirection, width: Int, height: Int, share: Float): List<Int> {
      val cx = width / 2
      val cy = height / 2
      val dx = (width * share / 2).toInt()
      val dy = (height * share / 2).toInt()
      return when (direction) {
        SwipeDirection.Up -> listOf(cx, cy + dy, cx, cy - dy)
        SwipeDirection.Down -> listOf(cx, cy - dy, cx, cy + dy)
        SwipeDirection.Left -> listOf(cx + dx, cy, cx - dx, cy)
        SwipeDirection.Right -> listOf(cx - dx, cy, cx + dx, cy)
      }
    }
  }
}
