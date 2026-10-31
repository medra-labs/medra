package dev.medra.app.ui.home

import dev.medra.app.data.Agent
import dev.medra.app.data.AwayEntry
import dev.medra.app.ui.agents.AgentStatus
import dev.medra.app.ui.agents.agentStatus

/**
 * What the home button shows of the agents (docs/DECISIONS.md, "The bottom of the home is a dock and three buttons"): the
 * usual circle at rest, violet with a turning dot while one works, and a hop while one waits for the person.
 */
enum class HomeButtonState { Rest, Working, Waiting }

/**
 * The home button's state from what the home already reads: the agents' own states ([agentStatus], the one rule for an
 * agent) and the "while you were away" entries that wait for an answer. Waiting wins, since only the person can move it on;
 * a paused agent counts as resting, since nothing of it runs.
 */
fun homeButtonState(agents: List<Agent>?, away: List<AwayEntry> = emptyList()): HomeButtonState {
  val statuses = agents.orEmpty().map(::agentStatus)
  return when {
    AgentStatus.Waiting in statuses || away.any { it.needsYou } -> HomeButtonState.Waiting
    AgentStatus.Working in statuses -> HomeButtonState.Working
    else -> HomeButtonState.Rest
  }
}

/**
 * The system's home intent reached Medra: when ([at], to tell one press from the next) and whether Medra's home was
 * already in front then ([alreadyOnHome]), or the person came back to it from another app.
 */
data class HomePress(val at: Long, val alreadyOnHome: Boolean)

/**
 * Whether a home press takes the home to its first page. Pressed on the home itself it does, as on any launcher; coming
 * back from another app (the home line inside an app, the system's gesture) it closes what was open but leaves the page
 * where the person left it, so the home does not slide across its pages as it comes back.
 */
fun homePressGoesFirst(alreadyOnHome: Boolean): Boolean = alreadyOnHome

/** What a touch on the home button was. */
enum class HomeGesture { Tap, Hold, SwipeUp }

/**
 * Reads a touch on the home button once it has gone on for [heldMillis] with the finger [upPx] above where it went down
 * (negative is below), or ended there when [released]. A slide up past [swipeUpPx] or a hold past [holdMillis] talks to
 * Medra; a release before either is a tap. Null while it is still undecided.
 */
fun homeGesture(heldMillis: Long, upPx: Float, released: Boolean, holdMillis: Int, swipeUpPx: Float): HomeGesture? =
  when {
    upPx >= swipeUpPx -> HomeGesture.SwipeUp
    heldMillis >= holdMillis -> HomeGesture.Hold
    released -> HomeGesture.Tap
    else -> null
  }
