package dev.medra.app.ui.chat

import dev.medra.app.data.AskCard
import dev.medra.app.data.AskCards
import dev.medra.app.data.AskReply
import dev.medra.app.data.keptWords
import dev.medra.app.data.AssistantEvent
import dev.medra.app.data.CardAnswer
import dev.medra.app.data.PlanChoice
import dev.medra.app.data.MedraApp
import dev.medra.app.data.StoredApp
import dev.medra.app.data.ChatCards
import dev.medra.app.data.ChatFile
import dev.medra.app.data.Held
import dev.medra.app.data.Stale
import dev.medra.app.data.holdOnRetry
import dev.medra.app.phone.screen.SCREEN_STOPPED

/** An app the agent made or changed in a turn, or logged an entry in ([logged]): the conversation shows it as a card that opens it. */
data class ChatApp(val app: MedraApp, val changed: Boolean = false, val logged: Boolean = false)

/**
 * The apps of a turn after another arrives. An app shows once: a change to one made in the same turn keeps it as made, with
 * its new face, and an app that was changed and had an entry logged says it was changed.
 */
internal fun appsWith(apps: List<ChatApp>, next: ChatApp): List<ChatApp> {
  val at = apps.indexOfFirst { it.app.id == next.app.id }
  if (at < 0) return apps + next
  return apps.mapIndexed { i, it -> if (i == at) ChatApp(next.app, changed = it.changed && next.changed, logged = it.logged && next.logged) else it }
}

internal fun ChatApp.stored(): StoredApp = StoredApp(app.id, app.name, app.icon, app.templateName, changed, logged)

internal fun StoredApp.chatApp(): ChatApp = ChatApp(app(), changed, logged)

internal fun StoredApp.app(): MedraApp = MedraApp(id, name, icon, template = "", templateName = templateName)

/**
 * A turn after one event of the answer's stream: what it says, what it is doing, what it asks and what it made. The
 * screen inside the text is read by the view model, and a failure's words need the phone's state, so [AssistantEvent.Failed]
 * and [AssistantEvent.Unavailable] are left as they are here.
 */
internal fun turnAfter(turn: ChatTurn, event: AssistantEvent): ChatTurn = when (event) {
  is AssistantEvent.Delta -> turn.copy(text = turn.text + event.text)
  // What showed stays, whatever the cause, until the new text replaces it (data/Held.kt).
  is AssistantEvent.Retry -> turn.copy(text = "", held = holdOnRetry(event.cause, Held(turn.before, turn.screen, turn.after), turn.held))
  is AssistantEvent.Status -> turn.copy(status = event.text, asking = null, steps = if (event.nested) stepsAfterRunStatus(turn.steps, event.run, event.text) else stepsAfterStatus(turn.steps, event.text))
  is AssistantEvent.WorkStart -> turn.copy(steps = stepsAfterWorkStart(turn.steps, event.run, event.parent, event.helper, event.title))
  is AssistantEvent.RoleStart -> turn.copy(steps = stepsAfterRoleStart(turn.steps, event.run, event.parent, event.title))
  is AssistantEvent.WorkEnd -> turn.copy(steps = stepsAfterWorkEnd(turn.steps, event.run, event.ok, event.said, event.why))
  // A call of the turn's own agent (a log read again is told apart by its numbers, ChatLog.after; ids are the model's and may repeat). A sub-agent's calls stay in its block.
  is AssistantEvent.Step -> if (event.nested) turn else turn.copy(calls = turn.calls + ToolCall(event.id, event.tool, event.line, turn.calls.size, event.title))
  is AssistantEvent.Steer -> turn.copy(steers = turn.steers + SteerLine(event.text, event.id, read = event.id == null))
  is AssistantEvent.SteerRead -> turn.copy(steers = turn.steers.map { if (it.id in event.ids) it.copy(read = true) else it })
  is AssistantEvent.SteerRemoved -> turn.copy(steers = turn.steers.filterNot { it.id == event.id })
  // The latest offer replaces the one before; they go once the turn is done.
  is AssistantEvent.Nudges -> if (turn.working) turn.copy(nudges = event.options) else turn
  // A card is asked by a tool while it runs (the planner inside make_app), so the step that runs it goes on.
  is AssistantEvent.Ask -> if (event.card != null) {
    turn.copy(exchanges = exchangesWith(turn.exchanges, Exchange(event.id, event.card)), status = null)
  } else {
    // The backend asks a permission between two calls, so what ran before the question is over, and nothing runs while it waits.
    turn.copy(asking = event, status = null, steps = stepsSettled(turn.steps))
  }
  is AssistantEvent.Offer -> turn.copy(offers = offersWith(turn.offers, chatOffer(event.offer)))
  is AssistantEvent.App -> turn.copy(apps = appsWith(turn.apps, ChatApp(event.app, event.changed, event.logged)))
  is AssistantEvent.Card -> turn.copy(cards = ChatCards.with(turn.cards, event.card))
  is AssistantEvent.Done -> turn.settled().copy(text = event.text, complete = true, held = null, stale = Stale())
  // The words come from the phone: the view model puts them in ([AssistantEvent.Failed.message] is the server's own).
  is AssistantEvent.Failed -> turn.settled(failed = true).copy(failure = event.message, retry = true)
  is AssistantEvent.Unavailable -> turn.settled(failed = true)
  is AssistantEvent.Answered -> when {
    turn.asking?.id == event.id -> turn.answeredWith(replyOf(event))
    turn.exchanges.any { it.id == event.id } -> turn.copy(exchanges = exchangesFromServer(turn.exchanges, event), status = null)
    else -> turn
  }
  // The person's Parar (or the stop button) ends a run on the screen too: its block says it was stopped.
  AssistantEvent.Stopped -> turn.settled().let { if (it.screenStop == null && screenSteps(it).isNotEmpty()) it.copy(screenStop = AssistantEvent.ScreenStop(SCREEN_STOPPED)) else it }
  is AssistantEvent.ScreenStop -> turn.copy(screenStop = event)
  // A message starts the next turn, and a decision on an offer finds its own turn: the log's business (ChatLog).
  // Files belong to the conversation, by the turn they came before (ChatLog.files).
  is AssistantEvent.Message, is AssistantEvent.OfferMade, is AssistantEvent.OfferDeclined, is AssistantEvent.Chose, is AssistantEvent.Edited, is AssistantEvent.Title, is AssistantEvent.Opened,
  is AssistantEvent.Attachment, is AssistantEvent.AttachmentRemoved -> turn
}

/**
 * A call the agent made before its first words: its id, the tool, what it did in the person's words, its place among the
 * turn's calls ([at]) and the tool's title, which is the status line said while it ran ("Searching your notes").
 */
data class ToolCall(val id: String, val tool: String, val line: String, val at: Int = 0, val title: String = "")

/**
 * The calls a turn shows under its status line (docs/DECISIONS.md, "Steps before the first words"): only while it works
 * and before anything of the answer showed, the latest [shown] of them, the latest last. Once words, a screen or a card
 * the person must answer arrive, none: the answer takes their place.
 */
internal fun callsShown(turn: ChatTurn, shown: Int): List<ToolCall> {
  if (!turn.working || turn.pending || turn.asking != null) return emptyList()
  if (turn.text.isNotEmpty() || turn.before.isNotEmpty() || turn.screen.piece != null || turn.after.isNotEmpty() || turn.exchanges.any { it.pending }) return emptyList()
  // The call running now is what the status line says: it joins the list once it is over.
  val calls = turn.calls.let { all -> if (turn.status != null && all.lastOrNull()?.title == turn.status) all.dropLast(1) else all }
  return calls.takeLast(shown.coerceAtLeast(0))
}

/**
 * A page the person opened from a turn's screen (docs/DECISIONS.md, "Tapping opens a page"): the quiet line under the
 * answer that opens it again. [page] is its id once the server named it; until then [what] and [context] ask for it again,
 * which the server answers from the same page it kept.
 */
data class OpenedPage(val title: String, val page: String? = null, val what: String = "", val context: String? = null)

/** The pages of a turn after one more was opened: one line per title, and the server's id fills in the one opened here. */
internal fun openedWith(pages: List<OpenedPage>, next: OpenedPage): List<OpenedPage> {
  val at = pages.indexOfFirst { it.title == next.title }
  if (at < 0) return pages + next
  return pages.mapIndexed { i, p -> if (i == at) p.copy(page = next.page ?: p.page, what = p.what.ifEmpty { next.what }, context = p.context ?: next.context) else p }
}

/**
 * The turns of a conversation as the server's log has them, up to its event number [seq], and the files attached to it,
 * each with the turn it came before ([ChatFile.at]).
 */
data class ChatLog(val turns: List<ChatTurn> = emptyList(), val seq: Long = 0, val files: List<ChatFile> = emptyList())

/**
 * The files after one more arrived ([ChatFile.at] is the turn it goes with) or was taken out ([turns] is how many turns
 * there are, so one still waiting for its message is told apart). A file shows once, where
 * it was first told: the phone that sent it adds it from the upload's answer, and the log tells it again later.
 */
internal fun filesWith(files: List<ChatFile>, event: AssistantEvent, turns: Int): List<ChatFile> = when (event) {
  is AssistantEvent.Attachment -> if (files.any { it.id == event.file.id }) files else files + event.file.copy(at = turns)
  // One taken out before its message went is simply gone; one sent with a message stays there, struck through.
  is AssistantEvent.AttachmentRemoved -> files.mapNotNull { if (it.id != event.id) it else if (it.at >= turns) null else it.copy(removed = true) }
  else -> files
}

/**
 * The conversation after the log's event number [seq]. An event already seen (a number not past [ChatLog.seq]) changes
 * nothing, so reading the log again from an earlier point never shows a status or a word twice. A message starts a turn,
 * or takes over the one the phone added when it was sent; anything else belongs to the last turn.
 */
internal fun ChatLog.after(seq: Long, event: AssistantEvent): ChatLog {
  if (seq <= this.seq) return this
  if (event is AssistantEvent.Attachment || event is AssistantEvent.AttachmentRemoved) return copy(seq = seq, files = filesWith(files, event, turns.size))
  val last = turns.lastOrNull()
  val next = when {
    event is AssistantEvent.Message ->
      if (last != null && last.pending && last.said == event.text) turns.dropLast(1) + last.copy(pending = false) else turns + ChatTurn(event.text)
    // What the person decided about an offer belongs to the turn that offered it, which may be an earlier one.
    event is AssistantEvent.OfferMade -> turns.map { t -> if (t.offers.any { it.id == event.id }) t.copy(offers = if (event.app != null) offersMade(t.offers, event.id, event.app) else offersAfter(t.offers, event.id, make = true)) else t }
    event is AssistantEvent.OfferDeclined -> turns.map { t -> if (t.offers.any { it.id == event.id }) t.copy(offers = offersAfter(t.offers, event.id, make = false)) else t }
    // What the person chose in a screen belongs to the turn of that screen, and so does a screen an older log says the model changed in place.
    event is AssistantEvent.Chose -> turns.mapIndexed { i, t -> if (i == event.turn) t.copy(chosen = t.chosen + (event.group to event.label)) else t }
    event is AssistantEvent.Edited -> turns.mapIndexed { i, t -> if (i == event.turn) t.copy(text = event.text) else t }
    // A page opened from a screen belongs to the turn of that screen: a quiet line under its answer.
    event is AssistantEvent.Opened -> turns.mapIndexed { i, t -> if (i == event.turn) t.copy(opened = openedWith(t.opened, OpenedPage(event.title, event.page))) else t }
    // The conversation's title belongs to no turn: the header takes it (ChatViewModel.title).
    event is AssistantEvent.Title -> turns
    // A phone action done later from the queue is answered after its turn: the answer finds the card it belongs to.
    event is AssistantEvent.Answered && last != null && last.exchanges.none { it.id == event.id } && turns.any { t -> t.exchanges.any { it.id == event.id } } ->
      turns.map { t -> if (t.exchanges.any { it.id == event.id }) t.copy(exchanges = exchangesFromServer(t.exchanges, event)) else t }
    last == null -> turns
    else -> turns.dropLast(1) + turnAfter(last, event)
  }
  return ChatLog(next, seq, files)
}

/** The turn once the person answered its question. Nothing runs until the backend says so with a status. */
internal fun ChatTurn.answeredWith(reply: AskReply): ChatTurn {
  val ask = asking ?: return this
  return copy(asking = null, answered = Answered(ask.title, reply.allow, keptWords(ask, reply)), status = null)
}

/** The answer the server's `answered` event says was given: a yes or a no, kept or not. */
internal fun replyOf(event: AssistantEvent.Answered): AskReply = when {
  event.allow && event.always -> AskReply.Always
  event.allow -> AskReply.Once
  event.never -> AskReply.Never
  else -> AskReply.No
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
  /**
   * The blocks of the other agents that worked in the turn, in order: each with its avatar, its name and what it is doing
   * or said. They show while the turn works too, and the one working says what runs in place of the status line.
   */
  val helpers: List<ChatStep> = emptyList(),
  /** Before the first words, the calls already over, under the status line ([callsShown]). */
  val calls: List<ToolCall> = emptyList(),
  /**
   * The steps of an app being made, while it is made and nothing waits for the person: they say what runs in place of
   * the status line. Null when no app is being made, or when a question or a plan waits, which is what runs then.
   */
  val build: List<ChatStep>? = null,
  /** The permission line (asked, or answered) shows: an allowed action that a phone action's card shows is not said twice. */
  val proposal: Boolean = false,
  /** The cards of what tools did, as they show: every web search of the turn in one card, where the first one was. */
  val cards: List<ShownCard> = emptyList(),
)

/**
 * The one place that decides where each thing of a turn's work shows, for every kind of event the turn has folded in
 * (status lines, calls, agents' blocks, an app's roles, questions, plans, permissions, phone actions, cards): the same
 * step or line never shows in two places or twice in a row, and a line that only said the agent was between two steps
 * ([ChatSettings.passingLines]) is never kept as a step.
 */
internal fun progressOf(turn: ChatTurn, settings: ChatSettings = ChatSettings()): TurnProgress {
  val allowed = turn.answered?.takeIf { it.allowed }?.title
  val waitingOnCard = turn.exchanges.any { it.pending }
  val waiting = turn.working && turn.asking == null && !waitingOnCard
  val proposalRunning = waiting && allowed != null && (turn.status == null || turn.status == allowed)
  // While another agent works, its block says what runs: the line under the answer would say it twice.
  val inBlock = speaking(turn.steps) != null
  // While an app is made its steps say what runs, unless a question or a plan waits for the person: then the card does.
  val making = if (waiting) makingStep(turn.steps) else null
  val build = making?.let { stepsShown(it.children, settings.passingLines) }?.takeIf { it.isNotEmpty() }
  val status = turn.status?.takeIf { waiting && !proposalRunning && it != allowed && !inBlock && build == null }
  val makingAnswer = waiting && !proposalRunning && !inBlock && build == null && status == null && turn.exchanges.isEmpty() && turn.before.isEmpty() && turn.screen.piece == null && turn.after.isEmpty()
  val own = turn.steps.filterNot { (it.label == allowed && it.state == StepState.Done) || it.helper != null }
  val steps = if (turn.working) emptyList() else finishedSteps(stepsShown(stepsWithCalls(own, turn.calls), settings.passingLines))
  val helpers = stepsShown(turn.steps.filter { it.helper != null }, settings.passingLines)
  val calls = if (build != null) emptyList() else callsShown(turn, settings.callsShown)
  return TurnProgress(status, makingAnswer, proposalRunning, steps, helpers, calls, build, proposalShown(turn), cardsShown(turn.cards))
}

/**
 * Whether the permission line shows. A question waiting is always there; once answered it stays as a quiet line, unless
 * what it allowed was a phone action whose own card says it ("Poner una alarma a las 20:21" under "Medra quiere poner una
 * alarma a las 20:21"): one action, one card.
 */
internal fun proposalShown(turn: ChatTurn): Boolean {
  if (turn.asking != null) return true
  val answered = turn.answered ?: return false
  if (!answered.allowed) return true
  val title = answered.title.lowercase()
  return turn.exchanges.none { e -> (e.card as? AskCard.Phone)?.action?.title?.lowercase()?.takeIf { it.isNotBlank() }?.let { title.endsWith(it) } == true }
}

/** A card of what a tool did as it shows: one card, or the turn's web searches together. */
sealed interface ShownCard {
  data class One(val card: dev.medra.app.data.ChatCard) : ShownCard
  data class Searches(val searches: List<dev.medra.app.data.ChatCard.Search>) : ShownCard
}

/** The cards as they show: two or more web searches are one card, where the first was, that opens to each search. */
internal fun cardsShown(cards: List<dev.medra.app.data.ChatCard>): List<ShownCard> {
  val searches = cards.filterIsInstance<dev.medra.app.data.ChatCard.Search>()
  if (searches.size < 2) return cards.map { ShownCard.One(it) }
  val first = cards.indexOfFirst { it is dev.medra.app.data.ChatCard.Search }
  return cards.mapIndexedNotNull { i, card ->
    when {
      i == first -> ShownCard.Searches(searches)
      card is dev.medra.app.data.ChatCard.Search -> null
      else -> ShownCard.One(card)
    }
  }
}

/**
 * A card a tool put to the person in a turn (services/src/medra/harness/asking.py): a question card or a plan, and what
 * they answered. [unanswered] is a card whose wait ended with no answer (the time ran out, or the turn was stopped).
 */
data class Exchange(
  val id: String,
  val card: AskCard,
  val answer: CardAnswer? = null,
  val unanswered: Boolean = false,
  /** A phone action the phone did later, from the server's queue, after its turn had moved on. */
  val late: Boolean = false,
  /** A phone action whose time passed before the phone could do it: the server dropped it. */
  val expired: Boolean = false,
) {
  /** It waits for the person now. */
  val pending: Boolean get() = answer == null && !unanswered
}

/** The cards after another is asked. The log may be read again, so a card already there is not added twice. */
internal fun exchangesWith(exchanges: List<Exchange>, next: Exchange): List<Exchange> = if (exchanges.any { it.id == next.id }) exchanges else exchanges + next

/** The cards once the person answered [id] on this phone. */
internal fun exchangesAnswered(exchanges: List<Exchange>, id: String, answer: CardAnswer, late: Boolean = false): List<Exchange> =
  exchanges.map { if (it.id == id) it.copy(answer = answer, unanswered = false, late = it.late || late, expired = false) else it }

/** The cards once the server says how [event]'s card was answered: its answer, or none when the wait ran out. */
internal fun exchangesFromServer(exchanges: List<Exchange>, event: AssistantEvent.Answered): List<Exchange> =
  exchanges.map {
    if (it.id != event.id) it
    else {
      val answer = if (event.allow) AskCards.answer(it.card, event.answer) else null
      if (answer != null) it.copy(answer = answer, unanswered = false, late = it.late || event.late, expired = false)
      else it.copy(unanswered = it.answer == null, expired = it.answer == null && event.expired && event.late)
    }
  }

/** The cards once the turn stops: one that still waited will not be answered now. */
internal fun exchangesSettled(exchanges: List<Exchange>): List<Exchange> = exchanges.map { if (it.pending) it.copy(unanswered = true) else it }

/** Whether the person asked to see each step of the build: the builder's steps then show open under the plan. */
internal fun showsEachStep(turn: ChatTurn): Boolean = turn.exchanges.any { (it.answer as? CardAnswer.Plan)?.choice == PlanChoice.BuildSteps }

/** The words for a turn that failed on the server, by the cause its log gives: a restart that cut it, or anything else. */
@androidx.annotation.StringRes
fun turnFailedWords(cause: String?): Int = when (cause) {
  "interrupted" -> dev.medra.app.R.string.run_interrupted
  else -> dev.medra.app.R.string.run_failed
}
