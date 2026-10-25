package dev.medra.app.ui.learning

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.medra.app.R
import dev.medra.app.contract.Tone
import dev.medra.app.data.LearningApi
import dev.medra.app.data.LearningClient
import dev.medra.app.data.AddOffer
import dev.medra.app.learning.Collectors
import dev.medra.app.learning.Permissions
import dev.medra.app.ui.actions.ButtonSize
import dev.medra.app.ui.actions.ButtonVariant
import dev.medra.app.ui.actions.MedraButton
import dev.medra.app.ui.feedback.scrollIndicator
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.render.Meta
import dev.medra.app.ui.render.lucide
import dev.medra.app.ui.render.rich.EmptyState
import dev.medra.app.ui.render.toneColor

/** The view model of the offers and "Lo que sé de ti", with the phone's collectors and permissions behind it. */
fun learningModel(context: Context, api: LearningApi? = null): LearningViewModel {
  val app = context.applicationContext
  return LearningViewModel(api ?: LearningClient(), collectors = { Collectors.heard(app, it) }, features = { dev.medra.app.features.Features.refresh(app) }, granted = { Permissions.granted(app) }, recovered = dev.medra.app.data.Connection.shared().recovered)
}

/** The icon of each kind of offer, and of a learner's or a signal's. */
fun offerIcon(offer: AddOffer): String = when {
  offer.kind == "morning" -> "sunrise"
  offer.kind == "agent" -> "lightbulb"
  offer.learner == "sleep" -> "moon"
  offer.learner == "routines" -> "map-pin"
  offer.learner == "apps" -> "layout-grid"
  offer.learner == "day" -> "sun"
  "notifications" in offer.signals -> "bell"
  "calendar" in offer.signals -> "calendar"
  "points" in offer.signals -> "route"
  else -> "plus"
}

/**
 * Añadir a Medra (docs/DECISIONS.md, "Learning through permissions, on the phone"): everything Medra offers to add, in one
 * place, from `GET /offers`. Each says what it does and what it needs. Añadir walks through Android's permissions first and
 * only then tells the server; Ahora no is not offered again. Nothing here is on by itself.
 */
@Composable
fun OffersScreen(onBack: () -> Unit, modifier: Modifier = Modifier, api: LearningApi? = null) {
  val context = LocalContext.current
  val model: LearningViewModel = viewModel(key = "learning") { learningModel(context, api) }
  val state by model.state.collectAsStateWithLifecycle()
  val flow = rememberPermissionFlow()
  val scroll = rememberScrollState()
  val colors = MaterialTheme.colorScheme
  Column(modifier.fillMaxSize().scrollIndicator(scroll).verticalScroll(scroll).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    ScreenTop(stringResource(R.string.offers_title), stringResource(R.string.offers_hint), onBack)
    val offers = state.offers
    if (offers == null && !state.loading) EmptyState(stringResource(R.string.learning_unreachable), icon = "cloud-off")
    if (offers != null && offers.isEmpty()) EmptyState(stringResource(R.string.offers_empty), icon = "check")
    offers.orEmpty().forEach { offer ->
      key(offer.id) {
        OfferCard(offer, onAccept = { val turn = model.accepting(offer); flow.ask(turn.needs) { model.finish(turn) } }, onDismiss = { model.dismiss(offer) })
      }
    }
    Outcome(state)
    Box(Modifier.height(24.dp))
  }
}

/** The back arrow, the screen's title and one line under it. */
@Composable
internal fun ScreenTop(title: String, hint: String?, onBack: () -> Unit, screen: dev.medra.app.ui.actions.TopBackScreen = dev.medra.app.ui.actions.TopBackScreen.Offers) {
  val colors = MaterialTheme.colorScheme
  dev.medra.app.ui.actions.TopBack(screen, onBack, Modifier.padding(top = 8.dp))
  Text(title, Modifier.padding(start = 8.dp, top = 8.dp), style = MaterialTheme.typography.headlineMedium)
  hint?.let { Text(it, Modifier.padding(start = 8.dp, end = 8.dp, bottom = 8.dp), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant) }
}

/** What the last change left to say: a permission Android did not give, or a server that did not take it. */
@Composable
internal fun Outcome(state: LearningState) {
  if (state.missing.isNotEmpty()) {
    val names = state.missing.map { stringResource(permissionName(it)) }.joinToString(", ")
    Meta(stringResource(R.string.offer_missing, names), Modifier.padding(start = 8.dp).testTag("learning-missing"), color = toneColor(Tone.Warn))
  }
  if (state.failed) Meta(stringResource(R.string.offer_failed), Modifier.padding(start = 8.dp).testTag("learning-failed"), color = toneColor(Tone.Danger))
}

/** A permission's name on the phone, by the server's name. */
fun permissionName(id: String): Int = when (id) {
  "usage_access" -> R.string.permission_usage_access
  "notification_access" -> R.string.permission_notification_access
  "read_calendar" -> R.string.permission_read_calendar
  "background_location" -> R.string.permission_background_location
  "nearby_devices" -> R.string.permission_nearby_devices
  else -> R.string.permission_other
}

/** One offer: its icon, what it is, what it does, what it needs, and its two answers. */
@Composable
internal fun OfferCard(offer: AddOffer, onAccept: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
  val colors = MaterialTheme.colorScheme
  Column(
    modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(colors.surfaceContainer).padding(16.dp).testTag("offer-${offer.id}"),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
      lucide(offerIcon(offer))?.let { Icon(it, null, Modifier.size(20.dp), tint = colors.onSurfaceVariant) }
      Text(offer.title, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Medium))
    }
    if (offer.what.isNotBlank()) Text(offer.what, style = MaterialTheme.typography.bodyMedium)
    if (offer.needs.isNotEmpty()) {
      Meta(stringResource(R.string.offer_needs, offer.needs.joinToString(", ") { it.label.ifBlank { it.permission } }))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      MedraButton(onAccept, label = stringResource(R.string.offer_accept), variant = ButtonVariant.Tonal, size = ButtonSize.Sm, modifier = Modifier.testTag("offer-accept-${offer.id}"))
      MedraButton(onDismiss, label = stringResource(R.string.offer_dismiss), variant = ButtonVariant.Ghost, size = ButtonSize.Sm, modifier = Modifier.testTag("offer-dismiss-${offer.id}"))
    }
  }
}
