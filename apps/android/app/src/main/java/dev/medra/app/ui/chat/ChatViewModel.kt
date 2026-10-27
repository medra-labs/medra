package dev.medra.app.ui.chat

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.medra.app.R
import dev.medra.app.data.Agent
import dev.medra.app.data.AgentsClient
import dev.medra.app.data.AttachOutcome
import dev.medra.app.data.AttachmentsClient
import dev.medra.app.data.ChatFile
import dev.medra.app.data.AssistantClient
import dev.medra.app.data.AssistantEvent
import dev.medra.app.data.AskCard
import dev.medra.app.data.CardAnswer
import dev.medra.app.phone.PhoneActor
import dev.medra.app.phone.screen.ScreenRuns
import dev.medra.app.phone.PhoneActionsApi
import dev.medra.app.phone.PhoneClaims
import dev.medra.app.phone.PhoneDoer
import dev.medra.app.phone.Attempt
import dev.medra.app.data.AskReply
import dev.medra.app.data.Connection
import dev.medra.app.data.Conversation
import dev.medra.app.data.Reach
import dev.medra.app.ui.connection.reasonText
import dev.medra.app.data.ConversationStore
import dev.medra.app.data.ChatCard
import dev.medra.app.data.Reminder
import dev.medra.app.reminders.Reminders
import dev.medra.app.questions.QuestionHooks
import dev.medra.app.questions.QuestionWatch
import dev.medra.app.data.MedraApp
import dev.medra.app.data.MedraAppsClient
import dev.medra.app.data.StoredTurn
import dev.medra.app.data.OpenUiMapper
import dev.medra.app.data.OpenUiScreen
import dev.medra.app.data.OpenUiSessions
import dev.medra.app.data.ReplySplit
import dev.medra.app.data.Turn
import dev.medra.app.settings.AssistantSettings
import dev.openui.lang.Library
import dev.openui.lang.Session
import dev.medra.app.learning.AnswerWatch
import dev.medra.app.learning.Collectors
import dev.medra.app.learning.Reading
import dev.medra.app.learning.ReadingEvent
import dev.medra.app.learning.ReadingSeen
import dev.medra.app.learning.askedIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import dev.medra.app.GeneratedPage
import dev.medra.app.data.PageAsk
import dev.medra.app.data.PagesClient
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import dev.medra.app.data.Start
import dev.medra.app.ui.apps.AppChange
import dev.medra.app.ui.apps.AppChanges
import dev.medra.app.data.Example
import dev.medra.app.data.Held
import dev.medra.app.data.Stale
import dev.medra.app.data.steadyScreen
import dev.medra.app.data.whileHeld
import dev.medra.app.data.LineChange
import dev.medra.app.data.MemoryClient
import dev.medra.app.data.NoteResult
import dev.medra.app.settings.RemovalKind
import dev.medra.app.ui.actions.Removals
import dev.medra.app.ui.actions.removalPlan

/** One exchange: what the person said and the screen the assistant is writing for it. */
data class ChatTurn(
  val said: String,
  /** The words before the screen, the screen, and the words after it. */
  val before: String = "",
  val screen: OpenUiScreen = OpenUiScreen(null, emptyList()),
  val after: String = "",
  val text: String = "",
  /** What the assistant is doing while it works, until words or a screen arrive. */
  val status: String? = null,
  /** A question to the person that the turn waits on. */
  val asking: AssistantEvent.Ask? = null,
  val working: Boolean = true,
  val failure: String? = null,
  /** Whether the failure was the connection or an answer that never came, so sending the message again can help. */
  val retry: Boolean = false,
  /** What the assistant did on the way, one step per status line it sent. */
  val steps: List<ChatStep> = emptyList(),
  /** The calls the agent made, each with its own line (`step` events), shown before the first words ([callsShown]). */
  val calls: List<ToolCall> = emptyList(),
  /** The question the person answered, kept as a quiet line. */
  val answered: Answered? = null,
  /** What the assistant offers at the end of its answer. */
  val offers: List<ChatOffer> = emptyList(),
  /** Apps the agent made or changed in this turn, each a card that opens the app. */
  val apps: List<ChatApp> = emptyList(),
  /** What the person chose in the turn's screen, by group (ui/render/Choices.kt): the chosen one shows it, the others step back. */
  val chosen: Map<String, String> = emptyMap(),
  /** What else the agent did in this turn (a note written, a reminder set, a search), each a card. */
  val cards: List<ChatCard> = emptyList(),
  /** The answer arrived whole in this session. A stopped, failed or stored turn is not complete. */
  val complete: Boolean = false,
  /** Sent, and not in the server's log yet: its message event takes it over instead of adding another turn. */
  val pending: Boolean = false,
  /** The cards a tool put to the person in this turn (a question card, a plan), in order, with their answers once given. */
  val exchanges: List<Exchange> = emptyList(),
  /**
   * What the person wrote while the turn worked, in order, as the log has it. A line an agent read is a small line under
   * their message; one still waiting shows above the bar until it is read, and goes as the next message if it never is.
   */
  val steers: List<SteerLine> = emptyList(),
  /** Directions the working agent offers to steer it with a tap. They go once the turn is done. */
  val nudges: List<String> = emptyList(),
  /** Pages the person opened from this turn's screen, each a quiet line under the answer that opens it again. */
  val opened: List<OpenedPage> = emptyList(),
  /** What showed when the server began the answer again (data/Held.kt): it stays until the new text replaces it. */
  val held: Held? = null,
  /** Why the agent's run on the phone screen stopped before it ended, when it did (phone/screen/ScreenRun.kt). */
  val screenStop: AssistantEvent.ScreenStop? = null,
  /** Which of what shows is still held, and so marked as being fixed while the turn works. */
  val stale: Stale = Stale(),
)

/** The turn once it stops working: the step still running is over, or failed when the turn did. */
internal fun ChatTurn.settled(failed: Boolean = false): ChatTurn =
  copy(working = false, status = null, asking = null, steps = stepsSettled(steps, failed), exchanges = exchangesSettled(exchanges), nudges = emptyList())

/** What the model is given of the conversation so far: only exchanges that were answered. */
internal fun historyOf(turns: List<ChatTurn>): List<Turn> = turns.filter { it.text.isNotEmpty() }.flatMap { listOf(Turn("user", it.said), Turn("assistant", it.text)) }

/** An app as the server's list has it, for the log: what a card that opens it needs. */
internal fun appRow(app: MedraApp): JsonObject = JsonObject(
  mapOf(
    "id" to JsonPrimitive(app.id),
    "name" to JsonPrimitive(app.name),
    "icon" to JsonPrimitive(app.icon),
    "template" to JsonPrimitive(app.template),
    "template_name" to JsonPrimitive(app.templateName),
    "template_kind" to JsonPrimitive(app.templateKind),
    "state" to JsonPrimitive(if (app.paused) "paused" else "active"),
  ),
)

/** Conversations are written one after another, in the order they were kept, and outside any screen's life. */
private val writes = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

class ChatViewModel(
  private val context: Context,
  /** The conversation to continue, or null to start a new one. */
  conversationId: String? = null,
  /** The agent of a new conversation. A saved one keeps its own. */
  agent: String? = null,
  private val store: ConversationStore = ConversationStore(context),
  private val client: AssistantClient = AssistantClient(),
  private val agents: AgentsClient = AgentsClient(),
  private val apps: MedraAppsClient = MedraAppsClient(),
  /** A message to send as soon as the conversation opens, and the screen it is about, which the model is shown first. */
  private val opening: String? = null,
  private val about: String? = null,
  private val connection: Connection = Connection.shared(),
  /** Where an app made or changed in the conversation is told, so the home and its lists follow at once. */
  private val tell: (AppChange) -> Unit = AppChanges::tell,
  /** Where an app's reminder is set on the phone (its alarm), when an agent set or moved it. */
  private val remind: (String, Reminder?) -> Unit = { app, reminder -> Reminders.sync(context, app, reminder) },
  /** Where a working run is watched for questions while the person is elsewhere, and told what is on screen. */
  private val questions: QuestionHooks = QuestionWatch,
  /** The app a new conversation is opened from (Medra inside an app) and its name. A saved one keeps its own. */
  app: String? = null,
  appName: String? = null,
  /** A new conversation that keeps nothing (docs/DECISIONS.md, "Incognito conversations"). */
  incognito: Boolean = false,
  /** What was asked and answered before the conversation, outside it (a glance at a selection): the model is shown it first. */
  private val prior: Pair<String, String>? = null,
  /** Where an undoable change a tool made is offered with Undo (ui/actions/Removals.kt). */
  private val removals: Removals = Removals.shared,
  /** Reads and changes the person's notes, to take back a line a tool wrote. */
  private val memory: MemoryClient = MemoryClient(),
  /** Sends the files the person attaches and takes them out. */
  private val attachments: AttachmentsClient = AttachmentsClient(),
  /** Does what an agent asks the phone to do (an alarm, a map, an app opened), and says what really showed. */
  private val phone: PhoneActor = PhoneActor.of(context),
  /** The phone actions this process took on, so none is done twice whichever way it came (phone/PhoneQueue.kt). */
  private val claims: PhoneClaims = PhoneClaims.shared,
) : ViewModel() {
  /** The one way a phone action is done, here and from the queue. */
  private val doer = PhoneDoer(PhoneActionsApi.of(client), phone, claims)

  /** Phone actions that came while the conversation was not on screen, by id with their turn: done when it is again. */
  private val actLater = LinkedHashMap<String, Pair<Int, AskCard.Phone>>()
  /** What came before the first exchange: the screen the assistant made on its own, as if it had been asked for. */
  private val background: List<Turn> =
    prior?.let { listOf(Turn("user", it.first), Turn("assistant", it.second)) } ?: about?.let { listOf(Turn("user", context.getString(R.string.day_card_prompt)), Turn("assistant", "```openui-lang\n$it\n```")) }.orEmpty()

  private var id: String? = conversationId

  // --- how the person reads, for the learned form (learning/Reading.kt) ---------------------------------------------

  private val answers = AnswerWatch()
  private val readingSettings = Collectors.settings
  /** The answers and screens already told, by ref and by turn, so none is told twice. */
  private val answersTold = mutableSetOf<String>()
  private val screensTold = mutableSetOf<Int>()
  private var lastView: Map<Int, Double> = emptyMap()

  /** An incognito conversation keeps nothing, and that includes how it was read. */
  private val reads: Boolean get() = !_incognito.value

  private fun readingRef(index: Int): String? = id?.let { "$it:${index + logOffset}" }

  /**
   * What of the conversation is in view: each turn's index with how far down it shows (0 to 1). Only answers that arrived
   * whole in this session are watched, and each only until it is told.
   */
  fun inView(shown: Map<Int, Double>, now: Long = System.currentTimeMillis()) {
    lastView = shown
    if (!reads || !onScreen) return
    val turns = _turns.value
    val watched = shown.mapNotNull { (i, depth) ->
      val turn = turns.getOrNull(i)?.takeIf { it.complete && !it.working && (it.text.isNotEmpty() || it.screen.piece != null) }
      val ref = turn?.let { readingRef(i) }?.takeUnless { it in answersTold }
      ref?.let { it to depth }
    }.toMap()
    answers.view(now, watched)
  }

  /** The person used the screen of turn [index] (a tap, a choice, a page opened from it). */
  fun screenUsed(index: Int) = tellScreen(index, opened = true)

  private fun tellScreen(index: Int, opened: Boolean) {
    val turn = _turns.value.getOrNull(index) ?: return
    if (!reads || index in screensTold || turn.screen.piece == null || !turn.complete) return
    val ref = readingRef(index) ?: return
    screensTold += index
    hear(listOf(ReadingSeen(System.currentTimeMillis(), ReadingEvent.SCREEN, ref, opened = opened, device = readingSettings.readingDevice)))
  }

  /** Every answer watched, told with how far down and for how long it was read. */
  private fun endReading(now: Long = System.currentTimeMillis()) {
    if (!reads) return
    val ended = answers.endAll(now, readingSettings.readingMinSeconds)
    answersTold += ended.keys
    hear(ended.map { (ref, read) -> ReadingSeen(now, ReadingEvent.ANSWER, ref, depth = read.first, seconds = read.second, device = readingSettings.readingDevice) })
  }

  /** What the person typed that asks for the answer in another form ("más corto", "con tabla"...), about the last answer. */
  private fun heardAsked(text: String) {
    if (!reads) return
    val asked = askedIn(text, readingSettings.readingAsks)
    if (asked.isEmpty()) return
    val ref = _turns.value.indices.lastOrNull()?.let { readingRef(it) }
    val now = System.currentTimeMillis()
    hear(asked.map { ReadingSeen(now, ReadingEvent.ASKED, ref, asked = it, device = readingSettings.readingDevice) })
  }

  private fun hear(items: List<ReadingSeen>) {
    if (items.isNotEmpty()) writes.launch { runCatching { Reading.heard(context, items) } }
  }

  /** The conversation's id on the server, once it has one. */
  val conversation: String? get() = id
  private var agentId: String = agent ?: AssistantSettings().agent
  private var appId: String = app.orEmpty()
  private var appLabel: String = appName.orEmpty()
  private val _turns = MutableStateFlow<List<ChatTurn>>(emptyList())
  val turns: StateFlow<List<ChatTurn>> = _turns

  /**
   * Whether this conversation keeps nothing: the server writes no notes, marks, title or last words for it, it is never in
   * the list, and it is deleted when it closes. It can be turned on or off only before its first message.
   */
  private val _incognito = MutableStateFlow(incognito && conversationId == null)
  val incognito: StateFlow<Boolean> = _incognito

  /** A few requests an empty conversation offers to send, from what the person has (GET /examples). Empty until read. */
  private val _examples = MutableStateFlow<List<Example>>(emptyList())
  val examples: StateFlow<List<Example>> = _examples

  /** The log's number from which events were written after this phone sent the message: what came live, not from a reload. */
  private var liveFrom = Long.MAX_VALUE

  /** What the person wrote while the turn worked that the log does not show yet (docs/DECISIONS.md, "Writing while agents work"). */
  private val _outbox = MutableStateFlow<List<Queued>>(emptyList())
  private var queuedKeys = 0L

  /** What waits for an agent to read it, shown above the bar: the last turn's unread lines, then this phone's. */
  val queued: StateFlow<List<SteerLine>> = combine(_turns, _outbox) { turns, outbox -> queuedLines(turns, outbox) }
    .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

  /** The files of the conversation, each by the turn it came before ([ChatFile.at]), as they show ([filesShown]). */
  private val _files = MutableStateFlow<List<ChatFile>>(emptyList())
  private val _hidden = MutableStateFlow<Set<String>>(emptySet())
  val files: StateFlow<List<ChatFile>> = combine(_files, _hidden, _turns) { files, hidden, turns -> filesShown(files, hidden, turns.size) }
    .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

  /** Files on their way to the server, with how much of each went, or refused with the server's words. */
  private val _uploads = MutableStateFlow<List<Upload>>(emptyList())
  val uploads: StateFlow<List<Upload>> = _uploads
  private val sending = mutableListOf<Job>()
  private var uploadKeys = 0L

  /** The person's apps as last read, or null until they are (a shortcut then shows the name it was given). */
  private val _apps = MutableStateFlow<List<MedraApp>?>(null)
  val myApps: StateFlow<List<MedraApp>?> = _apps

  private val sessions = HashMap<Int, Session>()
  private var library: Library? = null
  private var running: Job? = null

  /** The header shows at once with the app's own face, and takes the agent's when the backend answers. Without a backend it still has its back arrow. */
  private val _agent = MutableStateFlow(Agent(agentId, context.getString(R.string.app_name), "sparkles", ""))
  val agent: StateFlow<Agent> = _agent

  /**
   * The conversation's title from the server (docs/DECISIONS.md, titles), or null until it has one: the header then names
   * it by the first words of its first message ([dev.medra.app.data.titleFor]). It arrives in the log, usually while the
   * answer is still being written, and a better one may replace it later.
   */
  private val _title = MutableStateFlow<String?>(null)
  val title: StateFlow<String?> = _title

  /** Who set [title]: model, fallback, app, plan or person. Empty while the server has not named the conversation. */
  private var titleBy = ""

  /** The number of the last event of the server's log the turns hold (docs/DECISIONS.md, turns run on the server). */
  private var seq: Long = 0

  /** The log is being read from its start, to draw the conversation again: its first event replaces what was kept here. */
  private var rebuilding = false

  /**
   * The turns at the start of the server's log that this screen does not show: the day card's screen, given to the server
   * as an earlier exchange with the first message. A choice names its turn as the log counts them.
   */
  private var logOffset = 0

  /** The log's number just before the last message, where its run starts; and whether that run is watched for questions. */
  private var runStart = 0L
  private var runWatched = false

  /** Whether the conversation is on screen now, so a question it waits on needs no notification. */
  private var onScreen = false

  /** The screen is in front ([visible]) or no longer is. */
  /** Turns incognito on or off, before the first message only. True when it changed. */
  fun setIncognito(on: Boolean): Boolean {
    if (_turns.value.isNotEmpty() || id != null) return false
    _incognito.value = on
    return true
  }

  /** Whether incognito can still be turned on or off: the conversation has not started. */
  fun canChangeIncognito(): Boolean = _turns.value.isEmpty() && id == null

  fun onScreen(visible: Boolean) {
    onScreen = visible
    // Reading time counts only while the conversation is on screen.
    if (visible) inView(lastView) else answers.pause(System.currentTimeMillis())
    id?.let { questions.showing(it, visible) }
    if (visible && actLater.isNotEmpty()) {
      val waiting = actLater.toList()
      actLater.clear()
      waiting.forEach { (id, at) -> act(at.first, id, at.second) }
    }
    // Leaving while a run works (one opened while it ran, too): a question it asks later reaches the person.
    if (!visible && _turns.value.lastOrNull()?.let { it.working && !it.pending } == true) watchRun()
  }

  /** A run of this conversation works: it is watched for questions, once per run, until it ends. */
  private fun watchRun() {
    val key = id ?: return
    if (runWatched) return
    runWatched = true
    questions.watch(key, _agent.value.name, runStart)
  }

  /** A screen being written is read again at most this often, not at every piece of text (the chat lagged on a phone). */
  private val showEveryMillis = 48L
  private val showing = HashMap<Int, Job>()

  /** The text each turn's screen was last read from, so only a text that grew from it is kept steady. */
  private val shownText = HashMap<Int, String>()

  private fun showSoon(index: Int, lib: Library) {
    if (showing[index]?.isActive == true) return
    showing[index] = viewModelScope.launch {
      delay(showEveryMillis)
      _turns.value.getOrNull(index)?.let { show(index, lib, it.text, final = false) }
    }
  }

  private fun showNow(index: Int, lib: Library, final: Boolean) {
    showing.remove(index)?.cancel()
    _turns.value.getOrNull(index)?.let { show(index, lib, it.text, final) }
  }

  /** Reads the conversation's log while a turn of it runs. Leaving the screen ends the reading, not the turn. */
  private var following: Job? = null


  init {
    viewModelScope.launch {
      // An earlier conversation comes back as the person's words and the assistant's text, and the screens are read again from the text.
      conversationId?.let { saved ->
        val conversation = withContext(Dispatchers.IO) { store.load(saved) }
        if (conversation != null) {
          agentId = conversation.agentId
          if (conversation.app.isNotEmpty()) {
            appId = conversation.app
            appLabel = conversation.appName
          }
          _agent.value = Agent(conversation.agentId, conversation.agent, conversation.icon, "")
          seq = conversation.seq
          if (conversation.titleBy.isNotEmpty()) {
            _title.value = conversation.title
            titleBy = conversation.titleBy
          }
          val lib = library()
          // A turn kept while it ran waits for its events from the log; its message, if the log has it, takes it over.
          _turns.value = conversation.turns.map { turn -> ChatTurn(turn.said, text = turn.text, working = !turn.done, pending = !turn.done, apps = turn.apps.map { it.chatApp() }, cards = turn.cards, chosen = turn.chosen) }
          conversation.turns.forEachIndexed { i, turn -> if (turn.done) show(i, lib, turn.text, final = true) }
          // Kept on the server: the conversation is drawn again from its log, so every screen, card, question and offer comes
          // back as it was, and a turn that went on (or ended) while it was closed is there too. Until the log answers, or
          // without a connection, what was kept here shows.
          if (seq > 0 || _turns.value.any { it.working }) {
            rebuilding = true
            seq = 0
            follow()
          }
        } else {
          // Only the server has it (a routine's conversation, started with nobody on the phone): drawn from its log.
          rebuilding = true
          follow()
        }
      }
      // The header shows the agent of THIS conversation. If it was let go, the saved name and icon stay.
      agents.get(agentId)?.let { _agent.value = it }
    }
    // The person's apps, so a shortcut in a screen is drawn with its app's face.
    viewModelScope.launch { readApps() }
    // A phone action of this conversation done here or from the queue: its card says what came of it at once. One done
    // after its turn ended was done later, from the queue, and says so.
    viewModelScope.launch {
      claims.results.collect { (done, result) ->
        _turns.update { list -> list.map { t -> if (t.exchanges.any { it.id == done }) t.copy(exchanges = exchangesAnswered(t.exchanges, done, CardAnswer.Phone(result), late = !t.working)) else t } }
      }
    }
    // A header read while the server was away is read again when it is back.
    viewModelScope.launch { connection.recovered.collect { agents.get(agentId)?.let { _agent.value = it } } }
    // Opened from a card: the person's words are sent at once, without waiting for the header.
    if (conversationId == null) opening?.let { send(it) }
    // A new empty conversation offers a few examples of what to ask.
    if (conversationId == null && opening == null) viewModelScope.launch { client.examples(agentId)?.let { _examples.value = it } }
  }

  /**
   * The conversation closes. An incognito one is deleted on the server, even though the screen is gone: nothing of it is
   * kept. One the server cannot be told of now is deleted at the server's next start.
   */
  override fun onCleared() {
    endReading()
    val key = id
    if (_incognito.value && key != null) writes.launch { client.forget(key) }
    super.onCleared()
  }

  /**
   * Keeps the conversation as the server's log has it up to [seq]. It is kept when a turn starts and when it ends, so a turn
   * still running is kept with nothing but its message, and its events are read again from the log when it opens.
   */
  private fun persist() {
    val key = id ?: return
    // An incognito conversation is never kept on the phone.
    if (_incognito.value) return
    // A message the server never took is not kept.
    val kept = _turns.value.filterNot { it.pending && !it.working }
    if (kept.isEmpty()) return
    val face = _agent.value
    val turns = kept.map { turn -> StoredTurn(turn.said, if (turn.working) "" else turn.text, turn.apps.map { it.stored() }, done = !turn.working, cards = turn.cards, chosen = turn.chosen) }
    val named = _title.value
    val conversation = Conversation(key, named ?: kept.first().said.take(48), System.currentTimeMillis(), face.name, face.icon, turns, agentId, seq, if (named != null) titleBy else "", appId, appLabel)
    // Kept even when the screen has just closed: the conversation must be in the list to come back to it.
    writes.launch { store.save(conversation) }
  }

  /** Whether the conversation can be named: the server must have it, so a new one can once its first message went. */
  fun canRename(): Boolean = id != null

  /**
   * The person names the conversation. The header shows the name at once; the server keeps it as theirs, so no title it
   * makes replaces it. When the server does not take it, the header goes back to the title it had and [failed] runs.
   */
  fun rename(name: String, failed: () -> Unit = {}) {
    val key = id ?: return
    val wanted = name.trim().replace(Regex("\\s+"), " ")
    if (wanted.isEmpty() || wanted == _title.value) return
    val before = _title.value to titleBy
    _title.value = wanted
    titleBy = "person"
    viewModelScope.launch {
      val kept = client.rename(key, wanted)
      if (kept != null) {
        _title.value = kept.title
        titleBy = kept.by
        persist()
      } else {
        _title.value = before.first
        titleBy = before.second
        failed()
      }
    }
  }

  /** Whether a message can be sent now: not blank, and no answer is still being written. */
  fun canSend(message: String): Boolean = message.isNotBlank() && _turns.value.none { it.working }

  /**
   * Sends the message and says whether it was taken, so the bar keeps what the person wrote when it was not. The turn runs
   * on the server; this screen shows its log as it comes.
   */
  fun send(message: String): Boolean {
    if (!canSend(message)) return false
    // The person moves on: how they read what was there is told now, and the last screen, unused, was skipped.
    endReading()
    _turns.value.indexOfLast { it.screen.piece != null && it.complete }.takeIf { it >= 0 }?.let { tellScreen(it, opened = false) }
    // A conversation the server does not have yet brings what was said before, once.
    val seed = if (seq == 0L) background + historyOf(_turns.value) else emptyList()
    if (seq == 0L) logOffset = background.size / 2
    _turns.update { it + ChatTurn(message, pending = true) }
    following?.cancel()
    following = viewModelScope.launch {
      // Leaving the screen right after sending must not lose the message: the start and keeping it are not cancelled.
      val start = withContext(NonCancellable) {
        client.start(message, id, seed, agent = agentId, app = appId.takeIf { it.isNotEmpty() }, incognito = _incognito.value).also { started ->
          if (started is Start.Ok) {
            id = started.started.conversation
            seq = maxOf(seq, started.started.after)
            liveFrom = started.started.after
            persist()
            // The run goes on if the person leaves: a question it asks then reaches them as a notification.
            runStart = started.started.after
            runWatched = false
            watchRun()
            if (onScreen) questions.showing(started.started.conversation, true)
          }
        }
      }
      when (start) {
        is Start.Ok -> readLog()
        is Start.Unavailable -> changeLast { it.settled(failed = true).copy(failure = unavailable(AssistantEvent.Unavailable(start.paused))) }
        Start.Failed -> { val why = failureWords(); changeLast { it.settled(failed = true).copy(failure = why, retry = true) } }
      }
    }
    return true
  }

  private fun follow() {
    following?.cancel()
    following = viewModelScope.launch { readLog() }
  }

  /**
   * Reads the log after [seq] until no turn here is working. A lost connection is read again from the last number seen,
   * after a growing wait; a log that ends while a turn here still works means the turn ended where this phone could not
   * see it, and it says so.
   */
  private suspend fun readLog() {
    val key = id ?: return
    var tries = 0
    while (true) {
      val lost = try {
        val lib = library()
        client.follow(key, seq).collect { apply(it.seq, it.event, lib) }
        false
      } catch (e: java.io.IOException) {
        true
      }
      if (_turns.value.none { it.working }) {
        viewModelScope.launch { sendQueued() }
        return
      }
      if (!lost) {
        changeLast { it.settled(failed = true).copy(failure = context.getString(R.string.no_answer), retry = true) }
        return
      }
      delay(minOf(1_000L shl minOf(tries++, 4), 15_000L))
    }
  }

  /** One event of the log, folded into the turns (ChatLog.after); the screen is read again from the text. */
  private fun apply(n: Long, logged: AssistantEvent, lib: Library) {
    if (rebuilding) {
      rebuilding = false
      logOffset = 0
      showing.values.forEach { it.cancel() }
      showing.clear()
      sessions.clear()
      _turns.value = emptyList()
      _files.value = emptyList()
    }
    // A choice names its turn as the log counts them; here they are counted from the first one this screen shows.
    val event = when (logged) {
      is AssistantEvent.Chose -> logged.copy(turn = logged.turn - logOffset)
      is AssistantEvent.Edited -> logged.copy(turn = logged.turn - logOffset)
      is AssistantEvent.Opened -> logged.copy(turn = logged.turn - logOffset)
      // The server writes its failures in no one's language: the person reads the phone's words for them.
      is AssistantEvent.Failed -> logged.copy(message = context.getString(turnFailedWords(logged.cause)))
      else -> logged
    }
    val before = ChatLog(_turns.value, seq, _files.value)
    val now = before.after(n, event)
    if (now === before) return
    seq = n
    _turns.value = now.turns
    _files.value = now.files
    appChangeOf(event)?.let(tell)
    val index = now.turns.lastIndex
    if (event is AssistantEvent.Message && n - 1 != runStart) {
      runStart = n - 1
      runWatched = false
    }
    if (event is AssistantEvent.Steer && event.id != null) _outbox.update { box -> box.filterNot { it.id == event.id } }
    when (event) {
      is AssistantEvent.Message -> persist()
      is AssistantEvent.Delta -> showSoon(index, lib)
      is AssistantEvent.Retry -> showNow(index, lib, final = false)
      is AssistantEvent.Done -> { showNow(index, lib, final = true); persist() }
      // A new app is one a shortcut may name later in the conversation.
      is AssistantEvent.App -> viewModelScope.launch { readApps() }
      // Something an agent asks the phone to do: done here, once the conversation is on screen.
      is AssistantEvent.Ask -> (event.card as? AskCard.Phone)?.let { act(index, event.id, it) }
      // Done or given up elsewhere (another phone, or the wait ran out): nothing is left to do here.
      is AssistantEvent.Answered -> { actLater.remove(event.id); claims.claim(event.id) }
      is AssistantEvent.Card -> {
        followCard(event.card)
        // A line a tool wrote while the person watched is offered with Undo; one read again from the log is not.
        if (n > liveFrom) offerUndo(event.card)
      }
      is AssistantEvent.Failed, AssistantEvent.Stopped -> { showNow(index, lib, final = true); persist() }
      is AssistantEvent.OfferMade, is AssistantEvent.OfferDeclined, is AssistantEvent.Chose -> persist()
      // Only in a conversation kept before answers to a tap came as new messages: the screen as the model changed it then.
      is AssistantEvent.Edited -> { show(event.turn, lib, event.text, final = true); persist() }
      is AssistantEvent.Title -> { _title.value = event.title; titleBy = event.by; persist() }
      else -> Unit
    }
    // While an agent uses an app on this phone, the notification follows the run live (never a log read again).
    if (n > liveFrom) id?.let { ScreenRuns.after(context, it, _agent.value.name, event) }
  }

  /** A tap that may answer back, while it runs: the turn, the group and the label of what was tapped (ui/render/Choices.kt). */
  private var pressed: Triple<Int, String, String>? = null

  /**
   * The person tapped [label] in [group] of the screen of turn [turn]. [act] is what the tap does; when it tells the model
   * ([interact]), what was tapped is kept as the turn's choice.
   */
  fun press(turn: Int, group: String, label: String, act: () -> Unit) {
    pressed = Triple(turn, group, label)
    try {
      act()
    } finally {
      pressed = null
    }
  }

  /**
   * What the phone does about a card besides showing it. A reminder an agent set rings on this phone, so its alarm is set
   * from the app as the server has it now: reading the log again, or an older card, never brings back an old time.
   */
  private fun followCard(card: ChatCard) {
    val reminder = card as? ChatCard.ReminderSet ?: return
    viewModelScope.launch {
      val detail = apps.get(reminder.app.id) ?: return@launch
      runCatching { remind(reminder.app.id, detail.reminder.takeUnless { detail.app.paused }) }
    }
  }

  /** A note a tool wrote in this turn: a toast says where, with Undo, which takes the line back out of the note. */
  private fun offerUndo(card: ChatCard) {
    val note = card as? ChatCard.Note ?: return
    val at = note.at ?: return
    val added = note.added ?: return
    removals.made(RemovalKind.NoteWritten, context.getString(removalPlan(RemovalKind.NoteWritten).words, note.name), added) { unwrite(note.name, at, added) }
  }

  /** Deletes line [at] of [name] when it is still the line a tool wrote ([added], as the card shows it). */
  private suspend fun unwrite(name: String, at: Int, added: String): Boolean {
    val line = memory.note(name)?.lines?.getOrNull(at) ?: return false
    if (plainLine(line) != added.trim()) return false
    return memory.change(name, LineChange.Delete(at, line)) is NoteResult.Saved
  }

  /** Keeps in the server's log what the person decided here, even if the screen closes now. */
  private fun record(type: String, data: JsonObject) {
    val key = id ?: return
    writes.launch { client.record(key, type, data) }
  }

  private fun changeLast(edit: (ChatTurn) -> ChatTurn) = _turns.update { list -> if (list.isEmpty()) list else list.dropLast(1) + edit(list.last()) }

  /**
   * The words for a message that could not be sent: the same reason the line at the top gives (no network, the server
   * not answering), found with a fresh probe; when the server is there, it simply did not answer.
   */
  private suspend fun failureWords(): String =
    when (val reach = connection.check()) {
      is Reach.Unreachable -> context.getString(reasonText(reach.reason))
      else -> context.getString(R.string.no_answer)
    }

  private fun unavailable(event: AssistantEvent.Unavailable) = context.getString(if (event.paused) R.string.agent_paused else R.string.agent_gone)

  /** Sends again the message of the last turn when it failed. */
  fun retry() {
    val last = _turns.value.lastOrNull() ?: return
    if (!last.retry || last.working) return
    _turns.update { it.dropLast(1) }
    send(last.said)
  }

  /**
   * The person stops the answer being written. The server stops the turn and its log says so; the turn keeps what
   * arrived. A turn the server never got, or a server that cannot be reached, is stopped here.
   */
  fun stop() {
    val last = _turns.value.lastOrNull() ?: return
    if (!last.working) return
    val key = id
    if (key == null || last.pending) {
      following?.cancel()
      changeLast { it.settled() }
      return
    }
    viewModelScope.launch { if (!client.stop(key)) changeLast { it.settled() } }
  }

  /** Words go on the page as they arrive, and the screen inside the fence is read again with what has come so far. */
  private fun show(index: Int, lib: Library, text: String, final: Boolean) {
    val parts = ReplySplit.of(text)
    val screen = parts.code?.let { code ->
      // A tap that asks the agent sends a new message; the screen it was on keeps its session, so its picks and ticks stay.
      val session = OpenUiSessions.open(lib, sessions[index], app = { call -> viewModelScope.launch { apps.entry(call) } }, page = { openPage(index, it) }) { interact(index, it) }
      session.push(code)
      if (final) session.end()
      sessions[index] = session
      OpenUiMapper.screen(session)
    } ?: OpenUiScreen(null, emptyList())
    // A piece that showed stays while the rest of the same text is written (data/StreamSteady.kt); after a retry what
    // showed is held until the new text replaces it, piece by piece (data/Held.kt), and the whole answer ends it.
    val grew = shownText[index]?.let { text.startsWith(it) } == true
    shownText[index] = text
    change(index) {
      val held = it.held
      if (held != null) {
        val now = whileHeld(held, parts.before, screen, parts.after, screenStarted = parts.code != null)
        it.copy(before = now.before, screen = now.screen, after = now.after, stale = now.stale)
      } else {
        it.copy(before = parts.before, screen = if (grew) steadyScreen(it.screen, screen, final) else screen, after = parts.after, held = null, stale = Stale())
      }
    }
  }

  /**
   * The person acted inside a screen of turn [index] in a way that asks the agent ([chose] is what the tap says, with its
   * context). It answers as a new message, the tap's words as the person's bubble, and the screen it came from stays as it
   * was (docs/DECISIONS.md, "Acting on a screen is never destructive"): only what was tapped takes the chosen tone, and
   * that is kept in the log so it looks the same when the conversation opens again.
   */
  fun interact(index: Int, chose: String): Boolean {
    // One at a time: a tap while an answer is being written does nothing.
    if (!canSend(chose)) return false
    if (_turns.value.getOrNull(index) == null) return false
    val picked = pressed?.takeIf { it.first == index }
    picked?.let { (turnAt, group, label) ->
      change(index) { it.copy(chosen = it.chosen + (group to label)) }
      record("chose", JsonObject(mapOf("turn" to JsonPrimitive(turnAt + logOffset), "group" to JsonPrimitive(group), "label" to JsonPrimitive(label))))
    }
    return send(chose)
  }

  private suspend fun library(): Library =
    library ?: withContext(Dispatchers.IO) { Library.parse(context.assets.open("openui/library.json").bufferedReader().use { it.readText() }) }.also { library = it }

  /** What the bar sends: a message, or, while a turn works, a line that waits for it. Decided here, on the turns as they are now. */
  fun say(text: String): Boolean {
    if (text.isBlank()) return false
    heardAsked(text)
    // A file still on its way goes first: the message waits for it, so the agent has it when it reads the message.
    val waiting = sending.filter { it.isActive }
    if (waiting.isNotEmpty()) {
      viewModelScope.launch {
        waiting.forEach { it.join() }
        if (_turns.value.any { it.working }) queue(text) else send(text)
      }
      return true
    }
    return if (_turns.value.any { it.working }) queue(text) else send(text)
  }

  /**
   * The person picked a file to attach. It goes to the server at once: to this conversation, or, before the first message,
   * to a new one the server names, which the message then joins (in incognito when the conversation is). While it goes
   * a chip shows how much went; a refusal (too big, a kind the server does not read, too many) stays in its place with
   * the server's words until the person closes it.
   */
  fun attach(name: String, mime: String?, size: Long?, open: () -> java.io.InputStream?) {
    val key = ++uploadKeys
    _uploads.update { it + Upload(key, name, fileKind(name, mime), progress = if (size != null && size > 0) 0f else null) }
    val job = viewModelScope.launch {
      val body = withContext(Dispatchers.IO) { runCatching { open() }.getOrNull() }
      val outcome = if (body == null) AttachOutcome.Refused(0, null) else {
        attachments.attach(id, name, mime, size, body, language(), incognito = _incognito.value) { share ->
          _uploads.update { list -> list.map { if (it.key == key) it.copy(progress = share) else it } }
        }
      }
      when (outcome) {
        is AttachOutcome.Kept -> {
          if (id == null) id = outcome.conversation
          _files.value = filesWith(_files.value, AssistantEvent.Attachment(outcome.file), _turns.value.size)
          _uploads.update { list -> list.filterNot { it.key == key } }
        }
        is AttachOutcome.Refused -> _uploads.update { list -> list.map { if (it.key == key) it.copy(error = outcome.message ?: context.getString(R.string.attach_failed)) else it } }
        AttachOutcome.Unreachable -> { val why = failureWords(); _uploads.update { list -> list.map { if (it.key == key) it.copy(error = why) else it } } }
      }
    }
    sending += job
    job.invokeOnCompletion { sending.remove(job) }
  }

  /** The person closed a refused file's chip. */
  fun dismissUpload(key: Long) = _uploads.update { list -> list.filterNot { it.key == key } }

  /**
   * The person takes a file out of the conversation. It leaves the screen at once with Undo, and the server is told when
   * Undo's time is over; from then on the agent no longer reads it. One sent with an earlier message stays in its place,
   * struck through, as the log keeps it.
   */
  fun removeFile(file: ChatFile) {
    val key = id ?: return
    val plan = removalPlan(RemovalKind.Attachment)
    removals.remove(
      RemovalKind.Attachment,
      context.getString(plan.words, file.name),
      plan.detail?.let { context.getString(it) },
      hide = { _hidden.update { it + file.id } },
      restore = { _hidden.update { it - file.id } },
      commit = {
        val ok = attachments.remove(key, file.id)
        if (ok) {
          _files.update { list -> filesWith(list, AssistantEvent.AttachmentRemoved(file.id), _turns.value.size) }
          _hidden.update { it - file.id }
        }
        ok
      },
    )
  }

  /** The language the server says its reasons in: the one the person reads the phone in. */
  private fun language(): String = context.resources.configuration.locales[0]?.language?.takeIf { it.isNotBlank() } ?: java.util.Locale.getDefault().language

  /**
   * The person wrote [text] while agents work (docs/DECISIONS.md, "Writing while agents work"), as one queues a message in
   * Claude Code: it waits above the bar and reaches whichever agent works at its next step, in the same turn. Given to the
   * server at once when a turn runs there; when the server does not take it (the turn has just ended) it stays on the
   * phone, and whatever was never read goes as the next message once the turn is over. False when there is nothing to send.
   */
  fun queue(text: String): Boolean {
    val line = text.trim()
    if (line.isEmpty()) return false
    val item = Queued(++queuedKeys, line)
    _outbox.update { it + item }
    val last = _turns.value.lastOrNull()
    val key = id
    if (key != null && last != null && last.working && !last.pending) {
      viewModelScope.launch {
        val taken = client.steer(key, line)
        if (taken != null) _outbox.update { box -> box.map { if (it.key == item.key) it.copy(id = taken) else it } }
        // Not taken: the turn ended meanwhile, and the line goes as the next message.
        if (taken == null && _turns.value.none { it.working }) sendQueued()
      }
    }
    return true
  }

  /**
   * The person tapped the waiting lines to change them: each one no agent has read is taken back and handed to the bar, in
   * order, one per line. A line an agent read meanwhile stays where it is, and [read] says so.
   */
  fun pullBack(back: (String) -> Unit, read: () -> Unit = {}) {
    viewModelScope.launch {
      val key = id
      val taken = mutableListOf<String>()
      var missed = false
      for (line in queuedLines(_turns.value, _outbox.value)) {
        val ok = line.id == null || (key != null && client.unsteer(key, line.id))
        if (ok) {
          taken += line.text
          _outbox.update { box -> box.filterNot { (line.id != null && it.id == line.id) || (line.id == null && it.id == null && it.text == line.text) } }
        } else missed = true
      }
      if (taken.isNotEmpty()) back(taken.joinToString("\n"))
      if (missed) read()
    }
  }

  /** Once nothing works: what no agent read goes as the next message, so a line written as the turn ended is never lost. */
  private fun sendQueued() {
    if (_turns.value.any { it.working }) return
    val message = nextMessage(queuedLines(_turns.value, _outbox.value)) ?: return
    _outbox.value = emptyList()
    send(message)
  }

  /** The person answered a question the assistant is waiting on: a yes or a no, kept for what the call reaches or not. */
  fun answer(index: Int, reply: AskReply) {
    val ask = _turns.value.getOrNull(index)?.asking ?: return
    change(index) { it.answeredWith(reply) }
    viewModelScope.launch { client.answer(ask.id, reply) }
  }

  /**
   * Does what an agent asked the phone to do in turn [index] ([card], waiting under [id]). Only while the conversation is on
   * screen: Android lets an app in front open another's screen, and the person sees it come up. A screen action (a read, a
   * tap) is done at once, since it acts on the app in front ([PhoneAction.needsFront]). It goes the one way every
   * phone action goes ([PhoneDoer]): taken on once, left when its time has passed, asked whether it still waits (so an
   * action read again from the log is never done twice), done, and the server told what really showed; the card says it
   * from [PhoneClaims.results].
   */
  private fun act(index: Int, id: String, card: AskCard.Phone) {
    if (claims.claimed(id)) return
    if (!onScreen && card.action.needsFront) {
      actLater[id] = index to card
      return
    }
    viewModelScope.launch {
      // Not reachable now: tried again when the screen comes back.
      if (doer.attempt(id, card.action) == Attempt.NotNow) actLater[id] = index to card
    }
  }

  /** The person answered a card ([Exchange]): it shows the answer at once, and the server's own answered event confirms it. */
  fun answerCard(index: Int, id: String, answer: CardAnswer) {
    val asked = _turns.value.getOrNull(index)?.exchanges?.firstOrNull { it.id == id } ?: return
    if (!asked.pending) return
    change(index) { it.copy(exchanges = exchangesAnswered(it.exchanges, id, answer)) }
    viewModelScope.launch { client.answer(id, answer) }
  }

  /** The person answered an offer: make it, or not now. A turned-down offer is not made again. */
  fun decideOffer(index: Int, id: String, make: Boolean) {
    val offer = _turns.value.getOrNull(index)?.offers?.firstOrNull { it.id == id } ?: return
    val app = offer.app
    if (app == null) {
      change(index) { it.copy(offers = offersAfter(it.offers, id, make)) }
      return
    }
    if (!make) {
      change(index) { it.copy(offers = offersAfter(it.offers, id, make = false)) }
      viewModelScope.launch { apps.decline(app) }
      record("offer_declined", JsonObject(mapOf("id" to JsonPrimitive(id))))
      return
    }
    if (offer.making) return
    change(index) { it.copy(offers = offersMaking(it.offers, id)) }
    viewModelScope.launch {
      val made = apps.make(app)
      change(index) { it.copy(offers = offersMade(it.offers, id, made?.app)) }
      if (made != null) {
        tell(AppChange.made(made.app))
        record("offer_made", JsonObject(mapOf("id" to JsonPrimitive(id), "app" to appRow(made.app))))
        readApps()
      }
    }
  }

  /** The person pressed a piece of an earlier screen, or an item of one that carries its own action. */
  fun tap(turn: Int, statement: String) { sessions[turn]?.let { OpenUiSessions.click(it, statement) } }

  private val _pages = MutableSharedFlow<GeneratedPage>(extraBufferCapacity = 2)

  /** Pages to open over the conversation, as the person taps things that carry `@Open` (docs/DECISIONS.md, "Tapping opens a page"). */
  val pages: SharedFlow<GeneratedPage> = _pages

  private val _notices = MutableSharedFlow<Int>(extraBufferCapacity = 2)

  /** Short notices for the person, as string resources: a page tapped while its answer is still being written. */
  val notices: SharedFlow<Int> = _notices

  /**
   * The person tapped something in the screen of turn [index] that opens a page about it. The page opens over the
   * conversation; the turn keeps a quiet line that opens it again. A tap while the answer is still being written is said,
   * not lost: the page needs the whole screen it came from.
   */
  fun openPage(index: Int, ask: PageAsk) {
    val key = id ?: return
    val turn = _turns.value.getOrNull(index) ?: return
    if (turn.working || turn.pending) {
      _notices.tryEmit(R.string.page_wait)
      return
    }
    val context = PagesClient.contextText(ask.context)
    change(index) { it.copy(opened = openedWith(it.opened, OpenedPage(ask.title, what = ask.what, context = context))) }
    _pages.tryEmit(GeneratedPage(key, index + logOffset, ask.title, ask.what, context, agent = agentId))
  }

  /** The person tapped the line of a page opened from turn [index]: it opens again from what the server kept. */
  fun reopen(index: Int, opened: OpenedPage) {
    val key = id ?: return
    _pages.tryEmit(GeneratedPage(key, index + logOffset, opened.title, opened.what, opened.context, agent = agentId, page = opened.page.takeIf { opened.what.isEmpty() }))
  }

  private suspend fun readApps() { apps.list()?.let { _apps.value = it } }

  private fun change(index: Int, edit: (ChatTurn) -> ChatTurn) = _turns.update { list -> list.mapIndexed { i, t -> if (i == index) edit(t) else t } }
}


/**
 * What an event of a conversation's log says about the person's apps: an agent made one or changed one, or an offer was made
 * into one. Null for everything else. Reading a conversation's log again tells it again, which the lists take as a reason to
 * read the apps once more and nothing else.
 */
/** A line of a note as a card shows it: without the Markdown list or heading marks before it (the server's first_line). */
internal fun plainLine(line: String): String = line.trim().trimStart('#').trim().removePrefix("- ").removePrefix("* ").trim()

internal fun appChangeOf(event: AssistantEvent): AppChange? = when (event) {
  is AssistantEvent.App -> if (event.changed) AppChange.changed(event.app.id) else AppChange.made(event.app)
  is AssistantEvent.Card -> (event.card as? ChatCard.ReminderSet)?.let { AppChange.changed(it.app.id) }
  is AssistantEvent.OfferMade -> event.app?.let { AppChange.made(it) }
  else -> null
}
