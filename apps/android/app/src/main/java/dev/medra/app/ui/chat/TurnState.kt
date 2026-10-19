package dev.medra.app.ui.chat

import dev.medra.app.data.AssistantEvent
import dev.medra.app.data.MedraApp
import dev.medra.app.data.StoredApp

/** An app the agent made or changed in a turn: the conversation shows it as a card that opens it. */
data class ChatApp(val app: MedraApp, val changed: Boolean = false)

/** The apps of a turn after another arrives. An app shows once: a change to one made in the same turn keeps it as made, with its new face. */
internal fun appsWith(apps: List<ChatApp>, next: ChatApp): List<ChatApp> {
  val at = apps.indexOfFirst { it.app.id == next.app.id }
  if (at < 0) return apps + next
  return apps.mapIndexed { i, it -> if (i == at) ChatApp(next.app, changed = it.changed && next.changed) else it }
}

internal fun ChatApp.stored(): StoredApp = StoredApp(app.id, app.name, app.icon, app.templateName, changed)

internal fun StoredApp.chatApp(): ChatApp = ChatApp(MedraApp(id, name, icon, template = "", templateName = templateName), changed)

/**
 * A turn after one event of the answer's stream: what it says, what it is doing, what it asks and what it made. The
 * screen inside the text is read by the view model, and a failure's words need the phone's state, so [AssistantEvent.Failed]
 * and [AssistantEvent.Unavailable] are left as they are here.
 */
internal fun turnAfter(turn: ChatTurn, event: AssistantEvent): ChatTurn = when (event) {
  is AssistantEvent.Delta -> turn.copy(text = turn.text + event.text)
  AssistantEvent.Retry -> turn.copy(text = "")
  is AssistantEvent.Status -> turn.copy(status = event.text, asking = null, steps = stepsAfterStatus(turn.steps, event.text))
  // The backend asks between two calls, so what ran before the question is over, and nothing runs while it waits.
  is AssistantEvent.Ask -> turn.copy(asking = event, status = null, steps = stepsSettled(turn.steps))
  is AssistantEvent.Offer -> turn.copy(offers = offersWith(turn.offers, chatOffer(event.offer)))
  is AssistantEvent.App -> turn.copy(apps = appsWith(turn.apps, ChatApp(event.app, event.changed)))
  is AssistantEvent.Done -> turn.settled().copy(text = event.text, complete = true)
  is AssistantEvent.Failed, is AssistantEvent.Unavailable -> turn
}

/** The turn once the person answered its question. Nothing runs until the backend says so with a status. */
internal fun ChatTurn.answeredWith(allow: Boolean): ChatTurn {
  val ask = asking ?: return this
  return copy(asking = null, answered = Answered(ask.title, allow), status = null)
}

/**
 * What a turn shows of its work, each thing in one place only. While the turn works, what runs now is one shimmering
 * line: the answered question's own line when the person allowed what runs (the backend's status for it has the
 * question's words), or else the status line under the answer, or "Making the answer" before anything came. Once the turn
 * is done, the steps sit in their compartment above the words, except the one the answered question already records.
 */
data class TurnProgress(
  /** The status line under the answer, or null when there is none. */
  val line: String?,
  /** The line is "Making the answer": nothing has come yet and nothing else says what runs. */
  val makingAnswer: Boolean,
  /** The answered question's line shimmers, because what it allowed is what runs now. */
  val proposalRunning: Boolean,
  /** The steps in the compartment above the words. */
  val steps: List<ChatStep>,
)

internal fun progressOf(turn: ChatTurn): TurnProgress {
  val allowed = turn.answered?.takeIf { it.allowed }?.title
  val waiting = turn.working && turn.asking == null
  val proposalRunning = waiting && allowed != null && (turn.status == null || turn.status == allowed)
  val status = turn.status?.takeIf { waiting && !proposalRunning && it != allowed }
  val making = waiting && !proposalRunning && status == null && turn.before.isEmpty() && turn.screen.piece == null && turn.after.isEmpty()
  val steps = if (turn.working) emptyList() else finishedSteps(turn.steps).filterNot { it.label == allowed && it.state == StepState.Done }
  return TurnProgress(status, making, proposalRunning, steps)
}
