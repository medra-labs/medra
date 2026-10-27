package dev.medra.app.ui.chat

import dev.medra.app.data.AppOffer
import dev.medra.app.data.Helper
import dev.medra.app.data.MedraApp

enum class StepState { Working, Done, Error }

/**
 * One thing the assistant did on the way to an answer, as the backend's status lines tell it. [children] are the steps of
 * a sub-agent the step handed work to (the app maker making an app), in the order they ran.
 */
data class ChatStep(
  val label: String,
  val state: StepState = StepState.Working,
  val children: List<ChatStep> = emptyList(),
  /** The nested run this step is, when another agent works in it ([helper]); its statuses go under it. */
  val run: String? = null,
  /** Another of the person's agents that works on a task handed to it in this step: its block shows its avatar and name. */
  val helper: Helper? = null,
  /** What that agent answered, its first line, once it is done. */
  val said: String = "",
  /**
   * The runs of the app maker's roles (planner, builder) that worked inside this step, the call that made or changes an
   * app: their statuses go under it and their end says how it went, by run id wherever the log is read from.
   */
  val roles: List<String> = emptyList(),
  /** Why the step failed, when the backend said ("steps", "timeout", "error", "not_delivered"): its line says so. */
  val why: String? = null,
)

/** Whether [step] is where the nested run [run] works: the agent's block it is, or the call a role of the app maker runs for. */
private fun holds(step: ChatStep, run: String): Boolean = step.run == run || run in step.roles

/**
 * The steps after one of the app maker's roles starts its run [run] ([AssistantEvent.RoleStart]) inside the call that
 * made or changes an app, which [title] names. The call is the step running now (its status came just before); with
 * none running, as when the log is read from a point after it, the role's work gets a step of its own with that title.
 * Inside an agent's block ([parent] is its run) the same happens among that block's steps.
 */
internal fun stepsAfterRoleStart(steps: List<ChatStep>, run: String, parent: String?, title: String): List<ChatStep> {
  if (hasRun(steps, run)) return steps
  if (parent != null && steps.any { it.run == parent || hasRun(it.children, parent) }) {
    return steps.map {
      when {
        it.run == parent -> it.copy(children = callFor(it.children, run, title))
        hasRun(it.children, parent) -> it.copy(children = stepsAfterRoleStart(it.children, run, parent, title))
        else -> it
      }
    }
  }
  return callFor(steps, run, title)
}

private fun callFor(steps: List<ChatStep>, run: String, title: String): List<ChatStep> {
  val last = steps.lastOrNull()
  if (last != null && last.state == StepState.Working && last.helper == null && last.run == null) return steps.dropLast(1) + last.copy(roles = last.roles + run)
  return stepsSettled(steps) + ChatStep(title, roles = listOf(run))
}

/**
 * The steps after another agent starts on a handed task ([AssistantEvent.WorkStart]). It goes under the step of the run
 * that handed it over ([parent], an agent's block further in), or else at the top. There the step running now is the
 * call that handed it over, so that step becomes the agent's block; with nothing running it gets a block of its own.
 */
internal fun stepsAfterWorkStart(steps: List<ChatStep>, run: String, parent: String?, helper: Helper, task: String): List<ChatStep> {
  if (parent != null && hasRun(steps, parent)) {
    return steps.map {
      when {
        it.run == parent -> it.copy(children = blockAtEnd(it.children, run, helper, task))
        hasRun(it.children, parent) -> it.copy(children = stepsAfterWorkStart(it.children, run, parent, helper, task))
        else -> it
      }
    }
  }
  return blockAtEnd(steps, run, helper, task)
}

private fun blockAtEnd(steps: List<ChatStep>, run: String, helper: Helper, task: String): List<ChatStep> {
  val last = steps.lastOrNull()
  if (last != null && last.state == StepState.Working && last.helper == null && last.run == null) return steps.dropLast(1) + last.copy(run = run, helper = helper, label = task.ifBlank { last.label })
  return stepsSettled(steps) + ChatStep(task.ifBlank { helper.name }, run = run, helper = helper)
}

private fun hasRun(steps: List<ChatStep>, run: String): Boolean = steps.any { holds(it, run) || hasRun(it.children, run) }

/**
 * The steps after a nested status line of run [run]. This is the one place every kind of nested work goes through (an
 * agent working on a handed task, a role of the app maker, a role from a log written before roles said where they start):
 * the line goes under the step that holds the run, found by its id. A run no step holds yet goes under the step that is
 * running ([stepsAfterNested]), which keeps the run from then on, so its later lines and its end find it there.
 */
internal fun stepsAfterRunStatus(steps: List<ChatStep>, run: String?, text: String): List<ChatStep> {
  if (run == null || !hasRun(steps, run)) return stepsAfterNested(steps, text, run)
  return steps.map { if (holds(it, run)) it.copy(children = stepsAfterStatus(it.children, text)) else if (hasRun(it.children, run)) it.copy(children = stepsAfterRunStatus(it.children, run, text)) else it }
}

/**
 * The steps once the nested run [run] ended. An agent's block is done (or failed) with what its agent said, and so is all
 * inside it. A role's run ends inside the call it worked for: its steps are over, and when it delivered nothing and said
 * why ([why], the builder), the call failed, so the conversation shows it failed and why, live and opened again.
 */
internal fun stepsAfterWorkEnd(steps: List<ChatStep>, run: String, ok: Boolean, said: String, why: String? = null): List<ChatStep> =
  steps.map {
    when {
      it.run == run -> it.copy(state = if (ok) StepState.Done else StepState.Error, said = said, children = stepsSettled(it.children, failed = !ok))
      run in it.roles -> {
        val failed = !ok && why != null
        it.copy(state = if (failed) StepState.Error else it.state, why = if (failed) why else it.why, children = stepsSettled(it.children, failed))
      }
      hasRun(it.children, run) -> it.copy(children = stepsAfterWorkEnd(it.children, run, ok, said, why))
      else -> it
    }
  }

/** The agent working now, the innermost: whose block holds the step that runs. Null when only the turn's own agent works. */
internal fun speaking(steps: List<ChatStep>): ChatStep? {
  val working = steps.lastOrNull { it.state == StepState.Working && it.helper != null } ?: return null
  return speaking(working.children) ?: working
}

/**
 * The steps after a status line arrives. The backend only says what it is doing now, so a new line means the one
 * before it is finished, and a line that repeats the current one changes nothing.
 */
internal fun stepsAfterStatus(steps: List<ChatStep>, text: String): List<ChatStep> {
  if (text.isBlank()) return steps
  if (steps.lastOrNull()?.let { it.label == text && it.state == StepState.Working } == true) return steps
  return stepsSettled(steps) + ChatStep(text)
}

/**
 * The steps after a sub-agent's status line arrives: it goes under the step that is running (the call that handed the
 * work over), which keeps running; with no step running it starts one of its own.
 */
internal fun stepsAfterNested(steps: List<ChatStep>, text: String, run: String? = null): List<ChatStep> {
  val last = steps.lastOrNull()
  if (text.isBlank()) return steps
  if (last == null || last.state != StepState.Working) return stepsSettled(steps) + ChatStep(text, roles = listOfNotNull(run))
  val roles = if (run == null || run in last.roles || last.run == run) last.roles else last.roles + run
  return steps.dropLast(1) + last.copy(children = stepsAfterStatus(last.children, text), roles = roles)
}

/**
 * The steps once the turn stops working: the one running is done, or failed when the turn did, and so is anything still
 * running inside any step (a role's last line under a call that already ended).
 */
internal fun stepsSettled(steps: List<ChatStep>, failed: Boolean = false): List<ChatStep> =
  steps.map {
    if (it.state == StepState.Working) it.copy(state = if (failed) StepState.Error else StepState.Done, children = stepsSettled(it.children, failed))
    else if (it.children.any { c -> c.state == StepState.Working || c.children.isNotEmpty() }) it.copy(children = stepsSettled(it.children, failed))
    else it
  }

/**
 * The call that is making or changing an app right now: the running step its roles (planner, builder) work in, once
 * they have said something. Null when no app is being made.
 */
internal fun makingStep(steps: List<ChatStep>): ChatStep? =
  steps.lastOrNull { it.state == StepState.Working && it.helper == null && it.roles.isNotEmpty() && it.children.isNotEmpty() }

/**
 * What the making of an app shows while it works: the last [recent] steps it finished and the one it is on, and how many
 * came before them. With [all] (the person asked to see each step), every one of them.
 */
internal fun buildProgress(children: List<ChatStep>, recent: Int, all: Boolean): Pair<Int, List<ChatStep>> {
  if (all) return 0 to children
  val running = children.lastOrNull()?.takeIf { it.state == StepState.Working }
  val done = if (running != null) children.dropLast(1) else children
  val shown = done.takeLast(recent.coerceAtLeast(0)) + listOfNotNull(running)
  return (children.size - shown.size) to shown
}

/** The steps that are over: they sit in the compartment, and the one still running is the shimmering line. */
internal fun finishedSteps(steps: List<ChatStep>): List<ChatStep> = steps.filter { it.state != StepState.Working }

/**
 * The steps as a list shows them, at every depth (the compartment, a call's nested steps, an app being made, an agent's
 * block). A [passing] line (thinking, trying again) that is over is not a step: it only said the agent was between two.
 * The one running stays, since it is what happens now; one a failure cut is not a step either, as the failure says it.
 * Two plain steps in a row with the same words are one, which is
 * what dropping a passing line between them leaves ("Reading a guide, Thinking, Reading a guide").
 */
internal fun stepsShown(steps: List<ChatStep>, passing: Set<String>): List<ChatStep> {
  val out = ArrayList<ChatStep>()
  steps.forEachIndexed { i, step ->
    val plain = step.helper == null && step.children.isEmpty() && step.roles.isEmpty() && step.run == null
    val running = step.state == StepState.Working && i == steps.lastIndex
    if (plain && step.label in passing && !running) return@forEachIndexed
    val shown = if (step.children.isEmpty()) step else step.copy(children = stepsShown(step.children, passing))
    val before = out.lastOrNull()
    val samePlain = before != null && plain && before.label == shown.label && before.helper == null && before.children.isEmpty() && before.roles.isEmpty() && before.run == null && before.state == StepState.Done
    if (samePlain) out[out.lastIndex] = shown else out += shown
  }
  return out
}

/**
 * The turn's own steps with what each call did in the person's words ([ToolCall.line], "Search «flights» in your notes")
 * in place of the tool's title ("Searching your notes"), which only says what kind of thing ran. Calls are matched to the
 * steps in order by that title; a step that ran several calls (two searches in a row) becomes one step per call. A call
 * that handed work over (making an app, an agent's task) keeps its steps under it and takes the call's words.
 */
internal fun stepsWithCalls(steps: List<ChatStep>, calls: List<ToolCall>): List<ChatStep> {
  if (calls.isEmpty()) return steps
  val byStep = HashMap<Int, MutableList<ToolCall>>()
  var at = 0
  for (call in calls) {
    if (call.title.isBlank()) continue
    val j = (at until steps.size).firstOrNull { steps[it].helper == null && steps[it].label == call.title } ?: continue
    byStep.getOrPut(j) { ArrayList() } += call
    at = j
  }
  return steps.flatMapIndexed { j, step ->
    val mine = byStep[j]
    when {
      mine == null -> listOf(step)
      step.children.isNotEmpty() || step.roles.isNotEmpty() || mine.size == 1 -> listOf(step.copy(label = mine.last().line))
      // The calls before the last are over even while the step runs.
      else -> mine.mapIndexed { k, call -> step.copy(label = call.line, state = if (k < mine.lastIndex && step.state == StepState.Working) StepState.Done else step.state) }
    }
  }
}

/** A question the assistant asked, once the person has answered it. It stays in the thread as a quiet line. */
data class Answered(val title: String, val allowed: Boolean, val kept: String? = null)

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
    // A plain line is a detail of its own with no name (the text of a note, the address a call opens).
    else if (line.isNotBlank()) out += Detail("", line.trim())
  }
  return out.filter { it.value.isNotBlank() }
}

enum class OfferState { Offered, Made, Declined }

/**
 * What the assistant offers at the end of an answer: a skill, a mini-app or a connection (docs/DESIGN.md, Conversation).
 * It says what it reads, what it keeps and what it unlocks. Today the backend offers apps ([app]); made, the card keeps
 * the app it became ([made]) so its line opens it.
 */
data class ChatOffer(
  val id: String,
  val title: String,
  val reads: List<String> = emptyList(),
  val unlocks: List<String> = emptyList(),
  val state: OfferState = OfferState.Offered,
  /** A connection reaches out of the phone: making it is confirmed again, in its own square. */
  val external: Boolean = false,
  val keeps: List<String> = emptyList(),
  /** Why the agent offers it, in its own words. */
  val why: String = "",
  val app: AppOffer? = null,
  val made: MedraApp? = null,
  /** Make it was pressed and the app is being made. */
  val making: Boolean = false,
  /** Making it did not work, so the card stays and can be tried again. */
  val failed: Boolean = false,
)

/** The card for an app the agent offers. */
fun chatOffer(offer: AppOffer): ChatOffer =
  ChatOffer(offer.id, offer.title.ifBlank { offer.name }, offer.reads, offer.unlocks, keeps = offer.keeps, why = offer.why, app = offer)

/** The offers of a turn after another arrives: the backend shows an offer once a turn, so one with the same id is not added twice. */
internal fun offersWith(offers: List<ChatOffer>, offer: ChatOffer): List<ChatOffer> = if (offers.any { it.id == offer.id }) offers else offers + offer

/** The offers after the person answered one. An offer that is turned down is gone, and is not offered again. */
internal fun offersAfter(offers: List<ChatOffer>, id: String, make: Boolean): List<ChatOffer> =
  offers.map { if (it.id == id && it.state == OfferState.Offered) it.copy(state = if (make) OfferState.Made else OfferState.Declined) else it }

/** The offers once Make it was pressed: the card waits while the app is made, or settles into the app ([made] null: it failed). */
internal fun offersMaking(offers: List<ChatOffer>, id: String): List<ChatOffer> =
  offers.map { if (it.id == id && it.state == OfferState.Offered) it.copy(making = true, failed = false) else it }

internal fun offersMade(offers: List<ChatOffer>, id: String, made: MedraApp?): List<ChatOffer> =
  offers.map {
    if (it.id != id) it
    else if (made == null) it.copy(making = false, failed = true)
    else it.copy(state = OfferState.Made, made = made, making = false, failed = false)
  }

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
