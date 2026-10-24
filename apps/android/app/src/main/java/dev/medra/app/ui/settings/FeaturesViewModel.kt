package dev.medra.app.ui.settings

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.medra.app.R
import dev.medra.app.data.FeatureRow
import dev.medra.app.data.FeaturesClient
import dev.medra.app.data.ServerSetting
import dev.medra.app.data.ServerSettingsClient
import dev.medra.app.data.SettingChange
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive

/** The groups of the optional features screen, in order, with their heading. */
enum class FeatureGroup(@StringRes val title: Int) {
  Learning(R.string.features_group_learning),
  Memory(R.string.features_group_memory),
  Agents(R.string.features_group_agents),
  Outside(R.string.features_group_outside),
  Other(R.string.features_group_other),
}

/** The group a feature is listed under, by the first part of its id; one the phone does not know goes under Other. */
fun featureGroup(id: String): FeatureGroup = when (id.substringBefore('.')) {
  "learning", "signal", "learner", "alarm_clock" -> FeatureGroup.Learning
  "memory", "form", "sycophancy" -> FeatureGroup.Memory
  "morning", "offers", "routines", "notify", "day_card", "router", "gate" -> FeatureGroup.Agents
  "connectors", "capabilities" -> FeatureGroup.Outside
  else -> FeatureGroup.Other
}

/** The features by group, in the groups' order and the server's order inside each; empty groups are left out. */
fun groupedFeatures(rows: List<FeatureRow>): List<Pair<FeatureGroup, List<FeatureRow>>> =
  FeatureGroup.entries.mapNotNull { g -> rows.filter { featureGroup(it.id) == g }.takeIf { it.isNotEmpty() }?.let { g to it } }

/** A feature's name: the title of the first setting that turns it on, or its id in words. */
fun FeatureRow.shown(): String = settings.firstOrNull()?.title?.takeIf { it.isNotBlank() } ?: settingWords(id)

/** The settings of a feature that change here with a switch; the rest open in Avanzado. */
fun FeatureRow.switches(): List<ServerSetting> = settings.filter { controlOf(it) == SettingControl.Switch }

/** Whether the listing read back after a change shows [name] as [on]. */
fun readBack(rows: List<FeatureRow>, name: String, on: Boolean): Boolean =
  rows.flatMap { it.settings }.filter { it.name == name }.let { found -> found.isNotEmpty() && found.all { isOn(it.value) == on } }

/** What reads and changes the features, so the screen can be tested without a server. */
interface FeaturesApi {
  suspend fun list(): List<FeatureRow>?

  suspend fun change(name: String, on: Boolean): SettingChange

  companion object {
    fun of(features: FeaturesClient = FeaturesClient(), settings: ServerSettingsClient = ServerSettingsClient()): FeaturesApi =
      object : FeaturesApi {
        override suspend fun list() = features.list()
        override suspend fun change(name: String, on: Boolean) = settings.change(name, JsonPrimitive(on))
      }
  }
}

/** Why a switch did not end as the person turned it: the server's words, or one of the phone's. */
data class FeatureFailure(val name: String, val message: String = "", @StringRes val words: Int = R.string.profile_not_saved)

data class FeaturesState(
  /** Null until the server answered, and when it could not be reached. */
  val rows: List<FeatureRow>? = null,
  val loading: Boolean = true,
  /** The setting being changed: its switch waits, at the server's value, until the server read it back. */
  val busy: String? = null,
  val failed: FeatureFailure? = null,
)

/**
 * Every optional feature of the person's server (`GET /features`). A switch goes through the same overrides as Avanzado
 * (`POST /settings/{name}`), then the features are read again: the screen only ever shows what that listing says, and a
 * change counts as done only when the listing shows the setting as the person turned it. [heard] passes every listing on,
 * so the rest of the phone (features/Features.kt) follows at once.
 */
class FeaturesViewModel(
  private val api: FeaturesApi = FeaturesApi.of(),
  private val heard: (List<FeatureRow>) -> Unit = {},
  /**
   * Runs after a change the server kept: the screens pass a new read of the signals (`GET /signals`) to the collectors,
   * because `learning.enabled` and each kind's setting change what the server collects, and the collectors gate on both.
   */
  private val afterChange: suspend () -> Unit = {},
  /** Fires when the server can be reached again: the features are read again then, with no tap. */
  recovered: kotlinx.coroutines.flow.Flow<Unit> = kotlinx.coroutines.flow.emptyFlow(),
) : ViewModel() {
  private val _state = MutableStateFlow(FeaturesState())
  val state: StateFlow<FeaturesState> = _state

  init {
    load()
    viewModelScope.launch { recovered.collect { load() } }
  }

  fun load() {
    viewModelScope.launch {
      val rows = api.list()
      rows?.let(heard)
      _state.update { it.copy(rows = rows ?: it.rows, loading = false) }
    }
  }

  /** Turns [name] [on]. True when the server read it back that way. */
  suspend fun turn(name: String, on: Boolean): Boolean {
    if (_state.value.busy != null) return false
    _state.update { it.copy(busy = name, failed = null) }
    val failure = when (val answer = api.change(name, on)) {
      is SettingChange.Refused -> FeatureFailure(name, answer.message)
      SettingChange.Unreachable -> FeatureFailure(name)
      is SettingChange.Kept -> {
        val rows = api.list()
        rows?.let(heard)
        runCatching { afterChange() }
        _state.update { it.copy(rows = rows ?: it.rows) }
        when {
          rows == null -> FeatureFailure(name, words = R.string.features_not_read_back)
          !readBack(rows, name, on) -> FeatureFailure(name, words = R.string.features_not_shown)
          else -> null
        }
      }
    }
    _state.update { it.copy(busy = null, failed = failure) }
    return failure == null
  }

  fun pick(name: String, on: Boolean) {
    viewModelScope.launch { turn(name, on) }
  }
}
