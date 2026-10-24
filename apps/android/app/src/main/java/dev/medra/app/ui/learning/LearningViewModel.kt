package dev.medra.app.ui.learning

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.medra.app.data.About
import dev.medra.app.data.Fact
import dev.medra.app.data.KnownItem
import dev.medra.app.data.KnownSection
import dev.medra.app.data.Learning
import dev.medra.app.data.LearningApi
import dev.medra.app.data.AddOffer
import dev.medra.app.data.SignalsState
import dev.medra.app.learning.PhonePermission
import dev.medra.app.learning.SignalKind
import dev.medra.app.learning.missing
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the offers and "Lo que sé de ti" show. Each part is null until the server answered, and when it could not be reached. */
data class LearningState(
  val offers: List<AddOffer>? = null,
  val learning: Learning? = null,
  /** Everything Medra knows, by section (`GET /memory/about`). Null when the server has no such view: the facts alone show. */
  val about: About? = null,
  val signals: SignalsState? = null,
  val loading: Boolean = true,
  /** The last change did not reach the server or was not taken: nothing changed. */
  val failed: Boolean = false,
  /** What Android did not grant when the person last tried to turn something on, by the server's names. */
  val missing: List<String> = emptyList(),
  /** Facts and kinds forgotten on screen while their Undo waits: hidden, not gone yet. */
  val hiddenFacts: Set<String> = emptySet(),
  val hiddenKinds: Set<String> = emptySet(),
  /** Items of the view taken away on screen while their Undo waits, by [KnownItem.key]. */
  val hiddenItems: Set<String> = emptySet(),
) {
  /** The view's sections on screen, without what waits for its Undo (a whole fact kind forgotten included). */
  val known: List<KnownSection>
    get() = about?.sections.orEmpty().map { s -> s.copy(items = s.items.filterNot { it.key in hiddenItems || (it.kind == Known.FACT && it.state != Known.INVALIDATED && (it.says("fact") ?: "") in hiddenKinds) }) }

  /** Nothing known to show: no item in any section (or no fact, without the view) and no kind forgotten. */
  val nothingKnown: Boolean
    get() = learning?.forgottenKinds.orEmpty().isEmpty() && if (about != null) known.all { it.items.isEmpty() } else facts.isEmpty()

  /** The facts on screen: the server's, without the ones whose forgetting waits for its Undo. */
  val facts: List<Fact> get() = learning?.facts.orEmpty().filterNot { it.id in hiddenFacts || it.kind in hiddenKinds }
}

/** The kinds of fact, in the server's order (services/src/medra/learning/facts.py, FACT_KINDS), with their learner. */
val FACT_KINDS: List<Pair<String, String>> = listOf("sleep" to "sleep", "routine" to "routines", "app" to "apps", "day" to "day")

/** The signals a learner reads, by name (services/src/medra/learning/consolidate.py, LEARNER_SIGNALS). */
fun learnerSignals(name: String, learning: Learning?): List<SignalKind> =
  learning?.learners?.firstOrNull { it.name == name }?.signals.orEmpty().mapNotNull { SignalKind.of(it) }

/**
 * Turning something on, for every kind of thing that can be turned on (an offer, a signal's switch, a learner's switch):
 * the phone permissions it needs, and the call to the server once Android granted them. [needs] are the server's names.
 */
data class TurnOn(val needs: List<String>, val call: suspend () -> Boolean)

/**
 * The offers and "Lo que sé de ti" (docs/DECISIONS.md, "Learning through permissions, on the phone"). Every switch shows what
 * the server read back, never what was asked for, and after every change the collectors are brought in line ([collectors]).
 */
class LearningViewModel(
  private val api: LearningApi,
  /** Tells the collectors what the server's signals are now; the screens pass Collectors.heard. */
  private val collectors: (SignalsState) -> Unit = {},
  /**
   * Reads the server's optional features again (features/Features.kt). A signal or a learner switched on here turns its
   * feature on, and the collectors and screens gate on the features, so they are read again with every reload.
   */
  private val features: suspend () -> Unit = {},
  /** What Android grants now. */
  private val granted: () -> Set<PhonePermission> = { emptySet() },
  /** Fires when the server can be reached again: everything is read again then, with no tap. */
  recovered: kotlinx.coroutines.flow.Flow<Unit> = kotlinx.coroutines.flow.emptyFlow(),
) : ViewModel() {
  private val _state = MutableStateFlow(LearningState())
  val state: StateFlow<LearningState> = _state

  init {
    load()
    viewModelScope.launch { recovered.collect { reload() } }
  }

  fun load() {
    viewModelScope.launch { reload() }
  }

  /** Reads everything again; it returns once the state holds what the server said. */
  private suspend fun reload() {
    kotlinx.coroutines.coroutineScope {
      val offers = async { api.offers() }
      val learning = async { api.learning() }
      val signals = async { api.signals() }
      val about = async { api.about() }
      val featuresRead = async { runCatching { features() } }
      val s = signals.await()
      featuresRead.await()
      s?.let(collectors)
      _state.update { it.copy(offers = offers.await() ?: it.offers, learning = learning.await() ?: it.learning, about = about.await() ?: it.about, signals = s ?: it.signals, loading = false) }
    }
  }

  /** What accepting [offer] needs and does. */
  fun accepting(offer: AddOffer): TurnOn = TurnOn(offer.permissions) {
    val left = api.accept(offer.id) ?: return@TurnOn false
    _state.update { it.copy(offers = left) }
    true
  }

  /** What turning [kind] on needs and does. */
  fun signalOn(kind: SignalKind): TurnOn = TurnOn(listOf(kind.permission.id)) { api.setSignal(kind.id, true)?.on == true }

  /** What turning a learner on needs and does: its signals and itself, as its offer does (`learn.<name>`). */
  fun learnerOn(name: String): TurnOn = TurnOn(learnerSignals(name, _state.value.learning).map { it.permission.id }) { api.accept("learn.$name") != null }

  /**
   * Does [turn] once Android granted what it needs ([missingNow] says what it still lacks). Nothing reaches the server while
   * a permission is missing; the screen says which.
   */
  fun finish(turn: TurnOn): kotlinx.coroutines.Deferred<Boolean> = viewModelScope.async {
    val left = missing(turn.needs, granted()).map { it.id }
    if (left.isNotEmpty()) {
      _state.update { it.copy(missing = left, failed = false) }
      return@async false
    }
    val ok = runCatching { turn.call() }.getOrDefault(false)
    _state.update { it.copy(missing = emptyList(), failed = !ok) }
    load()
    ok
  }

  fun dismiss(offer: AddOffer) {
    viewModelScope.launch {
      val left = api.dismiss(offer.id)
      _state.update { if (left != null) it.copy(offers = left, failed = false) else it.copy(failed = true) }
    }
  }

  /**
   * Turns [kind] off. [delete] is the person's answer to whether what was kept goes too (null when a remembered answer
   * decides, [SignalOff.of]), and [remember] keeps that answer for next time.
   */
  fun signalOff(kind: SignalKind, delete: Boolean? = null, remember: Boolean = false) {
    viewModelScope.launch {
      val row = api.signalOff(kind.id, delete, remember && delete != null)
      _state.update { it.copy(failed = row == null || row.on || (remember && delete != null && row.deleteOnOff != delete)) }
      load()
    }
  }

  /** Forgets the remembered answer for turning [kind] off: the next time asks again. */
  fun forgetOffAnswer(kind: SignalKind) {
    viewModelScope.launch {
      val ok = api.forgetOffAnswer(kind.id)
      _state.update { it.copy(failed = !ok) }
      load()
    }
  }

  fun learnerOff(name: String) {
    viewModelScope.launch {
      val row = api.setLearner(name, false)
      _state.update { it.copy(failed = row == null || row.on) }
      load()
    }
  }

  /** The person's words for [fact]; true when the server kept them (the fact is read again). */
  suspend fun correct(fact: Fact, text: String): Boolean {
    val back = api.correct(fact.id, text.trim()) ?: return false
    _state.update { s -> s.copy(learning = s.learning?.let { l -> l.copy(facts = l.facts.map { if (it.id == back.id) back else it }) }) }
    return true
  }

  /** Hides [fact] while its Undo waits; [restore] brings it back. */
  fun hideFact(id: String) = _state.update { it.copy(hiddenFacts = it.hiddenFacts + id) }
  fun restoreFact(id: String) = _state.update { it.copy(hiddenFacts = it.hiddenFacts - id) }
  fun hideKind(kind: String) = _state.update { it.copy(hiddenKinds = it.hiddenKinds + kind) }
  fun restoreKind(kind: String) = _state.update { it.copy(hiddenKinds = it.hiddenKinds - kind) }

  /** Forgets [fact] for good, once its Undo is over. */
  suspend fun forget(id: String): Boolean = api.forget(id).also { if (it) load() }

  suspend fun forgetKind(kind: String): Boolean = api.forgetKind(kind).also { if (it) load() }

  /** A kind forgotten earlier may be learned again. */
  fun allowKind(kind: String) {
    viewModelScope.launch {
      val ok = api.allowKind(kind)
      _state.update { it.copy(failed = !ok) }
      load()
    }
  }

  /**
   * Does [action] to [item] of the view (`correct` with [text], or a place's choice by its [value], `invalidate`,
   * `restore`, `forget`, `not_place`) and reads it all again.
   * True only when what the server read back is what the person will see ([readBackShows]); otherwise the screen says it
   * did not work.
   */
  suspend fun act(item: KnownItem, action: String, text: String? = null, value: String? = null): Boolean {
    val back = runCatching { api.act(item, action, text, value) }.getOrNull()
    val ok = back != null && readBackShows(action, item.kind, text, back, value)
    reload()
    // Read again, the item shows as it is now: nothing of it waits hidden any more.
    _state.update { it.copy(failed = !ok, hiddenItems = it.hiddenItems - item.key) }
    return ok
  }

  /**
   * The person's [answer] to [item], a proposal for their notes (`accept`, with their own [text] when they edited it, or
   * `reject`), and reads it all again. True only when what the server read back is what the person will see
   * ([decisionShows]); otherwise the screen says it did not work.
   */
  suspend fun decide(item: KnownItem, answer: String, text: String? = null): Boolean {
    val back = runCatching { api.decide(item, answer, text) }.getOrNull()
    val ok = back != null && decisionShows(answer, item.says("op"), text, back)
    reload()
    _state.update { it.copy(failed = !ok, hiddenItems = it.hiddenItems - item.key) }
    return ok
  }

  fun hideItem(item: KnownItem) = _state.update { it.copy(hiddenItems = it.hiddenItems + item.key) }
  fun showItem(item: KnownItem) = _state.update { it.copy(hiddenItems = it.hiddenItems - item.key) }

  fun clearMissing() =_state.update { it.copy(missing = emptyList()) }
}

/** The adviser's id once hired: the server's `learning.adviser` template, hired under its own name. */
const val ADVISER = "adviser"
