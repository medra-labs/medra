package dev.medra.app.ui.chat

enum class StepState { Working, Done, Error }

/** One thing the assistant did on the way to an answer, as the backend's status lines tell it. */
data class ChatStep(val label: String, val state: StepState = StepState.Working)

/**
 * The steps after a status line arrives. The backend only says what it is doing now, so a new line means the one
 * before it is finished, and a line that repeats the current one changes nothing.
 */
internal fun stepsAfterStatus(steps: List<ChatStep>, text: String): List<ChatStep> {
  if (text.isBlank()) return steps
  if (steps.lastOrNull()?.let { it.label == text && it.state == StepState.Working } == true) return steps
  return steps.map { if (it.state == StepState.Working) it.copy(state = StepState.Done) else it } + ChatStep(text)
}

/** The steps once the turn stops working: the one running is done, or failed when the turn did. */
internal fun stepsSettled(steps: List<ChatStep>, failed: Boolean = false): List<ChatStep> =
  steps.map { if (it.state == StepState.Working) it.copy(state = if (failed) StepState.Error else StepState.Done) else it }

/** The steps that are over: they sit in the compartment, and the one still running is the shimmering line. */
internal fun finishedSteps(steps: List<ChatStep>): List<ChatStep> = steps.filter { it.state != StepState.Working }

/** A question the assistant asked, once the person has answered it. It stays in the thread as a quiet line. */
data class Answered(val title: String, val allowed: Boolean)

/** One detail of a proposal: what it is called and the value it would run with. */
data class Detail(val key: String, val value: String)

private val keyLine = Regex("^([A-Za-z_][\\w.-]*): ?(.*)$")

/**
 * The arguments of a tool as `key: value` lines, as pairs. A line without a key is the rest of the value before it.
 * Keys read as words: `file_name` is `file name`.
 */
internal fun detailsOf(detail: String): List<Detail> {
  val out = ArrayList<Detail>()
  for (line in detail.lineSequence()) {
    val match = keyLine.matchEntire(line)
    if (match != null) out += Detail(match.groupValues[1].replace('_', ' ').replace('-', ' '), match.groupValues[2])
    else if (line.isNotBlank() && out.isNotEmpty()) out[out.lastIndex] = out.last().let { it.copy(value = (it.value + "\n" + line).trim()) }
  }
  return out.filter { it.value.isNotBlank() }
}

enum class OfferState { Offered, Made, Declined }

/**
 * What the assistant offers at the end of an answer: a skill, a mini-app or a connection (docs/DESIGN.md, Conversation).
 * It says what it reads and what it unlocks. The backend does not send offers yet, so nothing makes one.
 */
data class ChatOffer(
  val id: String,
  val title: String,
  val reads: String,
  val unlocks: String,
  val state: OfferState = OfferState.Offered,
  /** A connection reaches out of the phone: making it is confirmed again, in its own square. */
  val external: Boolean = false,
)

/** The offers after the person answered one. An offer that is turned down is gone, and is not offered again. */
internal fun offersAfter(offers: List<ChatOffer>, id: String, make: Boolean): List<ChatOffer> =
  offers.map { if (it.id == id && it.state == OfferState.Offered) it.copy(state = if (make) OfferState.Made else OfferState.Declined) else it }

/** What the aurora is lit by. */
enum class AuroraActivity { Rest, Thinking, Answering }

/** Thinking while no word or screen has come yet, answering while they do, at rest once nothing works. */
internal fun auroraActivity(turns: List<ChatTurn>): AuroraActivity {
  val last = turns.lastOrNull { it.working } ?: return AuroraActivity.Rest
  return if (last.text.isEmpty() && last.before.isEmpty() && last.screen.piece == null) AuroraActivity.Thinking else AuroraActivity.Answering
}

/** How bright the aurora is: nothing when it is off, the intensity while it thinks (a bit less answering), the rest share otherwise. */
internal fun auroraLevel(activity: AuroraActivity, settings: ChatSettings): Float {
  if (!settings.aurora) return 0f
  val full = settings.auroraIntensity.coerceIn(0f, 1f)
  return when (activity) {
    AuroraActivity.Thinking -> full
    AuroraActivity.Answering -> full * 0.75f
    AuroraActivity.Rest -> full * settings.auroraAtRest.coerceIn(0f, 1f)
  }
}

/** How fast the lights go compared with thinking: slower while the answer is written, and still at rest. */
internal fun auroraPace(activity: AuroraActivity): Float = when (activity) {
  AuroraActivity.Thinking -> 1f
  AuroraActivity.Answering -> 0.4f
  AuroraActivity.Rest -> 0f
}
