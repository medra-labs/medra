package dev.medra.app.ui.agents

import androidx.annotation.StringRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.medra.app.R
import dev.medra.app.contract.Tone
import dev.medra.app.data.HomeAssistantAnswer
import dev.medra.app.data.HomeAssistantClient
import dev.medra.app.data.HomeAssistantState
import dev.medra.app.ui.actions.ActionButton
import dev.medra.app.ui.actions.ConfirmButton
import dev.medra.app.ui.actions.ConfirmVariant
import dev.medra.app.ui.actions.TopBack
import dev.medra.app.ui.actions.TopBackScreen
import dev.medra.app.ui.feedback.scrollIndicator
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.press
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.render.Meta
import dev.medra.app.ui.render.lucide
import dev.medra.app.ui.render.rich.EmptyState
import dev.medra.app.ui.render.toneColor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Why Home Assistant was not connected, in the person's words, for every reason the server gives (home_assistant.HomeError). */
@StringRes
fun homeAssistantWhy(reason: String?): Int =
  when (reason) {
    "refused" -> R.string.home_assistant_why_refused
    "unreachable" -> R.string.home_assistant_why_unreachable
    "missing" -> R.string.home_assistant_why_missing
    "invalid" -> R.string.home_assistant_why_invalid
    "public_http" -> R.string.home_assistant_why_public_http
    "not_home_assistant" -> R.string.home_assistant_why_not_home_assistant
    "refused_address" -> R.string.home_assistant_why_refused_address
    "taken" -> R.string.home_assistant_why_taken
    "no_key" -> R.string.home_assistant_why_no_key
    else -> R.string.home_assistant_why_other
  }

/** Whether "Conectar" can be sent: an address, and a token unless the server keeps one for that same address. */
fun canConnect(url: String, token: String, state: HomeAssistantState?): Boolean =
  url.isNotBlank() && (token.isNotBlank() || (state?.connected == true && state.tokenKept && sameAddress(url, state.url)))

/** [typed] and [kept] name the same place, ignoring case, a trailing slash and the scheme's default port written out. */
fun sameAddress(typed: String, kept: String?): Boolean {
  kept ?: return false
  fun plain(u: String): String {
    val t = u.trim().lowercase().trimEnd('/').let { if ("://" in it) it else "http://$it" }
    return t.replace(Regex("^(https://[^/]+):443$"), "$1").replace(Regex("^(http://[^/]+):80$"), "$1")
  }
  return plain(typed) == plain(kept)
}

data class HomeAssistantUi(val state: HomeAssistantState? = null, val loading: Boolean = true, val why: String? = null, val disconnectFailed: Boolean = false)

/** What the screen asks of the server, so it can be tested without one. */
interface HomeAssistantApi {
  suspend fun state(): HomeAssistantState?
  suspend fun connect(url: String, token: String?): HomeAssistantAnswer
  suspend fun disconnect(): HomeAssistantAnswer

  companion object {
    fun of(client: HomeAssistantClient = HomeAssistantClient()): HomeAssistantApi =
      object : HomeAssistantApi {
        override suspend fun state() = client.state()
        override suspend fun connect(url: String, token: String?) = client.connect(url, token)
        override suspend fun disconnect() = client.disconnect()
      }
  }
}

class HomeAssistantViewModel(private val api: HomeAssistantApi) : ViewModel() {
  private val _ui = MutableStateFlow(HomeAssistantUi())
  val ui: StateFlow<HomeAssistantUi> = _ui

  fun load() {
    viewModelScope.launch {
      val now = api.state()
      _ui.update { it.copy(state = now, loading = false) }
    }
  }

  /** Connects, and shows what the server holds afterwards: the answer is its read-back, never what was typed. */
  suspend fun connect(url: String, token: String): Boolean =
    when (val answer = api.connect(url, token.ifBlank { null })) {
      is HomeAssistantAnswer.Done -> answer.state.connected.also { ok -> _ui.update { it.copy(state = answer.state, why = if (ok) null else "not_kept") } }
      is HomeAssistantAnswer.Refused -> false.also { _ui.update { it.copy(why = answer.reason) } }
      HomeAssistantAnswer.Unreached -> false.also { _ui.update { it.copy(why = "unreached") } }
    }

  suspend fun disconnect(): Boolean {
    val answer = api.disconnect()
    // Read back: the screen says it is gone only when the server no longer holds it.
    val now = api.state()
    val gone = answer is HomeAssistantAnswer.Done && now?.connected == false
    _ui.update { it.copy(state = now ?: it.state, why = null, disconnectFailed = !gone) }
    return gone
  }
}

/**
 * The person's Home Assistant, where their other connections are (Ajustes): its address and a long-lived token, sent once
 * to `POST /home-assistant`, which checks them and keeps the token encrypted on the server. The screen says whether it is
 * connected, where and on which network, and lets the person disconnect it. The token is typed hidden, is not kept by the
 * screen across a restart, and never comes back: once kept, the field says so instead.
 */
@Composable
fun HomeAssistantScreen(onBack: () -> Unit, modifier: Modifier = Modifier, api: HomeAssistantApi? = null) {
  val viewModel: HomeAssistantViewModel = viewModel { HomeAssistantViewModel(api ?: HomeAssistantApi.of()) }
  val ui by viewModel.ui.collectAsStateWithLifecycle()
  LifecycleResumeEffect(Unit) {
    viewModel.load()
    onPauseOrDispose {}
  }
  val colors = MaterialTheme.colorScheme
  val scroll = rememberScrollState()
  val state = ui.state
  var url by rememberSaveable(state?.url) { mutableStateOf(state?.url.orEmpty()) }
  // Not saveable: a token is never written into the saved state of the screen.
  var token by remember { mutableStateOf("") }
  Column(modifier.fillMaxSize().scrollIndicator(scroll).verticalScroll(scroll).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
    TopBack(TopBackScreen.HomeAssistant, onBack, Modifier.padding(top = 8.dp))
    Text(stringResource(R.string.home_assistant_title), Modifier.padding(start = 8.dp, top = 8.dp), style = MaterialTheme.typography.headlineMedium)
    Text(stringResource(R.string.home_assistant_hint), Modifier.padding(horizontal = 8.dp), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
    if (state == null && !ui.loading) {
      EmptyState(stringResource(R.string.home_assistant_unreachable), icon = "cloud-off")
      return@Column
    }
    if (state != null) StateCard(state, ui.disconnectFailed, viewModel::disconnect)
    Column(Modifier.fillMaxWidth().padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
      Tray(stringResource(R.string.home_assistant_url), url, stringResource(R.string.home_assistant_url_hint), "ha-url", secret = false, KeyboardType.Uri) { url = it.replace("\n", "") }
      val kept = state?.connected == true && state.tokenKept && sameAddress(url, state.url)
      Tray(stringResource(R.string.home_assistant_token), token, stringResource(if (kept) R.string.home_assistant_token_kept else R.string.home_assistant_token_hint), "ha-token", secret = true, KeyboardType.Password) { token = it.replace("\n", "") }
      ui.why?.let { why ->
        val text = if (why == "unreached") stringResource(R.string.home_assistant_unreachable) else stringResource(homeAssistantWhy(why))
        Meta(text, Modifier.padding(horizontal = 4.dp).testTag("ha-why"), color = toneColor(Tone.Danger))
      }
      // The one strong tone of the screen: what the person came to do.
      ActionButton(
        label = stringResource(R.string.home_assistant_connect),
        workingLabel = stringResource(R.string.home_assistant_connecting),
        doneLabel = stringResource(R.string.home_assistant_connected_done),
        errorLabel = stringResource(R.string.home_assistant_connect_failed),
        icon = "plug",
        enabled = canConnect(url, token, state),
        modifier = Modifier.testTag("ha-connect"),
      ) {
        viewModel.connect(url, token).also { if (it) token = "" }
      }
    }
    Box(Modifier.height(24.dp))
  }
}

@Composable
private fun StateCard(state: HomeAssistantState, disconnectFailed: Boolean, onDisconnect: suspend () -> Boolean) {
  val colors = MaterialTheme.colorScheme
  Column(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(colors.surfaceVariant).padding(14.dp).testTag("ha-state"),
    verticalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(state.name ?: stringResource(R.string.home_assistant_title), style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium))
        if (state.connected) {
          val where = stringResource(if (state.private) R.string.home_assistant_on_home else R.string.home_assistant_on_internet)
          Meta(stringResource(R.string.home_assistant_state_on), color = toneColor(Tone.Ok))
          Meta(listOfNotNull(state.url, where).joinToString(" · "))
        } else {
          Meta(stringResource(R.string.home_assistant_state_off))
        }
      }
      if (state.connected) {
        ConfirmButton(
          label = stringResource(R.string.home_assistant_disconnect),
          confirmLabel = stringResource(R.string.home_assistant_disconnect_confirm),
          cancelLabel = stringResource(R.string.home_assistant_cancel),
          modifier = Modifier.testTag("ha-disconnect"),
          variant = ConfirmVariant.Ghost,
          rest = colors.surfaceContainer,
          action = onDisconnect,
        )
      }
    }
    if (disconnectFailed) Meta(stringResource(R.string.home_assistant_disconnect_failed), color = toneColor(Tone.Danger))
  }
}

/** A field as a tray: a tone off its surroundings, no line at rest. A secret is typed hidden, with an eye to show it. */
@Composable
private fun Tray(label: String, value: String, hint: String, tag: String, secret: Boolean, keyboard: KeyboardType, onChange: (String) -> Unit) {
  val colors = MaterialTheme.colorScheme
  val source = remember { MutableInteractionSource() }
  val focused by source.collectIsFocusedAsState()
  var visible by remember { mutableStateOf(false) }
  val tray by animateColorAsState(if (focused) colors.surfaceContainerHigh else colors.surfaceContainer, LocalMotion.current.press(), label = "tray")
  Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Meta(label, Modifier.padding(start = 4.dp))
    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).background(tray, RoundedCornerShape(14.dp)).padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
      Box(Modifier.weight(1f).padding(vertical = 12.dp)) {
        if (value.isEmpty()) Text(hint, style = MaterialTheme.typography.bodyMedium, color = colors.outline)
        BasicTextField(
          value,
          onChange,
          Modifier.fillMaxWidth().testTag(tag).semantics { contentDescription = label },
          textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurface, fontFamily = if (secret) FontFamily.Monospace else null),
          cursorBrush = SolidColor(colors.onSurface),
          singleLine = true,
          visualTransformation = if (secret && !visible) PasswordVisualTransformation() else VisualTransformation.None,
          keyboardOptions = KeyboardOptions(keyboardType = keyboard, autoCorrectEnabled = false),
          interactionSource = source,
        )
      }
      if (secret) {
        val say = stringResource(if (visible) R.string.setup_hide else R.string.setup_show)
        Box(Modifier.size(44.dp).clip(CircleShape).pressTone(CircleShape) { visible = !visible }.semantics { contentDescription = say }, contentAlignment = Alignment.Center) {
          lucide(if (visible) "eye-off" else "eye")?.let { Icon(it, null, Modifier.size(18.dp), tint = colors.onSurfaceVariant) }
        }
      } else {
        Box(Modifier.width(14.dp))
      }
    }
  }
}
