package dev.medra.app.ui.home

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.medra.app.data.DayCard
import dev.medra.app.data.DayCardClient
import dev.medra.app.data.DayCardResult
import dev.medra.app.data.DayCardSource
import dev.medra.app.data.MorningChange
import dev.medra.app.data.MorningClient
import dev.medra.app.data.MorningSource
import dev.medra.app.data.MorningState
import dev.medra.app.data.OpenUiMapper
import dev.medra.app.data.OpenUiScreen
import dev.medra.app.data.OpenUiSessions
import dev.medra.app.settings.DayCardSettings
import dev.medra.app.widgets.WidgetSync
import dev.openui.lang.Library
import kotlinx.coroutines.Dispatchers
import dev.medra.app.data.Connection
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

enum class DayCardPhase {
  /** Nothing to show: the backend has no card, cannot be reached, or the card is off. The home leaves no trace of it. */
  Hidden,

  /** The first card of the day is being asked for. */
  Loading,
  Shown,
}

/** What the home draws of the card. */
data class DayCardState(
  val phase: DayCardPhase = DayCardPhase.Hidden,
  val card: DayCard? = null,
  val screen: OpenUiScreen? = null,
  /** A new card is being prepared; the one shown stays until it arrives. */
  val refreshing: Boolean = false,
  val refreshFailed: Boolean = false,
  /** The card just arrived, so it comes in with the wave. Cleared by [DayCardViewModel.arrived]. */
  val fresh: Boolean = false,
)

/** The person wants to talk about the card: [message] is what they say, [about] the card's screen the assistant has not seen yet. */
data class DayCardAsk(val message: String, val about: String)

/** A card's screen read, and the way a press on one of its pieces reaches the session. */
class CardScreen(val screen: OpenUiScreen, val tap: (String) -> Unit)

/** How the card was last asked for: on which day, when, and whether it worked. */
data class DayCardAttempt(val day: LocalDate, val atMillis: Long, val worked: Boolean)

/**
 * Whether the home should ask the backend for the card now. Never while it is off or an ask is in flight. The first time,
 * on a new day, or once a card has been current for [DayCardSettings.askAgainAfterMinutes] (never again that day at zero);
 * after a miss, once [DayCardSettings.retryAfterMinutes] have passed.
 */
fun dueToLoad(settings: DayCardSettings, last: DayCardAttempt?, today: LocalDate, nowMillis: Long, inFlight: Boolean): Boolean {
  if (!settings.enabled || inFlight) return false
  if (last == null || last.day != today) return true
  val wait = (if (last.worked) settings.askAgainAfterMinutes else settings.retryAfterMinutes) * 60_000L
  if (last.worked && settings.askAgainAfterMinutes <= 0) return false
  return nowMillis - last.atMillis >= wait
}

/** The card for the person when the backend answered [result], given the one on screen ([current]) and today. */
internal fun keptOnMiss(current: DayCard?, today: LocalDate): DayCard? = current?.takeIf { it.date == today.toString() }

/**
 * Loads the day card for the home: once per day, then again only after the settings' interval. It never blocks the home:
 * the apps, the dock and the Ask tray do not read it. A backend that has no card or is not there leaves the state Hidden.
 */
class DayCardViewModel(
  private val source: DayCardSource,
  val settings: DayCardSettings = DayCardSettings(),
  /** Reads the card's screen; [send] is what a button of the card says to the assistant. */
  private val read: suspend (String, (String) -> Unit) -> CardScreen,
  private val today: () -> LocalDate = LocalDate::now,
  private val now: () -> Long = System::currentTimeMillis,
  /** A new card was read: the day card widget draws it too. */
  private val onCard: suspend (DayCard, CardScreen) -> Unit = { _, _ -> },
  /** Fires when the server can be reached again. */
  recovered: Flow<Unit> = emptyFlow(),
  /** The morning summary's choice: while it is on, today's card is the summary (services/src/medra/morning.py). */
  private val morningSource: MorningSource? = null,
) : ViewModel() {
  private val _state = MutableStateFlow(DayCardState())
  val state: StateFlow<DayCardState> = _state

  private val _morning = MutableStateFlow<MorningState?>(null)
  /** The morning summary as the server has it; null until read, or when the server cannot be reached. */
  val morning: StateFlow<MorningState?> = _morning

  /** Reads the morning summary's choice again. */
  fun loadMorning() {
    val source = morningSource ?: return
    viewModelScope.launch { source.get()?.let { _morning.value = it } }
  }

  /**
   * Changes the morning summary and shows what the server read back. Turning it on or off, or moving it, changes what
   * today's card is, so the card is asked for again. False when the change did not reach the server.
   */
  suspend fun changeMorning(change: MorningChange): Boolean {
    val source = morningSource ?: return false
    val answer = source.set(change) ?: return false
    _morning.value = answer
    if (change.on != null || change.at != null) {
      last = null
      onShown()
    }
    return true
  }

  private val _asks = MutableSharedFlow<DayCardAsk>(extraBufferCapacity = 1)
  val asks: SharedFlow<DayCardAsk> = _asks

  private var last: DayCardAttempt? = null
  private var inFlight = false
  private var tap: (String) -> Unit = {}

  init {
    // A card that could not be read because the server was away is read as soon as it is back, not after the wait.
    viewModelScope.launch { recovered.collect { if (last?.worked == false) { last = null; onShown() } } }
  }

  /** The home is on screen: loads the card when it is due. */
  fun onShown() {
    loadMorning()
    if (!dueToLoad(settings, last, today(), now(), inFlight)) return
    inFlight = true
    viewModelScope.launch {
      try {
        load()
      } finally {
        inFlight = false
      }
    }
  }

  private suspend fun load() {
    val day = today()
    if (_state.value.card == null) _state.update { it.copy(phase = DayCardPhase.Loading) }
    val result = source.today()
    last = DayCardAttempt(day, now(), worked = result is DayCardResult.Card)
    when (result) {
      is DayCardResult.Card -> show(result.card, fresh = result.card.createdAt != _state.value.card?.createdAt)
      // The backend says there is none: nothing is left on the home.
      DayCardResult.Missing, DayCardResult.TooSoon -> _state.value = DayCardState()
      // It could not be reached: today's card that is already shown stays; yesterday's goes.
      DayCardResult.Unavailable -> {
        val kept = keptOnMiss(_state.value.card, day)
        if (kept == null) _state.value = DayCardState()
        else _state.update { it.copy(phase = DayCardPhase.Shown) }
      }
    }
  }

  /** The person asks for a new card. The one shown stays until it arrives; a miss leaves it and says so. */
  fun refresh() {
    val current = _state.value
    if (!settings.enabled || current.refreshing) return
    _state.update { it.copy(refreshing = true, refreshFailed = false) }
    viewModelScope.launch {
      val result = source.refresh()
      if (result is DayCardResult.Card) {
        last = DayCardAttempt(today(), now(), worked = true)
        show(result.card, fresh = true)
      } else {
        _state.update { it.copy(refreshing = false, refreshFailed = true) }
      }
    }
  }

  private suspend fun show(card: DayCard, fresh: Boolean) {
    // The card on screen is not read again when the backend sends the same one.
    val current = _state.value
    if (current.card == card && current.screen != null) {
      _state.update { it.copy(phase = DayCardPhase.Shown, refreshing = false, refreshFailed = false) }
      return
    }
    val read = read(card.screen) { say(it, card) }
    tap = read.tap
    _state.value = DayCardState(DayCardPhase.Shown, card, read.screen, fresh = fresh)
    runCatching { onCard(card, read) }
  }

  /** A piece of the card said something: that is the person's next message, in a conversation that opens for it. */
  fun say(message: String, card: DayCard? = _state.value.card) {
    card ?: return
    _asks.tryEmit(DayCardAsk(message, card.screen))
  }

  /** The person pressed a piece of the card that has a statement. */
  fun press(statement: String) = tap(statement)

  /** The card has come into view, so it is no longer new. */
  fun arrived() = _state.update { if (it.fresh) it.copy(fresh = false) else it }

  companion object {
    /** The view model the app uses: the card from the backend, read with the library in the app's assets. */
    fun create(context: Context, settings: DayCardSettings): DayCardViewModel {
      var library: Library? = null
      val read: suspend (String, (String) -> Unit) -> CardScreen = { text, send ->
        val lib = library ?: withContext(Dispatchers.IO) { Library.parse(context.assets.open("openui/library.json").bufferedReader().use { it.readText() }) }.also { library = it }
        readCard(lib, text, send)
      }
      return DayCardViewModel(DayCardClient(card = settings), settings, read, onCard = { card, read -> WidgetSync.pushDay(context, card, read.screen.piece) }, recovered = Connection.shared().recovered, morningSource = MorningClient())
    }

    /** Reads the card's screen once, to the end: it arrives whole. */
    fun readCard(library: Library, text: String, send: (String) -> Unit): CardScreen {
      val session = OpenUiSessions.open(library, null, send = send)
      session.push(text)
      session.end()
      return CardScreen(OpenUiMapper.screen(session)) { session.click(it) }
    }
  }
}
