package dev.medra.app.ui.chat

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.medra.app.R
import dev.medra.app.data.Agent
import dev.medra.app.data.AgentsClient
import dev.medra.app.data.AssistantClient
import dev.medra.app.data.AssistantEvent
import dev.medra.app.data.Connection
import dev.medra.app.data.Conversation
import dev.medra.app.data.Reach
import dev.medra.app.ui.connection.reasonText
import dev.medra.app.data.ConversationStore
import dev.medra.app.data.MedraApp
import dev.medra.app.data.MedraAppsClient
import dev.medra.app.data.StoredTurn
import dev.medra.app.data.OpenUiMapper
import dev.medra.app.data.OpenUiScreen
import dev.medra.app.data.OpenUiSessions
import dev.medra.app.data.ReplySplit
import dev.medra.app.data.Turn
import dev.medra.app.settings.AssistantSettings
import dev.openui.lang.Editing
import dev.openui.lang.Library
import dev.openui.lang.Session
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
  /** The question the person answered, kept as a quiet line. */
  val answered: Answered? = null,
  /** What the assistant offers at the end of its answer. */
  val offers: List<ChatOffer> = emptyList(),
  /** Apps the agent made in this turn after the person allowed it, each a line that opens the app. */
  val made: List<MedraApp> = emptyList(),
  /** The answer arrived whole in this session. A stopped, failed or stored turn is not complete. */
  val complete: Boolean = false,
)

/** The turn once it stops working: the step still running is over, or failed when the turn did. */
internal fun ChatTurn.settled(failed: Boolean = false): ChatTurn = copy(working = false, status = null, asking = null, steps = stepsSettled(steps, failed))

/** What the model is given of the conversation so far: only exchanges that were answered. */
internal fun historyOf(turns: List<ChatTurn>): List<Turn> = turns.filter { it.text.isNotEmpty() }.flatMap { listOf(Turn("user", it.said), Turn("assistant", it.text)) }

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
) : ViewModel() {
  /** What came before the first exchange: the screen the assistant made on its own, as if it had been asked for. */
  private val background: List<Turn> =
    about?.let { listOf(Turn("user", context.getString(R.string.day_card_prompt)), Turn("assistant", "```openui-lang\n$it\n```")) }.orEmpty()

  private var id: String? = conversationId
  private var agentId: String = agent ?: AssistantSettings().agent
  private val _turns = MutableStateFlow<List<ChatTurn>>(emptyList())
  val turns: StateFlow<List<ChatTurn>> = _turns

  private val sessions = HashMap<Int, Session>()
  private var library: Library? = null
  private var running: Job? = null

  /** The header shows at once with the app's own face, and takes the agent's when the backend answers. Without a backend it still has its back arrow. */
  private val _agent = MutableStateFlow(Agent(agentId, context.getString(R.string.app_name), "sparkles", ""))
  val agent: StateFlow<Agent> = _agent

  init {
    viewModelScope.launch {
      // An earlier conversation comes back as the person's words and the assistant's text, and the screens are read again from the text.
      conversationId?.let { saved ->
        val conversation = withContext(Dispatchers.IO) { store.load(saved) }
        if (conversation != null) {
          agentId = conversation.agentId
          _agent.value = Agent(conversation.agentId, conversation.agent, conversation.icon, "")
          val lib = library()
          _turns.value = conversation.turns.map { ChatTurn(it.said, text = it.text, working = false) }
          conversation.turns.forEachIndexed { i, turn -> show(i, lib, turn.text, final = true) }
        }
      }
      // The header shows the agent of THIS conversation. If it was let go, the saved name and icon stay.
      agents.get(agentId)?.let { _agent.value = it }
    }
    // A header read while the server was away is read again when it is back.
    viewModelScope.launch { connection.recovered.collect { agents.get(agentId)?.let { _agent.value = it } } }
    // Opened from a card: the person's words are sent at once, without waiting for the header.
    if (conversationId == null) opening?.let { send(it) }
  }

  /** Keeps what has been said so far. Only turns that finished are kept. */
  private fun persist() {
    val done = _turns.value.filter { !it.working && it.text.isNotEmpty() }
    if (done.isEmpty()) return
    val key = id ?: System.currentTimeMillis().toString().also { id = it }
    val face = _agent.value
    val conversation = Conversation(key, done.first().said.take(48), System.currentTimeMillis(), face.name, face.icon, done.map { StoredTurn(it.said, it.text) }, agentId)
    viewModelScope.launch(Dispatchers.IO) { store.save(conversation) }
  }

  /** Whether a message can be sent now: not blank, and no answer is still being written. */
  fun canSend(message: String): Boolean = message.isNotBlank() && _turns.value.none { it.working }

  /** Sends the message and says whether it was taken, so the bar keeps what the person wrote when it was not. */
  fun send(message: String): Boolean {
    if (!canSend(message)) return false
    val index = _turns.value.size
    val history = background + historyOf(_turns.value)
    _turns.update { it + ChatTurn(message) }
    running = viewModelScope.launch {
      val lib = library()
      var text = ""
      // The apps there were before a question, to tell which one the agent made once it is allowed.
      var before: Set<String>? = null
      client.chat(message, history, agent = agentId).collect { event ->
        when (event) {
          // The text is kept as it arrives, so stopping the answer keeps what was written.
          is AssistantEvent.Delta -> { text += event.text; show(index, lib, text, final = false); change(index) { it.copy(text = text) } }
          AssistantEvent.Retry -> { text = ""; show(index, lib, text, final = false); change(index) { it.copy(text = "") } }
          is AssistantEvent.Status -> change(index) { it.copy(status = event.text, asking = null, steps = stepsAfterStatus(it.steps, event.text)) }
          is AssistantEvent.Ask -> { change(index) { it.copy(asking = event) }; if (before == null) before = apps.list()?.map { it.id }?.toSet() }
          is AssistantEvent.Offer -> change(index) { it.copy(offers = offersWith(it.offers, chatOffer(event.offer))) }
          is AssistantEvent.Done -> {
            show(index, lib, event.text, final = true)
            change(index) { it.settled().copy(text = event.text, complete = true) }
            persist()
            // An app the person allowed the agent to make gets a line that opens it.
            val known = before
            if (known != null && _turns.value.getOrNull(index)?.answered?.allowed == true) {
              val made = newApps(known, apps.list())
              if (made.isNotEmpty()) change(index) { it.copy(made = made) }
            }
          }
          is AssistantEvent.Failed -> { val why = event.message ?: failureWords(); change(index) { it.settled(failed = true).copy(failure = why, retry = true) } }
          is AssistantEvent.Unavailable -> change(index) { it.settled(failed = true).copy(failure = unavailable(event)) }
        }
      }
      change(index) { it.copy(working = false, steps = stepsSettled(it.steps)) }
    }
    return true
  }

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
   * The person cancels the answer being written. The connection closes, and the turn keeps what arrived, or goes
   * away when nothing did. A screen that was changing stays as it was.
   */
  fun stop() {
    running?.cancel()
    running = null
    val lib = library
    val dropped = HashSet<Int>()
    _turns.value.forEachIndexed { i, turn ->
      if (!turn.working) return@forEachIndexed
      turn.asking?.let { ask -> viewModelScope.launch { client.answer(ask.id, false) } }
      if (turn.text.isEmpty()) dropped += i
      else {
        if (lib != null) show(i, lib, turn.text, final = true)
        change(i) { it.settled() }
      }
    }
    if (dropped.isNotEmpty()) _turns.update { list -> list.filterIndexed { i, _ -> i !in dropped } }
    persist()
  }

  /** Words go on the page as they arrive, and the screen inside the fence is read again with what has come so far. */
  private fun show(index: Int, lib: Library, text: String, final: Boolean) {
    val parts = ReplySplit.of(text)
    val screen = parts.code?.let { code ->
      // A button the person presses with an action tells the model, and the screen changes where it is.
      val session = OpenUiSessions.open(lib, sessions[index], app = { call -> viewModelScope.launch { apps.entry(call) } }) { interact(index, it) }
      session.push(code)
      if (final) session.end()
      sessions[index] = session
      OpenUiMapper.screen(session)
    } ?: OpenUiScreen(null, emptyList())
    change(index) { it.copy(before = parts.before, screen = screen, after = parts.after) }
  }

  /**
   * The person acted inside a screen. Nothing is written in the thread: the model is told what they chose, and
   * the screen of that turn changes where it is, once the model's patch has finished arriving.
   */
  fun interact(index: Int, chose: String) {
    if (_turns.value.any { it.working }) return
    val turn = _turns.value.getOrNull(index) ?: return
    val code = ReplySplit.of(turn.text).code ?: return
    val history = background + historyOf(_turns.value.take(index + 1))
    change(index) { it.copy(working = true, failure = null, steps = emptyList(), answered = null, complete = false) }
    running = viewModelScope.launch {
      val lib = library()
      var answer: String? = null
      client.chat("The person chose: $chose", history, edit = true, agent = agentId).collect { event ->
        when (event) {
          is AssistantEvent.Done -> answer = event.text
          is AssistantEvent.Status -> change(index) { it.copy(status = event.text, asking = null, steps = stepsAfterStatus(it.steps, event.text)) }
          is AssistantEvent.Ask -> change(index) { it.copy(asking = event) }
          is AssistantEvent.Failed -> { val why = event.message ?: failureWords(); change(index) { it.copy(failure = why) } }
          is AssistantEvent.Unavailable -> change(index) { it.copy(failure = unavailable(event)) }
          else -> Unit
        }
      }
      answer?.let { reply ->
        val patch = ReplySplit.of(reply)
        val now = _turns.value[index]
        val merged = patch.code?.let { Editing.merge(code, it, lib) } ?: code
        val text = listOf(patch.before.ifEmpty { now.before }, "```openui-lang\n$merged\n```", patch.after.ifEmpty { now.after }).filter { it.isNotEmpty() }.joinToString("\n\n")
        show(index, lib, text, final = true)
        change(index) { it.copy(text = text, complete = true) }
      }
      change(index) { it.copy(working = false, steps = stepsSettled(it.steps)) }
      persist()
    }
  }

  private suspend fun library(): Library =
    library ?: withContext(Dispatchers.IO) { Library.parse(context.assets.open("openui/library.json").bufferedReader().use { it.readText() }) }.also { library = it }

  /** The person answered a question the assistant is waiting on. */
  fun answer(index: Int, allow: Boolean) {
    val ask = _turns.value.getOrNull(index)?.asking ?: return
    change(index) { it.copy(asking = null, answered = Answered(ask.title, allow), status = if (allow) it.status else null) }
    viewModelScope.launch { client.answer(ask.id, allow) }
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
      return
    }
    if (offer.making) return
    change(index) { it.copy(offers = offersMaking(it.offers, id)) }
    viewModelScope.launch {
      val made = apps.make(app)
      change(index) { it.copy(offers = offersMade(it.offers, id, made?.app)) }
    }
  }

  /** The person pressed a piece of an earlier screen. */
  fun tap(turn: Int, statement: String) { sessions[turn]?.click(statement) }

  private fun change(index: Int, edit: (ChatTurn) -> ChatTurn) = _turns.update { list -> list.mapIndexed { i, t -> if (i == index) edit(t) else t } }
}

/** The apps in [now] that were not in [before]: what the agent made during the turn. Nothing when the list could not be read. */
internal fun newApps(before: Set<String>, now: List<MedraApp>?): List<MedraApp> = now.orEmpty().filter { it.id !in before }
