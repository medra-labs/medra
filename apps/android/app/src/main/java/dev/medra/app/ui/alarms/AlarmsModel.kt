package dev.medra.app.ui.alarms

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.medra.app.alarm.ActionCatalogue
import dev.medra.app.alarm.Alarm
import dev.medra.app.alarm.AlarmAnswer
import dev.medra.app.alarm.AlarmList
import dev.medra.app.alarm.AlarmRings
import dev.medra.app.alarm.AlarmsClient
import dev.medra.app.alarm.Proposal
import dev.medra.app.alarm.SpeechReply
import dev.medra.app.alarm.SpeechVoices
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the alarm screens show: the list as the server read it, what can be added when one rings, and how the last write went. */
data class AlarmsState(
  val list: AlarmList? = null,
  val loading: Boolean = true,
  val catalogue: ActionCatalogue? = null,
  val voices: SpeechVoices? = null,
  /** The last write's words when it was not done: the server's reason, or "" when it could not be reached. */
  val failed: String? = null,
  /** The change of norms the agent proposes, waiting for Aplicar. */
  val proposal: Proposal? = null,
  val talking: Boolean = false,
) {
  fun alarm(id: String?): Alarm? = list?.alarms?.firstOrNull { it.id == id }
}

/**
 * The Despertador's alarms on the phone: one model for the list, the detail, the editor, the picker and the talk panel.
 * Every write is read back by the server ([AlarmsClient]) and the list is read again after it; the rings the phone sets
 * follow at once (AlarmRings).
 */
class AlarmsModel(private val app: Context, private val client: AlarmsClient = AlarmsClient()) : ViewModel() {
  private val _state = MutableStateFlow(AlarmsState())
  val state: StateFlow<AlarmsState> = _state

  fun load() {
    viewModelScope.launch {
      val got = runCatching { client.list() }.getOrNull()
      _state.update { it.copy(list = got ?: it.list, loading = false) }
      // The phone keeps the alarms for its fixed-time rings, and sets the rings again as the server has them now.
      got?.let { AlarmRings.keepAlarms(app, it.alarms); AlarmRings.refreshSoon(app) }
    }
  }

  fun loadCatalogue() {
    viewModelScope.launch {
      val got = runCatching { client.actions() }.getOrNull()
      val voices = runCatching { client.voices() }.getOrNull()
      _state.update { it.copy(catalogue = got ?: it.catalogue, voices = voices ?: it.voices) }
    }
  }

  private fun <T> after(answer: AlarmAnswer<T>): T? =
    when (answer) {
      is AlarmAnswer.Done -> {
        _state.update { it.copy(failed = null) }
        load()
        AlarmRings.refreshSoon(app)
        answer.value
      }
      is AlarmAnswer.Refused -> { _state.update { it.copy(failed = answer.message) }; null }
      AlarmAnswer.Unreached -> { _state.update { it.copy(failed = "") }; null }
    }

  /** Saves [alarm] (new when it has no id) and gives what the server read back, or null when it was not kept. */
  suspend fun save(alarm: Alarm): Alarm? = after(client.save(alarm))

  fun setOn(alarm: Alarm, on: Boolean) {
    // The switch reads the server back: it moves at once and goes back if the server did not keep it.
    _state.update { s -> s.copy(list = s.list?.copy(alarms = s.list.alarms.map { if (it.id == alarm.id) it.copy(on = on) else it })) }
    viewModelScope.launch { if (save(alarm.copy(on = on)) == null) load() }
  }

  suspend fun delete(id: String): Boolean = after(client.delete(id)) != null

  fun skip(alarm: Alarm, undo: Boolean) {
    viewModelScope.launch { after(client.skip(alarm.id, undo)) }
  }

  fun talk(alarm: Alarm, ask: String) {
    if (ask.isBlank()) return
    _state.update { it.copy(talking = true, proposal = null) }
    viewModelScope.launch {
      val got = client.talk(alarm.id, ask.trim())
      _state.update { it.copy(talking = false, proposal = (got as? AlarmAnswer.Done)?.value, failed = when (got) { is AlarmAnswer.Refused -> got.message; AlarmAnswer.Unreached -> ""; else -> null }) }
    }
  }

  fun dropProposal() = _state.update { it.copy(proposal = null) }

  suspend fun apply(proposal: Proposal): Boolean {
    val done = after(client.apply(proposal.alarm, proposal.id)) != null
    if (done) dropProposal()
    return done
  }

  /** "Buenos días" written now for [alarm], to hear it. */
  suspend fun trySpeech(alarm: Alarm): SpeechReply? = (client.trySpeech(alarm.id) as? AlarmAnswer.Done)?.value

  fun clearFailed() = _state.update { it.copy(failed = null) }
}
